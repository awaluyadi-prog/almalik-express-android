package com.almalikexpress.data

import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase as AndroidSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore
import com.almalikexpress.security.PinStore

@RunWith(AndroidJUnit4::class)
class LocalDatabaseInstrumentedTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        clearTestDatabaseAndKey()
    }

    @After
    fun tearDown() {
        clearTestDatabaseAndKey()
    }

    @Test
    fun encryptedDatabasePersistsDataAndBlocksClosedPeriodChanges() {
        val database = LocalDatabase(context)
        val id = database.addOperation(
            direction = "وارد",
            source = "محفظة شلن",
            person = "مستلم اختباري",
            amount = 12500.0,
            currency = "YER",
            reference = "INSTRUMENT-001",
            status = "بانتظار التسليم",
            note = "بيانات اختبار آلية"
        )

        assertEquals(1, database.listOperations().size)
        assertEquals("closed", database.closeToday())
        assertFalse(database.updateStatus(id, "تم التسليم"))
        assertFalse(database.updateStatus(id, "مكرر ملغي"))
        assertThrows(IllegalStateException::class.java) {
            database.addOperation(
                "صادر", "بنك الكريمي", "مستفيد", 100.0, "SAR",
                "INSTRUMENT-002", "بانتظار التسليم", ""
            )
        }
        database.close()

        val encryptedFile = context.getDatabasePath("almalik_express_secure.db")
        assertTrue(encryptedFile.exists() && encryptedFile.length() > 0L)
        assertThrows(Exception::class.java) {
            val plaintext = AndroidSQLiteDatabase.openDatabase(
                encryptedFile.absolutePath, null, AndroidSQLiteDatabase.OPEN_READONLY
            )
            try {
                plaintext.rawQuery("SELECT name FROM sqlite_master", null).use { it.moveToFirst() }
            } finally {
                plaintext.close()
            }
        }

        val reopened = LocalDatabase(context)
        assertEquals("INSTRUMENT-001", reopened.listOperations().single().reference)
        reopened.close()
    }

    @Test
    fun rejectsUnsupportedCurrenciesAndInvalidAmounts() {
        val database = LocalDatabase(context)
        assertThrows(IllegalArgumentException::class.java) {
            database.addOperation(
                "وارد", "محفظة شلن", "مستلم", 100.0, "EUR",
                "INVALID-CURRENCY", "بانتظار التسليم", ""
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            database.addOperation(
                "وارد", "محفظة شلن", "مستلم", -100.0, "YER",
                "INVALID-AMOUNT", "بانتظار التسليم", ""
            )
        }
        assertEquals(0, database.listOperations().size)
        database.close()
    }

    @Test
    fun notificationListenerIsSystemBindableAndPermissionProtected() {
        val service = context.packageManager.getServiceInfo(
            ComponentName(context, com.almalikexpress.notifications.BankNotificationListener::class.java),
            0
        )
        assertTrue(service.exported)
        assertEquals(android.Manifest.permission.BIND_NOTIFICATION_LISTENER_SERVICE, service.permission)
    }

    @Test
    fun pinCanBeChangedAndOldPinStopsWorking() {
        PinStore.save(context, "123456")
        assertTrue(PinStore.verify(context, "123456"))
        PinStore.save(context, "654321")
        assertFalse(PinStore.verify(context, "123456"))
        assertTrue(PinStore.verify(context, "654321"))
    }

    @Test
    fun reviewRecordCanBeApprovedBeforeDelivery() {
        val database = LocalDatabase(context)
        assertTrue(database.addIncomingNotification(
            person = "مستلم للمراجعة",
            amount = 2500.0,
            currency = "YER",
            reference = "REVIEW-001",
            createdAt = System.currentTimeMillis(),
            note = "اختبار اعتماد البيانات",
            source = "محفظة شلن",
            requiresReview = true
        ))
        val operation = database.listOperations().single()
        assertEquals("يحتاج مراجعة", operation.status)
        assertFalse(database.updateStatus(operation.id, "تم التسليم"))
        assertTrue(database.updateStatus(operation.id, "بانتظار التسليم"))
        assertTrue(database.updateStatus(operation.id, "تم التسليم"))
        assertEquals("تم التسليم", database.listOperations().single().status)
        assertFalse(database.updateStatus(operation.id, "بانتظار التسليم"))
        database.close()
    }

    @Test
    fun lateNotificationInClosedPeriodCanOnlyBeCanceledAsDuplicate() {
        val database = LocalDatabase(context)
        assertEquals("closed", database.closeToday())
        assertTrue(database.addIncomingNotification(
            "مرسل متأخر", 450.0, "YER", "LATE-001",
            System.currentTimeMillis(), "إشعار وصل بعد الإقفال", "محفظة شلن"
        ))
        val late = database.listOperations().single()
        assertEquals("يحتاج مراجعة", late.status)
        assertFalse(database.updateStatus(late.id, "بانتظار التسليم"))
        assertTrue(database.updateStatus(late.id, "مكرر ملغي"))
        assertEquals(0, database.listDailyClosures().single().duplicateCount)
        database.close()
    }

    @Test
    fun repeatedIncomingReferenceIsSavedForOperatorDuplicateDecision() {
        val database = LocalDatabase(context)
        val now = System.currentTimeMillis()
        assertTrue(database.addIncomingNotification(
            "مرسل أول", 1000.0, "YER", "DUP-TEST-001", now,
            "إشعار أول", "محفظة شلن"
        ))
        assertTrue(database.addIncomingNotification(
            "مرسل ثان", 1000.0, "YER", "DUP-TEST-001", now + 1,
            "إشعار مكرر", "محفظة شلن"
        ))
        val duplicate = database.listOperations().first()
        assertEquals("يحتاج مراجعة", duplicate.status)
        assertTrue(duplicate.note.contains("رقم المرجع مكرر"))
        assertFalse(database.updateStatus(duplicate.id, "بانتظار التسليم"))
        assertTrue(database.updateStatus(duplicate.id, "مكرر ملغي"))
        assertEquals("مكرر ملغي", database.listOperations().first().status)
        database.close()
    }

    @Test
    fun duplicateCanBeCorrectedWhenItsReferenceWasReadIncorrectly() {
        val database = LocalDatabase(context)
        val now = System.currentTimeMillis()
        database.addIncomingNotification("مرسل أول", 1000.0, "YER", "DUP-TEST-002", now, "أول", "محفظة شلن")
        database.addIncomingNotification("مرسل ثان", 1100.0, "YER", "DUP-TEST-002", now + 1, "ثان", "محفظة شلن")
        val duplicate = database.listOperations().first()
        assertEquals("يحتاج مراجعة", duplicate.status)
        assertTrue(database.updateOperation(
            duplicate.id, duplicate.direction, duplicate.source, duplicate.person,
            duplicate.amount, duplicate.currency, "DUP-TEST-003", duplicate.note, duplicate.createdAt
        ))
        val corrected = database.listOperations().first()
        assertFalse(corrected.note.contains("رقم المرجع مكرر"))
        assertTrue(database.updateStatus(corrected.id, "بانتظار التسليم"))
        database.close()
    }

    @Test
    fun manualEntryWithoutReferenceStartsInReview() {
        val database = LocalDatabase(context)
        val id = database.addOperation(
            "وارد", "محفظة شلن", "مستلم يدوي", 700.0, "YER",
            "", "يحتاج مراجعة", ""
        )
        var operation = database.listOperations().single()
        assertEquals(id, operation.id)
        assertEquals("يحتاج مراجعة", operation.status)
        assertFalse(database.updateStatus(id, "بانتظار التسليم"))
        assertTrue(operation.note.contains("رقم المرجع غير موجود"))
        assertTrue(database.updateOperation(
            id, operation.direction, operation.source, operation.person,
            operation.amount, operation.currency, "MANUAL-REF-001",
            operation.note, operation.createdAt
        ))
        operation = database.listOperations().single()
        assertFalse(operation.note.contains("رقم المرجع غير موجود"))
        assertTrue(database.updateStatus(id, "بانتظار التسليم"))
        database.close()
    }

    @Test
    fun cannotApproveReviewUntilMissingReferenceIsCompleted() {
        val database = LocalDatabase(context)
        assertTrue(database.addIncomingNotification(
            person = "مستلم معروف",
            amount = 850.0,
            currency = "YER",
            reference = "",
            createdAt = System.currentTimeMillis(),
            note = "رقم المرجع غير موجود في الإشعار؛ يلزم استكماله.",
            source = "محفظة شلن"
        ))
        val operation = database.listOperations().single()
        assertEquals("يحتاج مراجعة", operation.status)
        assertFalse(database.updateStatus(operation.id, "بانتظار التسليم"))
        assertTrue(database.updateOperation(
            operation.id, operation.direction, operation.source, operation.person,
            operation.amount, operation.currency, "REF-RESTORED", operation.note, operation.createdAt
        ))
        assertTrue(database.updateStatus(operation.id, "بانتظار التسليم"))
        database.close()
    }

    @Test
    fun missingDateMustBeChangedBeforeReviewCanBeApproved() {
        val database = LocalDatabase(context)
        assertTrue(database.addIncomingNotification(
            person = "مستلم معروف",
            amount = 900.0,
            currency = "YER",
            reference = "DATE-REVIEW-001",
            createdAt = System.currentTimeMillis(),
            note = "تاريخ الإشعار غير مكتمل أو غير صالح؛ يلزم التحقق اليدوي.",
            source = "محفظة شلن",
            requiresReview = true
        ))
        val operation = database.listOperations().single()
        assertFalse(database.updateStatus(operation.id, "بانتظار التسليم"))
        val sameDisplayedMinute = (operation.createdAt / 60_000L) * 60_000L
        assertTrue(database.updateOperation(
            operation.id, operation.direction, operation.source, operation.person,
            operation.amount, operation.currency, operation.reference, operation.note,
            sameDisplayedMinute
        ))
        assertFalse(database.updateStatus(operation.id, "بانتظار التسليم"))
        assertTrue(database.updateOperation(
            operation.id, operation.direction, operation.source, operation.person,
            operation.amount, operation.currency, operation.reference, operation.note,
            sameDisplayedMinute + 60_000L
        ))
        assertTrue(database.updateStatus(operation.id, "بانتظار التسليم"))
        database.close()
    }

    @Test
    fun refusesToReplaceMissingKeystoreKeyForExistingEncryptedDatabase() {
        val database = LocalDatabase(context)
        database.addOperation(
            "وارد", "محفظة شلن", "سجل محمي", 300.0, "YER",
            "KEY-LOSS-001", "بانتظار التسليم", ""
        )
        database.close()

        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        keyStore.deleteEntry("almalik_database_wrapping_key_v1")

        assertThrows(IllegalStateException::class.java) {
            LocalDatabase(context)
        }
        val secureFile = context.getDatabasePath("almalik_express_secure.db")
        assertTrue(secureFile.exists() && secureFile.length() > 0L)
    }

    @Test
    fun migratesLegacyPlainDatabaseAndPreservesOperationRows() {
        val legacyFile = context.getDatabasePath("almalik_express.db")
        legacyFile.parentFile?.mkdirs()
        val legacy = AndroidSQLiteDatabase.openOrCreateDatabase(legacyFile, null)
        try {
            legacy.execSQL("""
                CREATE TABLE operations (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    direction TEXT NOT NULL, source TEXT NOT NULL, person TEXT NOT NULL,
                    amount REAL NOT NULL, currency TEXT NOT NULL,
                    reference TEXT NOT NULL DEFAULT '', created_at INTEGER NOT NULL,
                    status TEXT NOT NULL, note TEXT NOT NULL DEFAULT '', delivered_at INTEGER
                )
            """.trimIndent())
            legacy.execSQL("CREATE TABLE operation_audit (id INTEGER PRIMARY KEY AUTOINCREMENT, operation_id INTEGER NOT NULL, old_status TEXT NOT NULL, new_status TEXT NOT NULL, changed_at INTEGER NOT NULL)")
            legacy.execSQL("CREATE TABLE operation_edit_audit (id INTEGER PRIMARY KEY AUTOINCREMENT, operation_id INTEGER NOT NULL, field_name TEXT NOT NULL, old_value TEXT NOT NULL, new_value TEXT NOT NULL, changed_at INTEGER NOT NULL)")
            legacy.execSQL("CREATE TABLE daily_closures (date_key TEXT PRIMARY KEY, yer_in REAL NOT NULL, yer_out REAL NOT NULL, sar_in REAL NOT NULL, sar_out REAL NOT NULL, usd_in REAL NOT NULL, usd_out REAL NOT NULL, operation_count INTEGER NOT NULL, delivered_count INTEGER NOT NULL, pending_count INTEGER NOT NULL, review_count INTEGER NOT NULL, duplicate_count INTEGER NOT NULL, closed_at INTEGER NOT NULL)")
            legacy.execSQL("CREATE TABLE monthly_closures (month_key TEXT PRIMARY KEY, yer_in REAL NOT NULL, yer_out REAL NOT NULL, sar_in REAL NOT NULL, sar_out REAL NOT NULL, usd_in REAL NOT NULL, usd_out REAL NOT NULL, operation_count INTEGER NOT NULL, delivered_count INTEGER NOT NULL, pending_count INTEGER NOT NULL, duplicate_count INTEGER NOT NULL, closed_at INTEGER NOT NULL)")
            legacy.execSQL("CREATE INDEX operations_reference_idx ON operations(source, reference)")
            legacy.execSQL("CREATE INDEX operations_created_idx ON operations(created_at)")
            legacy.insertOrThrow("operations", null, ContentValues().apply {
                put("direction", "وارد")
                put("source", "محفظة شلن")
                put("person", "سجل ترحيل اختباري")
                put("amount", 7654.0)
                put("currency", "YER")
                put("reference", "MIGRATION-001")
                put("created_at", System.currentTimeMillis())
                put("status", "بانتظار التسليم")
                put("note", "صف اصطناعي لاختبار الترحيل")
            })
            legacy.version = 6
        } finally {
            legacy.close()
        }

        val migrated = LocalDatabase(context)
        assertFalse(legacyFile.exists())
        assertEquals(1, migrated.listOperations().size)
        assertEquals("MIGRATION-001", migrated.listOperations().single().reference)
        assertTrue(migrated.saveUnparsedNotification(
            "واتساب", "جزء اختبار بعد الترحيل", System.currentTimeMillis(),
            "migration-whatsapp-fragment", "اختبار أعمدة سياق المحادثة",
            "محادثة الترحيل", "مرسل الترحيل"
        ))
        val migratedFragment = migrated.listUnparsedNotifications().single()
        assertEquals("محادثة الترحيل", migratedFragment.conversationKey)
        assertEquals("مرسل الترحيل", migratedFragment.senderKey)
        migrated.close()
    }

    @Test
    fun identicalNotificationReplayFromSameSourceIsIdempotent() {
        val database = LocalDatabase(context)
        val now = System.currentTimeMillis()
        val args = mapOf(
            "person" to "مرسل العملية",
            "amount" to 1200.0,
            "currency" to "YER",
            "reference" to "REPLAY-001",
            "createdAt" to now,
            "note" to "إشعار تجريبي",
            "source" to "بنك الشرق اليمني",
            "notificationFingerprint" to "same-source-event-001"
        )
        assertTrue(database.addIncomingNotification(
            person = args.getValue("person") as String,
            amount = args.getValue("amount") as Double,
            currency = args.getValue("currency") as String,
            reference = args.getValue("reference") as String,
            createdAt = args.getValue("createdAt") as Long,
            note = args.getValue("note") as String,
            source = args.getValue("source") as String,
            notificationFingerprint = args.getValue("notificationFingerprint") as String
        ))
        assertFalse(database.addIncomingNotification(
            person = "مرسل العملية", amount = 1200.0, currency = "YER",
            reference = "REPLAY-001", createdAt = now, note = "إعادة وصول الإشعار",
            source = "بنك الشرق اليمني", notificationFingerprint = "same-source-event-001"
        ))
        assertEquals(1, database.listOperations().size)
        database.close()
    }

    @Test
    fun sameSourceReformattedNotificationWithStrongSameIdentityIsNotDuplicated() {
        val database = LocalDatabase(context)
        val now = System.currentTimeMillis()
        assertTrue(database.addIncomingNotification(
            "وليد أحمد عبده محمد", 1500.0, "YER", "SAME-SOURCE-REFORMAT-001", now,
            "نص الإشعار الأول", "بنك الشرق اليمني", notificationFingerprint = "reformatted-first"
        ))
        assertFalse(database.addIncomingNotification(
            "وليد احمد عبده محمد", 1500.0, "YER", "SAME-SOURCE-REFORMAT-001", now + 300_000,
            "نص الإشعار بعد إعادة الصياغة", "بنك الشرق اليمني", notificationFingerprint = "reformatted-second"
        ))
        assertEquals(1, database.listOperations().size)
        assertTrue(database.listOperations().single().note.contains("إعادة وصول إشعار العملية نفسها"))
        database.close()
    }

    @Test
    fun sameSourceReferenceWithDifferentNotificationFingerprintIsHeldForReview() {
        val database = LocalDatabase(context)
        val now = System.currentTimeMillis()
        assertTrue(database.addIncomingNotification(
            "مرسل أول", 1200.0, "YER", "REPLAY-002", now,
            "الإشعار الأول", "بنك الشرق اليمني", notificationFingerprint = "same-source-event-002a"
        ))
        assertTrue(database.addIncomingNotification(
            "مرسل ثان", 1200.0, "YER", "REPLAY-002", now + 1000,
            "إشعار مختلف بنفس المرجع", "بنك الشرق اليمني", notificationFingerprint = "same-source-event-002b"
        ))
        val rows = database.listOperations()
        assertEquals(2, rows.size)
        assertTrue(rows.first { it.source == "بنك الشرق اليمني" && it.note.contains("إشعار مختلف") }
            .status == "يحتاج مراجعة")
        database.close()
    }

    @Test
    fun sameDirectionBankAndWhatsAppReferenceLinksOnce() {
        val database = LocalDatabase(context)
        val now = System.currentTimeMillis()
        assertTrue(database.addIncomingNotification(
            "المرسل", 2500.0, "YER", "LINK-DIRECTION-001", now,
            "إشعار البنك", "بنك الشرق اليمني", notificationFingerprint = "bank-link-001"
        ))
        assertFalse(database.addIncomingNotification(
            "المرسل", 2500.0, "YER", "LINK-DIRECTION-001", now,
            "رسالة واتساب", "واتساب", notificationFingerprint = "wa-link-001"
        ))
        assertEquals(1, database.listOperations().size)
        assertTrue(database.listOperations().single().note.contains("واتساب"))
        database.close()
    }

    @Test
    fun bankAndWhatsAppReferenceWithDifferentPartyIsHeldForReview() {
        val database = LocalDatabase(context)
        val now = System.currentTimeMillis()
        assertTrue(database.addIncomingNotification(
            "مرسل أول", 2800.0, "YER", "PARTY-CONFLICT-001", now,
            "إشعار البنك", "بنك الشرق اليمني", notificationFingerprint = "party-bank-001"
        ))
        assertTrue(database.addIncomingNotification(
            "مرسل مختلف", 2800.0, "YER", "PARTY-CONFLICT-001", now,
            "رسالة واتساب", "واتساب", notificationFingerprint = "party-wa-001"
        ))
        val rows = database.listOperations()
        assertEquals(2, rows.size)
        assertTrue(rows.any { it.source == "واتساب" && it.status == "يحتاج مراجعة" })
        database.close()
    }

    @Test
    fun oppositeDirectionsAreNeverMergedEvenWhenReferenceAndAmountMatch() {
        val database = LocalDatabase(context)
        val now = System.currentTimeMillis()
        assertTrue(database.addIncomingNotification(
            "الطرف الآخر", 3000.0, "YER", "OPPOSITE-DIRECTION-001", now,
            "إشعار إيداع", "بنك الشرق اليمني", direction = "وارد",
            notificationFingerprint = "incoming-opposite-001"
        ))
        assertTrue(database.addIncomingNotification(
            "التاجر", 3000.0, "YER", "OPPOSITE-DIRECTION-001", now,
            "إشعار مشتريات", "واتساب", direction = "صادر",
            notificationFingerprint = "outgoing-opposite-001"
        ))
        val rows = database.listOperations()
        assertEquals(2, rows.size)
        assertEquals(setOf("وارد", "صادر"), rows.map { it.direction }.toSet())
        assertTrue(rows.any { it.direction == "صادر" && it.status == "يحتاج مراجعة" })
        database.close()
    }

    @Test
    fun fuzzyMatchingNeverCrossesOperationDirections() {
        val database = LocalDatabase(context)
        val now = System.currentTimeMillis()
        assertTrue(database.addIncomingNotification(
            "وليد أحمد عبده محمد", 5000.0, "YER", "FUZZY-IN-001", now,
            "إشعار إيداع", "بنك الشرق اليمني", direction = "وارد",
            notificationFingerprint = "fuzzy-in-001"
        ))
        assertTrue(database.addIncomingNotification(
            "وليد أحمد عبده محمد", 5000.0, "YER", "FUZZY-OUT-001", now + 1000,
            "رسالة مشتريات", "واتساب", direction = "صادر",
            allowFuzzyCrossSourceMatch = true,
            notificationFingerprint = "fuzzy-out-001"
        ))
        assertEquals(2, database.listOperations().size)
        assertTrue(database.listOperations().any { it.direction == "صادر" })
        database.close()
    }

    @Test
    fun twoDifferentBankSourcesAreNeverMergedByReferenceAndAmountAlone() {
        val database = LocalDatabase(context)
        val now = System.currentTimeMillis()
        assertTrue(database.addIncomingNotification(
            "المرسل نفسه", 4200.0, "YER", "BANK-TO-BANK-001", now,
            "إشعار بنك الشرق", "بنك الشرق اليمني", notificationFingerprint = "bank-sharq-001"
        ))
        assertTrue(database.addIncomingNotification(
            "المرسل نفسه", 4200.0, "YER", "BANK-TO-BANK-001", now,
            "إشعار الكريمي", "بنك الكريمي", notificationFingerprint = "bank-kuraimi-001"
        ))
        val rows = database.listOperations()
        assertEquals(2, rows.size)
        assertTrue(rows.any { it.source == "بنك الكريمي" && it.status == "يحتاج مراجعة" })
        database.close()
    }

    @Test
    fun unclassifiedFinancialAlertsAreStoredOnceAndCanBeClearedAfterReview() {
        val database = LocalDatabase(context)
        val raw = "بنك الكريمي إشعار دفع غير مكتمل"
        assertTrue(database.saveUnparsedNotification(
            "بنك الكريمي", raw, System.currentTimeMillis(),
            "unparsed-financial-001", "صيغة غير معروفة"
        ))
        assertFalse(database.saveUnparsedNotification(
            "بنك الكريمي", raw, System.currentTimeMillis(),
            "unparsed-financial-001", "إعادة وصول الإشعار"
        ))
        val saved = database.listUnparsedNotifications().single()
        assertEquals("بنك الكريمي", saved.source)
        assertEquals(raw, saved.rawText)
        assertTrue(database.deleteUnparsedNotification(saved.id))
        assertTrue(database.listUnparsedNotifications().isEmpty())
        database.close()
    }

    @Test
    fun partialWhatsAppAlertWithoutSharedReferenceIsKeptForReview() {
        val database = LocalDatabase(context)
        val now = System.currentTimeMillis()
        assertTrue(database.saveUnparsedNotification(
            "واتساب", "تم إيداع مبلغ 500 ريال يمني", now,
            "wa-partial-001", "رسالة مجزأة"
        ))
        assertEquals(0, database.deleteRelatedUnparsedNotifications(
            "واتساب",
            "تم إيداع مبلغ 500 ريال يمني من: وليد رقم المرجع 12345",
            now + 20_000
        ))
        assertEquals(1, database.listUnparsedNotifications().size)
        database.close()
    }

    @Test
    fun partialWhatsAppAlertWithSameReferenceCanBeCleared() {
        val database = LocalDatabase(context)
        val now = System.currentTimeMillis()
        assertTrue(database.saveUnparsedNotification(
            "واتساب", "تم إيداع مبلغ 500 ريال يمني رقم المرجع ١٢٣٤٥", now,
            "wa-partial-ref-001", "رسالة مجزأة"
        ))
        assertEquals(1, database.deleteRelatedUnparsedNotifications(
            "واتساب",
            "تم إيداع مبلغ 500 ريال يمني من: وليد رقم المرجع 12345",
            now + 20_000
        ))
        assertTrue(database.listUnparsedNotifications().isEmpty())
        database.close()
    }

    @Test
    fun successfullyParsedNotificationClearsItsMatchingUnparsedInboxEntry() {
        val database = LocalDatabase(context)
        val now = System.currentTimeMillis()
        assertTrue(database.saveUnparsedNotification(
            "بنك الشرق اليمني", "إشعار شرق يحتاج مراجعة", now,
            "promote-inbox-001", "لم يكن معروفاً قبل تحديث المحلل"
        ))
        assertTrue(database.addIncomingNotification(
            "مرسل معروف", 1900.0, "YER", "PROMOTE-001", now,
            "تم التعرف على الإشعار بعد تحديث المحلل", "بنك الشرق اليمني",
            notificationFingerprint = "promote-inbox-001"
        ))
        assertFalse(database.saveUnparsedNotification(
            "بنك الشرق اليمني", "إشعار شرق يحتاج مراجعة", now,
            "promote-inbox-001", "إعادة محاولة حفظ بعد التصنيف"
        ))
        assertTrue(database.listUnparsedNotifications().isEmpty())
        assertEquals(1, database.listOperations().size)
        database.close()
    }

    @Test
    fun recentWhatsAppFragmentsAreScopedToSameChatSenderAndNinetySecondWindow() {
        val database = LocalDatabase(context)
        val now = System.currentTimeMillis()
        assertTrue(database.saveUnparsedNotification(
            "واتساب", "تم إيداع مبلغ 500 ريال يمني", now,
            "wa-frag-same-001", "جزء أول", "محادثة أ", "مرسل أ"
        ))
        assertTrue(database.saveUnparsedNotification(
            "واتساب", "رقم المرجع 12345", now + 20_000,
            "wa-frag-other-sender", "جزء آخر", "محادثة أ", "مرسل ب"
        ))
        assertTrue(database.saveUnparsedNotification(
            "واتساب", "رسالة قديمة", now - 120_000,
            "wa-frag-old", "قديم", "محادثة أ", "مرسل أ"
        ))
        val recent = database.listRecentWhatsAppFragments("محادثة أ", "مرسل أ", now + 30_000)
        assertEquals(1, recent.size)
        assertEquals("wa-frag-same-001", recent.single().fingerprint)
        database.deleteUnparsedNotifications(recent.map { it.id })
        database.close()
    }

    private fun clearTestDatabaseAndKey() {
        listOf(
            "almalik_express.db",
            "almalik_express_secure.db",
            "almalik_express_migrating.db"
        ).forEach { context.deleteDatabase(it) }

        context.getSharedPreferences("almalik_database_key", Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.getSharedPreferences("almalik_local_security", Context.MODE_PRIVATE)
            .edit().clear().commit()

        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (keyStore.containsAlias("almalik_database_wrapping_key_v1")) {
            keyStore.deleteEntry("almalik_database_wrapping_key_v1")
        }
    }
}
