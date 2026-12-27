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
import com.almalikexpress.security.SecureDatabaseKey
import net.sqlcipher.database.SQLiteDatabase as SqlCipherDatabase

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
    fun operationDeletionWorksOnlyBeforeDailyClosure() {
        val database = LocalDatabase(context)
        val removableId = database.addOperation(
            "وارد", "محفظة شلن", "عملية قابلة للحذف", 1000.0, "YER",
            "DELETE-OPEN-001", "بانتظار التسليم", ""
        )
        assertTrue(database.deleteOperation(removableId))
        assertTrue(database.listOperations().isEmpty())

        val protectedId = database.addOperation(
            "وارد", "محفظة شلن", "عملية محمية", 2000.0, "YER",
            "DELETE-CLOSED-001", "بانتظار التسليم", ""
        )
        assertEquals("closed", database.closeToday())
        assertFalse(database.deleteOperation(protectedId))
        assertEquals(1, database.listOperations().size)
        database.close()
    }

    @Test
    fun incompleteNotificationPreventsDailyClosureUntilSavedOrReviewed() {
        val database = LocalDatabase(context)
        assertTrue(database.saveUnparsedNotification(
            source = "محفظة شلن",
            rawText = "إيداع مبلغ غير مكتمل",
            receivedAt = System.currentTimeMillis(),
            fingerprint = "INCOMPLETE-CLOSURE-001",
            reason = "يلزم استكمال البيانات"
        ))
        assertEquals("needs_review", database.closeToday())
        val alert = database.listUnparsedNotifications().single()
        assertTrue(database.deleteUnparsedNotification(alert.id))
        assertEquals("closed", database.closeToday())
        database.close()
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
    fun incompleteFinancialNotificationsAreQueuedOnceForManualReview() {
        val database = LocalDatabase(context)
        val inserted = database.saveUnparsedNotification(
            source = "واتساب",
            rawText = "إشعار إيداع بمبلغ غير واضح",
            receivedAt = System.currentTimeMillis(),
            fingerprint = "incomplete-test-fingerprint",
            reason = "صيغة غير مكتملة"
        )
        assertTrue(inserted)
        assertFalse(database.saveUnparsedNotification(
            source = "واتساب",
            rawText = "إشعار إيداع بمبلغ غير واضح",
            receivedAt = System.currentTimeMillis(),
            fingerprint = "incomplete-test-fingerprint",
            reason = "صيغة غير مكتملة"
        ))
        assertEquals(1, database.listUnparsedNotifications().size)
        assertTrue(database.deleteUnparsedNotification(database.listUnparsedNotifications().single().id))
        assertTrue(database.listUnparsedNotifications().isEmpty())
        database.close()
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
        migrated.close()
    }

    @Test
    fun exactBankAndWhatsAppMatchIsKeptAsOneIncomingOperation() {
        val database = LocalDatabase(context)
        val now = System.currentTimeMillis()
        assertTrue(database.addIncomingNotification(
            "مرسل معروف", 5000.0, "YER", "CROSS-SOURCE-001", now,
            "إشعار البنك الأصلي", "بنك الكريمي"
        ))
        assertFalse(database.addIncomingNotification(
            "مرسل معروف", 5000.0, "YER", "CROSS-SOURCE-001", now,
            "نص واتساب الأصلي", "واتساب"
        ))
        val operations = database.listOperations()
        assertEquals(1, operations.size)
        assertTrue(operations.single().note.contains("نص واتساب الأصلي"))
        assertTrue(operations.single().note.contains("واتساب"))
        database.close()
    }

    @Test
    fun bankAndWhatsAppSameReferenceWithDifferentAmountRequiresReview() {
        val database = LocalDatabase(context)
        val now = System.currentTimeMillis()
        assertTrue(database.addIncomingNotification(
            "مرسل معروف", 5000.0, "YER", "CROSS-SOURCE-002", now,
            "إشعار البنك", "بنك الكريمي"
        ))
        assertTrue(database.addIncomingNotification(
            "مرسل معروف", 5500.0, "YER", "CROSS-SOURCE-002", now,
            "إشعار واتساب متعارض", "واتساب"
        ))
        val operations = database.listOperations()
        assertEquals(2, operations.size)
        assertEquals("يحتاج مراجعة", operations.first().status)
        assertTrue(operations.first().note.contains("تعارض أو تعدد مرشحين"))
        database.close()
    }

    @Test
    fun sameReferenceOnDifferentDaysIsNotMergedAcrossSources() {
        val database = LocalDatabase(context)
        val now = System.currentTimeMillis()
        assertTrue(database.addIncomingNotification(
            "مرسل معروف", 5000.0, "YER", "CROSS-SOURCE-003", now,
            "إشعار البنك اليوم", "بنك الكريمي"
        ))
        assertTrue(database.addIncomingNotification(
            "مرسل معروف", 5000.0, "YER", "CROSS-SOURCE-003", now + 24L * 60L * 60L * 1000L,
            "إشعار واتساب في يوم آخر", "واتساب"
        ))
        val operations = database.listOperations()
        assertEquals(2, operations.size)
        assertEquals("يحتاج مراجعة", operations.first().status)
        assertTrue(operations.first().note.contains("تعارض أو تعدد مرشحين"))
        database.close()
    }

    @Test
    fun exactOutgoingBankAndWhatsAppMatchIsKeptAsOneOperation() {
        val database = LocalDatabase(context)
        val now = System.currentTimeMillis()
        assertTrue(database.addIncomingNotification(
            person = "المستفيد",
            amount = 2500.0,
            currency = "YER",
            reference = "OUTGOING-CROSS-001",
            createdAt = now,
            note = "إشعار البنك الصادر",
            source = "بنك الكريمي",
            direction = "صادر"
        ))
        assertFalse(database.addIncomingNotification(
            person = "المستفيد",
            amount = 2500.0,
            currency = "YER",
            reference = "OUTGOING-CROSS-001",
            createdAt = now,
            note = "إشعار واتساب الصادر",
            source = "واتساب",
            direction = "صادر"
        ))
        val operations = database.listOperations()
        assertEquals(1, operations.size)
        assertEquals("صادر", operations.single().direction)
        assertTrue(operations.single().note.contains("إشعار واتساب الصادر"))
        database.close()
    }

    @Test
    fun outgoingNotificationIsStoredAsOutgoingNotIncoming() {
        val database = LocalDatabase(context)
        assertTrue(database.addIncomingNotification(
            person = "المستفيد",
            amount = 2500.0,
            currency = "YER",
            reference = "OUTGOING-WA-001",
            createdAt = System.currentTimeMillis(),
            note = "اختبار عملية صادرة",
            source = "واتساب",
            direction = "صادر"
        ))
        val operation = database.listOperations().single()
        assertEquals("صادر", operation.direction)
        assertEquals("بانتظار التسليم", operation.status)
        database.close()
    }

    @Test
    fun manuallyCompletedNotificationIsSavedDirectlyToOperationsWithOriginalTime() {
        val database = LocalDatabase(context)
        val receivedAt = System.currentTimeMillis() - 120_000L
        val id = database.addOperation(
            direction = "وارد",
            source = "واتساب",
            person = "مرسل مكتمل يدوياً",
            amount = 4200.0,
            currency = "YER",
            reference = "MANUAL-INBOX-001",
            status = "بانتظار التسليم",
            note = "تم استكمال بيانات الإشعار يدوياً",
            createdAt = receivedAt
        )
        val operation = database.listOperations().single()
        assertEquals(id, operation.id)
        assertEquals("بانتظار التسليم", operation.status)
        assertEquals(receivedAt, operation.createdAt)
        assertEquals("وارد", operation.direction)
        database.close()
    }

    @Test
    fun manuallyEditedIncompleteNotificationCanBeApproved() {
        val database = LocalDatabase(context)
        assertTrue(database.addIncomingNotification(
            person = "مرسل معروف",
            amount = 3200.0,
            currency = "YER",
            reference = "MANUAL-REVIEW-001",
            createdAt = System.currentTimeMillis(),
            note = "بيانات الإشعار غير مكتملة؛ يلزم التحقق اليدوي.",
            source = "واتساب",
            requiresReview = true
        ))
        val operation = database.listOperations().single()
        assertTrue(database.updateOperation(
            operation.id, operation.direction, operation.source, "مرسل تم التحقق منه",
            operation.amount, operation.currency, operation.reference, operation.note, operation.createdAt
        ))
        val edited = database.listOperations().single()
        assertFalse(edited.note.contains("بيانات الإشعار غير مكتملة"))
        assertTrue(database.updateStatus(operation.id, "بانتظار التسليم"))
        assertEquals("بانتظار التسليم", database.listOperations().single().status)
        database.close()
    }

    @Test
    fun manualEntryCannotBeAddedToAnEarlierClosedMonth() {
        val initial = LocalDatabase(context)
        initial.close()

        val previousMonth = java.util.Calendar.getInstance().apply {
            add(java.util.Calendar.MONTH, -1)
            set(java.util.Calendar.DAY_OF_MONTH, 1)
            set(java.util.Calendar.HOUR_OF_DAY, 12)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val periodKey = java.text.SimpleDateFormat("yyyy-MM", java.util.Locale.US)
            .format(previousMonth.time)
        val closedTimestamp = previousMonth.timeInMillis
        val encryptedFile = context.getDatabasePath("almalik_express_secure.db")
        val passphrase = SecureDatabaseKey.getOrCreate(context)
        val encrypted = SqlCipherDatabase.openDatabase(
            encryptedFile.absolutePath, passphrase, null, SqlCipherDatabase.OPEN_READWRITE
        )
        try {
            encrypted.insertOrThrow("monthly_closures", null, ContentValues().apply {
                put("month_key", periodKey)
                put("yer_in", 0.0); put("yer_out", 0.0)
                put("sar_in", 0.0); put("sar_out", 0.0)
                put("usd_in", 0.0); put("usd_out", 0.0)
                put("operation_count", 0); put("delivered_count", 0)
                put("pending_count", 0); put("duplicate_count", 0)
                put("closed_at", System.currentTimeMillis())
            })
        } finally {
            encrypted.close()
        }

        val database = LocalDatabase(context)
        assertThrows(IllegalStateException::class.java) {
            database.addOperation(
                "وارد", "محفظة شلن", "عملية بتاريخ مقفل", 100.0, "YER",
                "CLOSED-HISTORY-001", "بانتظار التسليم", "",
                createdAt = closedTimestamp
            )
        }
        assertTrue(database.listOperations().isEmpty())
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
