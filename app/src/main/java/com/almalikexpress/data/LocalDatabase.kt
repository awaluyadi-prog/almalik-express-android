package com.almalikexpress.data

import android.content.ContentValues
import android.content.Context
import net.sqlcipher.database.SQLiteDatabase
import net.sqlcipher.database.SQLiteOpenHelper
import com.almalikexpress.security.SecureDatabaseKey
import java.io.File
import java.text.Normalizer

data class UnparsedNotification(
    val id: Long, val source: String, val rawText: String,
    val receivedAt: Long, val fingerprint: String, val reason: String,
    val conversationKey: String = "", val senderKey: String = ""
)

data class MoneyOperation(
    val id: Long, val direction: String, val source: String, val person: String,
    val amount: Double, val currency: String, val reference: String,
    val createdAt: Long, val status: String, val note: String, val deliveredAt: Long?
)

data class AuditEntry(
    val id: Long, val operationId: Long, val oldStatus: String,
    val newStatus: String, val changedAt: Long
)

data class EditAuditEntry(
    val id: Long, val operationId: Long, val fieldName: String,
    val oldValue: String, val newValue: String, val changedAt: Long
)

data class ClosureRecord(
    val periodKey: String, val periodType: String,
    val yerIn: Double, val yerOut: Double,
    val sarIn: Double, val sarOut: Double,
    val usdIn: Double, val usdOut: Double,
    val operationCount: Int, val deliveredCount: Int,
    val pendingCount: Int, val reviewCount: Int,
    val duplicateCount: Int, val closedAt: Long
)

class LocalDatabase(context: Context) : SQLiteOpenHelper(context, SECURE_DATABASE_NAME, null, 9) {
    private val database: SQLiteDatabase

    init {
        SQLiteDatabase.loadLibs(context)
        val passphrase = SecureDatabaseKey.getOrCreate(context)
        migrateLegacyDatabase(context, passphrase)
        database = getWritableDatabase(passphrase)
    }

    private fun migrateLegacyDatabase(context: Context, passphrase: String) {
        val legacy = context.getDatabasePath(LEGACY_DATABASE_NAME)
        val secure = context.getDatabasePath(SECURE_DATABASE_NAME)
        val temporary = context.getDatabasePath(MIGRATING_DATABASE_NAME)

        fun tableRowCounts(db: SQLiteDatabase): Map<String, Long> {
            val counts = linkedMapOf<String, Long>()
            db.rawQuery(
                "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name",
                null
            ).use { tables ->
                while (tables.moveToNext()) {
                    val table = tables.getString(0)
                    val quotedTable = "${table.replace("\"", "\"\"")}"
                    db.rawQuery("SELECT COUNT(*) FROM \"$quotedTable\"", null).use { count ->
                        check(count.moveToFirst()) { "تعذر قراءة عدد سجلات جدول $table" }
                        counts[table] = count.getLong(0)
                    }
                }
            }
            return counts
        }

        fun verifyEncrypted(file: File, expectedCounts: Map<String, Long>? = null): Boolean {
            if (!file.exists() || file.length() == 0L) return false
            return try {
                val candidate = SQLiteDatabase.openDatabase(
                    file.absolutePath, passphrase, null, SQLiteDatabase.OPEN_READWRITE
                )
                try {
                    val hasOperations = candidate.rawQuery(
                        "SELECT name FROM sqlite_master WHERE type='table' AND name='operations'",
                        null
                    ).use { it.moveToFirst() }
                    if (!hasOperations) return false

                    val integrityOk = candidate.rawQuery("PRAGMA integrity_check", null).use {
                        it.moveToFirst() && it.getString(0).equals("ok", ignoreCase = true)
                    }
                    if (!integrityOk) return false

                    val cipherIntegrityOk = candidate.rawQuery("PRAGMA cipher_integrity_check", null).use {
                        // SQLCipher returns rows only for failed page HMAC checks; no rows means success.
                        !it.moveToFirst()
                    }
                    if (!cipherIntegrityOk) return false

                    expectedCounts == null || tableRowCounts(candidate) == expectedCounts
                } finally {
                    candidate.close()
                }
            } catch (_: Exception) {
                false
            }
        }

        // A completed migration may have been interrupted only while deleting the old plaintext file.
        if (secure.exists()) {
            check(verifyEncrypted(secure)) {
                "تعذر فتح قاعدة البيانات المشفرة. لم يتم حذف قاعدة البيانات القديمة."
            }
            if (legacy.exists()) {
                check(context.deleteDatabase(LEGACY_DATABASE_NAME) || !legacy.exists()) {
                    "تم فتح قاعدة البيانات المشفرة، لكن تعذر حذف النسخة القديمة غير المشفرة."
                }
            }
            return
        }

        if (!legacy.exists()) return

        // A temporary file makes migration restartable; the plaintext original stays untouched until verification.
        context.deleteDatabase(MIGRATING_DATABASE_NAME)
        try {
            val source = SQLiteDatabase.openDatabase(
                legacy.absolutePath, "", null, SQLiteDatabase.OPEN_READWRITE
            )
            val oldVersion: Int
            val sourceCounts: Map<String, Long>
            try {
                oldVersion = source.version
                sourceCounts = tableRowCounts(source)
                // SQLCipher ATTACH may fail to create a brand-new file in the app
                // database directory on some Android builds. Create the empty target
                // first; sqlcipher_export will populate it with the encrypted schema.
                temporary.parentFile?.let { parent ->
                    check(parent.exists() || parent.mkdirs()) {
                        "تعذر إنشاء مجلد قاعدة البيانات المؤقتة."
                    }
                }
                if (!temporary.exists()) {
                    check(temporary.createNewFile()) {
                        "تعذر إنشاء ملف قاعدة البيانات المؤقتة."
                    }
                }
                val targetPath = temporary.absolutePath.replace("'", "''")
                val safePassphrase = passphrase.replace("'", "''")
                source.rawExecSQL(
                    "ATTACH DATABASE '$targetPath' AS encrypted KEY '$safePassphrase'"
                )
                try {
                    // sqlcipher_export is a SELECT function; execute it as a query
                    // and consume the result instead of sending it through execSQL.
                    source.rawQuery("SELECT sqlcipher_export('encrypted')", null).use { result ->
                        check(result.moveToFirst()) { "لم يُرجع تصدير قاعدة البيانات نتيجة." }
                    }
                } finally {
                    source.rawExecSQL("DETACH DATABASE encrypted")
                }
            } finally {
                source.close()
            }

            check(verifyEncrypted(temporary, sourceCounts)) {
                "فشل التحقق من قاعدة البيانات بعد التشفير."
            }
            val encrypted = SQLiteDatabase.openDatabase(
                temporary.absolutePath, passphrase, null, SQLiteDatabase.OPEN_READWRITE
            )
            try {
                encrypted.version = oldVersion
            } finally {
                encrypted.close()
            }

            check(temporary.renameTo(secure)) {
                "تعذر تثبيت قاعدة البيانات المشفرة؛ بقيت البيانات القديمة كما هي."
            }
            check(context.deleteDatabase(LEGACY_DATABASE_NAME) || !legacy.exists()) {
                "تم تشفير قاعدة البيانات، لكن تعذر حذف النسخة القديمة غير المشفرة."
            }
        } catch (error: Exception) {
            if (temporary.exists()) context.deleteDatabase(MIGRATING_DATABASE_NAME)
            throw IllegalStateException(
                "تعذر تشفير قاعدة البيانات القديمة. لم نحذف ملف البيانات الأصلي. السبب: ${error.javaClass.simpleName}: ${error.message}",
                error
            )
        }
    }

    companion object {
        private const val LEGACY_DATABASE_NAME = "almalik_express.db"
        private const val SECURE_DATABASE_NAME = "almalik_express_secure.db"
        private const val MIGRATING_DATABASE_NAME = "almalik_express_migrating.db"
    }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE operations (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                direction TEXT NOT NULL, source TEXT NOT NULL, person TEXT NOT NULL,
                amount REAL NOT NULL, currency TEXT NOT NULL,
                reference TEXT NOT NULL DEFAULT '', created_at INTEGER NOT NULL,
                status TEXT NOT NULL, note TEXT NOT NULL DEFAULT '', delivered_at INTEGER
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX operations_reference_idx ON operations(source, reference)")
        db.execSQL("CREATE INDEX operations_created_idx ON operations(created_at)")
        createAuditTable(db)
        createEditAuditTable(db)
        createDailyClosuresTable(db)
        createMonthlyClosuresTable(db)
        createNotificationEventTable(db)
        createNotificationInboxTable(db)
    }

    private fun createNotificationInboxTable(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS notification_inbox (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                source TEXT NOT NULL,
                raw_text TEXT NOT NULL,
                received_at INTEGER NOT NULL,
                fingerprint TEXT NOT NULL,
                reason TEXT NOT NULL,
                conversation_key TEXT NOT NULL DEFAULT '',
                sender_key TEXT NOT NULL DEFAULT '',
                UNIQUE(source, fingerprint)
            )
        """.trimIndent())
    }

    private fun createNotificationEventTable(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS notification_events (
                source TEXT NOT NULL,
                fingerprint TEXT NOT NULL,
                operation_id INTEGER NOT NULL,
                created_at INTEGER NOT NULL,
                PRIMARY KEY(source, fingerprint),
                FOREIGN KEY(operation_id) REFERENCES operations(id)
            )
        """.trimIndent())
    }

    private fun createAuditTable(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS operation_audit (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                operation_id INTEGER NOT NULL,
                old_status TEXT NOT NULL,
                new_status TEXT NOT NULL,
                changed_at INTEGER NOT NULL,
                FOREIGN KEY(operation_id) REFERENCES operations(id)
            )
        """.trimIndent())
    }

    private fun createEditAuditTable(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS operation_edit_audit (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                operation_id INTEGER NOT NULL,
                field_name TEXT NOT NULL,
                old_value TEXT NOT NULL,
                new_value TEXT NOT NULL,
                changed_at INTEGER NOT NULL,
                FOREIGN KEY(operation_id) REFERENCES operations(id)
            )
        """.trimIndent())
    }

    private fun createDailyClosuresTable(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS daily_closures (
                date_key TEXT PRIMARY KEY,
                yer_in REAL NOT NULL, yer_out REAL NOT NULL,
                sar_in REAL NOT NULL, sar_out REAL NOT NULL,
                usd_in REAL NOT NULL, usd_out REAL NOT NULL,
                operation_count INTEGER NOT NULL,
                delivered_count INTEGER NOT NULL,
                pending_count INTEGER NOT NULL,
                review_count INTEGER NOT NULL,
                duplicate_count INTEGER NOT NULL,
                closed_at INTEGER NOT NULL
            )
        """.trimIndent())
    }

    private fun createMonthlyClosuresTable(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS monthly_closures (
                month_key TEXT PRIMARY KEY,
                yer_in REAL NOT NULL, yer_out REAL NOT NULL,
                sar_in REAL NOT NULL, sar_out REAL NOT NULL,
                usd_in REAL NOT NULL, usd_out REAL NOT NULL,
                operation_count INTEGER NOT NULL,
                delivered_count INTEGER NOT NULL,
                pending_count INTEGER NOT NULL,
                duplicate_count INTEGER NOT NULL,
                closed_at INTEGER NOT NULL
            )
        """.trimIndent())
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createAuditTable(db)
        if (oldVersion < 3) createEditAuditTable(db)
        if (oldVersion < 4) db.execSQL("ALTER TABLE operations ADD COLUMN delivered_at INTEGER")
        if (oldVersion < 5) createDailyClosuresTable(db)
        if (oldVersion < 6) createMonthlyClosuresTable(db)
        if (oldVersion < 7) createNotificationEventTable(db)
        if (oldVersion < 8) createNotificationInboxTable(db)
        else if (oldVersion < 9) {
            db.execSQL("ALTER TABLE notification_inbox ADD COLUMN conversation_key TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE notification_inbox ADD COLUMN sender_key TEXT NOT NULL DEFAULT ''")
        }
    }

    private fun dayBounds(timestamp: Long = System.currentTimeMillis()): Pair<Long, Long> {
        val cal = java.util.Calendar.getInstance().apply {
            timeInMillis = timestamp
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val start = cal.timeInMillis
        cal.add(java.util.Calendar.DAY_OF_MONTH, 1)
        return start to cal.timeInMillis
    }

    private fun dayKey(timestamp: Long): String =
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(timestamp))

    fun isTodayClosed(): Boolean {
        val key = dayKey(System.currentTimeMillis())
        database.query("daily_closures", arrayOf("date_key"), "date_key=?", arrayOf(key), null, null, null).use {
            return it.moveToFirst()
        }
    }

    fun closeToday(): String {
        val (start, end) = dayBounds()
        val key = dayKey(start)
        val db = database
        db.beginTransaction()
        try {
            if (isMonthClosed(db, start)) return "month_closed"
            db.query("daily_closures", arrayOf("date_key"), "date_key=?", arrayOf(key), null, null, null).use {
                if (it.moveToFirst()) return "already_closed"
            }
            val rows = mutableListOf<MoneyOperation>()
            db.query("operations", null, "created_at>=? AND created_at<?", arrayOf(start.toString(), end.toString()), null, null, null).use { cursor ->
                while (cursor.moveToNext()) rows += MoneyOperation(
                    cursor.getLong(cursor.getColumnIndexOrThrow("id")),
                    cursor.getString(cursor.getColumnIndexOrThrow("direction")),
                    cursor.getString(cursor.getColumnIndexOrThrow("source")),
                    cursor.getString(cursor.getColumnIndexOrThrow("person")),
                    cursor.getDouble(cursor.getColumnIndexOrThrow("amount")),
                    cursor.getString(cursor.getColumnIndexOrThrow("currency")),
                    cursor.getString(cursor.getColumnIndexOrThrow("reference")),
                    cursor.getLong(cursor.getColumnIndexOrThrow("created_at")),
                    cursor.getString(cursor.getColumnIndexOrThrow("status")),
                    cursor.getString(cursor.getColumnIndexOrThrow("note")),
                    if (cursor.isNull(cursor.getColumnIndexOrThrow("delivered_at"))) null else cursor.getLong(cursor.getColumnIndexOrThrow("delivered_at"))
                )
            }
            if (rows.any { it.status == "يحتاج مراجعة" }) return "needs_review"
            val valid = rows.filter { it.status != "مكرر ملغي" }
            fun total(currency: String, direction: String): Double =
                valid.filter { it.currency == currency && it.direction == direction }.sumOf { it.amount }
            db.insertOrThrow("daily_closures", null, ContentValues().apply {
                put("date_key", key)
                put("yer_in", total("YER", "وارد")); put("yer_out", total("YER", "صادر"))
                put("sar_in", total("SAR", "وارد")); put("sar_out", total("SAR", "صادر"))
                put("usd_in", total("USD", "وارد")); put("usd_out", total("USD", "صادر"))
                put("operation_count", valid.size)
                put("delivered_count", valid.count { it.status == "تم التسليم" })
                put("pending_count", valid.count { it.status == "بانتظار التسليم" })
                put("review_count", rows.count { it.status == "يحتاج مراجعة" })
                put("duplicate_count", rows.count { it.status == "مكرر ملغي" })
                put("closed_at", System.currentTimeMillis())
            })
            db.setTransactionSuccessful()
            return "closed"
        } finally {
            db.endTransaction()
        }
    }

    private fun isOperationTimestampClosed(db: SQLiteDatabase, timestamp: Long): Boolean {
        val key = dayKey(timestamp)
        val dayClosed = db.query("daily_closures", arrayOf("date_key"), "date_key=?", arrayOf(key), null, null, null).use { it.moveToFirst() }
        return dayClosed || isMonthClosed(db, timestamp)
    }

    private fun isOperationDayClosed(db: SQLiteDatabase, operationId: Long): Boolean {
        var timestamp: Long? = null
        db.query("operations", arrayOf("created_at"), "id=?", arrayOf(operationId.toString()), null, null, null).use {
            if (it.moveToFirst()) timestamp = it.getLong(0)
        }
        return timestamp?.let { value ->
            val key = dayKey(value)
            val dayClosed = db.query("daily_closures", arrayOf("date_key"), "date_key=?", arrayOf(key), null, null, null).use { it.moveToFirst() }
            dayClosed || isMonthClosed(db, value)
        } ?: true
    }

    private fun monthBounds(timestamp: Long = System.currentTimeMillis()): Pair<Long, Long> {
        val cal = java.util.Calendar.getInstance().apply {
            timeInMillis = timestamp
            set(java.util.Calendar.DAY_OF_MONTH, 1)
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val start = cal.timeInMillis
        cal.add(java.util.Calendar.MONTH, 1)
        return start to cal.timeInMillis
    }

    private fun monthKey(timestamp: Long): String =
        java.text.SimpleDateFormat("yyyy-MM", java.util.Locale.US).format(java.util.Date(timestamp))

    fun isCurrentMonthClosed(): Boolean {
        val key = monthKey(System.currentTimeMillis())
        database.query("monthly_closures", arrayOf("month_key"), "month_key=?", arrayOf(key), null, null, null).use {
            return it.moveToFirst()
        }
    }

    fun closeCurrentMonth(): String {
        val monthCalendar = java.util.Calendar.getInstance()
        if (monthCalendar.get(java.util.Calendar.DAY_OF_MONTH) != monthCalendar.getActualMaximum(java.util.Calendar.DAY_OF_MONTH)) return "month_not_ended"
        val (start, end) = monthBounds()
        val key = monthKey(start)
        val db = database
        db.beginTransaction()
        try {
            db.query("monthly_closures", arrayOf("month_key"), "month_key=?", arrayOf(key), null, null, null).use {
                if (it.moveToFirst()) return "already_closed"
            }
            val rows = mutableListOf<MoneyOperation>()
            db.query("operations", null, "created_at>=? AND created_at<?", arrayOf(start.toString(), end.toString()), null, null, null).use { cursor ->
                while (cursor.moveToNext()) rows += MoneyOperation(
                    cursor.getLong(cursor.getColumnIndexOrThrow("id")),
                    cursor.getString(cursor.getColumnIndexOrThrow("direction")),
                    cursor.getString(cursor.getColumnIndexOrThrow("source")),
                    cursor.getString(cursor.getColumnIndexOrThrow("person")),
                    cursor.getDouble(cursor.getColumnIndexOrThrow("amount")),
                    cursor.getString(cursor.getColumnIndexOrThrow("currency")),
                    cursor.getString(cursor.getColumnIndexOrThrow("reference")),
                    cursor.getLong(cursor.getColumnIndexOrThrow("created_at")),
                    cursor.getString(cursor.getColumnIndexOrThrow("status")),
                    cursor.getString(cursor.getColumnIndexOrThrow("note")),
                    if (cursor.isNull(cursor.getColumnIndexOrThrow("delivered_at"))) null else cursor.getLong(cursor.getColumnIndexOrThrow("delivered_at"))
                )
            }
            if (rows.any { it.status == "يحتاج مراجعة" }) return "needs_review"
            val valid = rows.filter { it.status != "مكرر ملغي" }
            fun total(currency: String, direction: String): Double =
                valid.filter { it.currency == currency && it.direction == direction }.sumOf { it.amount }
            db.insertOrThrow("monthly_closures", null, ContentValues().apply {
                put("month_key", key)
                put("yer_in", total("YER", "وارد")); put("yer_out", total("YER", "صادر"))
                put("sar_in", total("SAR", "وارد")); put("sar_out", total("SAR", "صادر"))
                put("usd_in", total("USD", "وارد")); put("usd_out", total("USD", "صادر"))
                put("operation_count", valid.size)
                put("delivered_count", valid.count { it.status == "تم التسليم" })
                put("pending_count", valid.count { it.status == "بانتظار التسليم" })
                put("duplicate_count", rows.count { it.status == "مكرر ملغي" })
                put("closed_at", System.currentTimeMillis())
            })
            db.setTransactionSuccessful()
            return "closed"
        } finally {
            db.endTransaction()
        }
    }

    private fun isMonthClosed(db: SQLiteDatabase, timestamp: Long): Boolean {
        val key = monthKey(timestamp)
        db.query("monthly_closures", arrayOf("month_key"), "month_key=?", arrayOf(key), null, null, null).use {
            return it.moveToFirst()
        }
    }

    private fun validOperationFields(direction: String, source: String, person: String, amount: Double, currency: String): Boolean =
        direction in setOf("وارد", "صادر") &&
            source in setOf("محفظة شلن", "بنك الشرق اليمني", "بنك الكريمي", "إيزي كاش", "Haseb Payment", "واتساب") &&
            person.isNotBlank() && amount.isFinite() && amount > 0.0 &&
            currency in setOf("YER", "SAR", "USD")

    fun addOperation(
        direction: String, source: String, person: String, amount: Double,
        currency: String, reference: String, status: String, note: String
    ): Long {
        require(validOperationFields(direction, source, person, amount, currency)) {
            "تحقق من نوع العملية والمصدر والاسم والمبلغ والعملة."
        }
        val expectedStatus = if (reference.isBlank()) "يحتاج مراجعة" else "بانتظار التسليم"
        require(status == expectedStatus) { "حالة العملية لا تطابق اكتمال بياناتها." }
        if (isTodayClosed() || isCurrentMonthClosed()) throw IllegalStateException("الفترة مقفلة ولا يمكن إضافة عمليات جديدة.")
        if (reference.isNotBlank()) {
            database.query("operations", arrayOf("id"), "source=? AND reference=?",
                arrayOf(source, reference), null, null, null).use {
                if (it.moveToFirst()) throw IllegalArgumentException("رقم الحوالة مسجل مسبقاً لهذا المصدر.")
            }
        }
        val values = ContentValues().apply {
            put("direction", direction); put("source", source); put("person", person)
            put("amount", amount); put("currency", currency); put("reference", reference)
            put("created_at", System.currentTimeMillis())
            put("status", status)
            put("note", if (reference.isBlank()) listOf(note, "رقم المرجع غير موجود في الإشعار؛ يلزم استكماله.").filter { it.isNotBlank() }.joinToString(" • ") else note)
        }
        return database.insertOrThrow("operations", null, values)
    }


    /**
     * Shared identity normalization for cautious same-source and bank-to-WhatsApp matching.
     */
    private fun normalizeTransferIdentity(value: String): String =
        Normalizer.normalize(value.lowercase(java.util.Locale.ROOT), Normalizer.Form.NFD)
            .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
            .replace('ى', 'ي')
            .replace(Regex("\\p{M}+"), "")
            .filter { it.isLetterOrDigit() }

    /**
     * Stores a parsed financial notification. Direction is explicit and participates in
     * every duplicate/matching decision; incoming and outgoing records are never merged.
     */
    fun addIncomingNotification(
        person: String,
        amount: Double,
        currency: String,
        reference: String,
        createdAt: Long,
        note: String,
        source: String = "محفظة شلن",
        requiresReview: Boolean = false,
        allowFuzzyCrossSourceMatch: Boolean = false,
        direction: String = "وارد",
        notificationFingerprint: String = ""
    ): Boolean {
        require(direction in setOf("وارد", "صادر") &&
            amount.isFinite() && amount > 0.0 && currency in setOf("YER", "SAR", "USD") &&
            source in setOf("محفظة شلن", "بنك الشرق اليمني", "بنك الكريمي", "إيزي كاش", "Haseb Payment", "واتساب")) {
            "بيانات المبلغ أو العملة أو المصدر أو اتجاه العملية غير صالحة."
        }
        val db = database
        db.beginTransaction()
        try {
            fun recordEvent(operationId: Long) {
                if (notificationFingerprint.isNotBlank()) {
                    db.insertWithOnConflict("notification_events", null, ContentValues().apply {
                        put("source", source)
                        put("fingerprint", notificationFingerprint)
                        put("operation_id", operationId)
                        put("created_at", System.currentTimeMillis())
                    }, SQLiteDatabase.CONFLICT_IGNORE)
                    db.delete("notification_inbox", "source=? AND fingerprint=?",
                        arrayOf(source, notificationFingerprint))
                }
            }
            if (notificationFingerprint.isNotBlank()) {
                db.query("notification_events", arrayOf("operation_id"), "source=? AND fingerprint=?",
                    arrayOf(source, notificationFingerprint), null, null, null).use {
                    if (it.moveToFirst()) {
                        db.delete("notification_inbox", "source=? AND fingerprint=?",
                            arrayOf(source, notificationFingerprint))
                        db.setTransactionSuccessful()
                        return false
                    }
                }
            }

            var duplicateReference = false
            var crossSourceReferenceConflict = false
            if (reference.isNotBlank()) {
                val sameSourceRows = mutableListOf<MoneyOperation>()
                db.query(
                    "operations",
                    arrayOf("id", "direction", "source", "person", "amount", "currency", "reference", "created_at", "status", "note", "delivered_at"),
                    "source=? AND reference=?",
                    arrayOf(source, reference), null, null, null
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        duplicateReference = true
                        sameSourceRows += MoneyOperation(
                            cursor.getLong(cursor.getColumnIndexOrThrow("id")),
                            cursor.getString(cursor.getColumnIndexOrThrow("direction")),
                            cursor.getString(cursor.getColumnIndexOrThrow("source")),
                            cursor.getString(cursor.getColumnIndexOrThrow("person")),
                            cursor.getDouble(cursor.getColumnIndexOrThrow("amount")),
                            cursor.getString(cursor.getColumnIndexOrThrow("currency")),
                            cursor.getString(cursor.getColumnIndexOrThrow("reference")),
                            cursor.getLong(cursor.getColumnIndexOrThrow("created_at")),
                            cursor.getString(cursor.getColumnIndexOrThrow("status")),
                            cursor.getString(cursor.getColumnIndexOrThrow("note")),
                            if (cursor.isNull(cursor.getColumnIndexOrThrow("delivered_at"))) null
                            else cursor.getLong(cursor.getColumnIndexOrThrow("delivered_at"))
                        )
                    }
                }
                val sameSourceCandidates = sameSourceRows.filter { existing ->
                    existing.status != "مكرر ملغي" &&
                        existing.direction == direction &&
                        existing.currency == currency &&
                        kotlin.math.abs(existing.amount - amount) < 0.000001 &&
                        person.isNotBlank() &&
                        normalizeTransferIdentity(existing.person) == normalizeTransferIdentity(person)
                }
                if (sameSourceCandidates.size == 1 && sameSourceRows.size == 1) {
                    val existing = sameSourceCandidates.single()
                    val repeatNote = "تم تجاهل إعادة وصول إشعار العملية نفسها من المصدر ذاته."
                    if (!existing.note.contains(repeatNote)) {
                        db.update("operations", ContentValues().apply {
                            put("note", listOf(existing.note, repeatNote).filter { it.isNotBlank() }.joinToString(" • "))
                        }, "id=?", arrayOf(existing.id.toString()))
                    }
                    recordEvent(existing.id)
                    db.setTransactionSuccessful()
                    return false
                }

                val exactMatches = mutableListOf<Pair<Long, String>>()
                db.query(
                    "operations",
                    arrayOf("id", "source", "person", "note", "amount", "currency", "direction"),
                    "reference=? AND source<>? AND status<>?",
                    arrayOf(reference, source, "مكرر ملغي"), null, null, null
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val existingSource = cursor.getString(cursor.getColumnIndexOrThrow("source"))
                        val isBankWhatsAppPair = (source == "واتساب") != (existingSource == "واتساب")
                        val existingPerson = cursor.getString(cursor.getColumnIndexOrThrow("person")).orEmpty()
                        val samePerson = person.isNotBlank() && existingPerson.isNotBlank() &&
                            normalizeTransferIdentity(existingPerson) == normalizeTransferIdentity(person)
                        val sameDirection = cursor.getString(cursor.getColumnIndexOrThrow("direction")) == direction
                        val sameAmountCurrency =
                            cursor.getString(cursor.getColumnIndexOrThrow("currency")) == currency &&
                            kotlin.math.abs(cursor.getDouble(cursor.getColumnIndexOrThrow("amount")) - amount) < 0.000001
                        if (isBankWhatsAppPair && sameDirection && sameAmountCurrency && samePerson) {
                            exactMatches += cursor.getLong(cursor.getColumnIndexOrThrow("id")) to
                                cursor.getString(cursor.getColumnIndexOrThrow("note")).orEmpty()
                        } else {
                            crossSourceReferenceConflict = true
                        }
                    }
                }
                if (exactMatches.size == 1 && !crossSourceReferenceConflict) {
                    val (existingId, existingNote) = exactMatches.single()
                    val sourceNote = "ورد الإشعار نفسه أيضاً عبر: $source."
                    if (!existingNote.contains(sourceNote)) {
                        db.update("operations", ContentValues().apply {
                            put("note", listOf(existingNote, sourceNote).filter { it.isNotBlank() }.joinToString(" • "))
                        }, "id=?", arrayOf(existingId.toString()))
                    }
                    recordEvent(existingId)
                    db.setTransactionSuccessful()
                    return false
                }
                if (exactMatches.size > 1) crossSourceReferenceConflict = true
            }
            var possibleCrossSourceCandidate = false
            if (!duplicateReference && !crossSourceReferenceConflict &&
                allowFuzzyCrossSourceMatch && person.isNotBlank()) {
                val candidates = mutableListOf<Pair<Long, String>>()
                var nearbyCandidateCount = 0
                db.query(
                    "operations",
                    arrayOf("id", "source", "person", "created_at", "note"),
                    "direction=? AND source<>? AND currency=? AND ABS(amount-?)<0.000001 AND status<>?",
                    arrayOf(direction, source, currency, amount.toString(), "مكرر ملغي"),
                    null, null, null
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val existingPerson = cursor.getString(cursor.getColumnIndexOrThrow("person")).orEmpty()
                        val existingTime = cursor.getLong(cursor.getColumnIndexOrThrow("created_at"))
                        if (kotlin.math.abs(existingTime - createdAt) <= 120_000L) {
                            nearbyCandidateCount++
                            val existingSource = cursor.getString(cursor.getColumnIndexOrThrow("source"))
                            val isBankWhatsAppPair = (source == "واتساب") != (existingSource == "واتساب")
                            if (isBankWhatsAppPair &&
                                normalizeTransferIdentity(existingPerson) == normalizeTransferIdentity(person)) {
                                candidates += cursor.getLong(cursor.getColumnIndexOrThrow("id")) to
                                    cursor.getString(cursor.getColumnIndexOrThrow("note")).orEmpty()
                            }
                        }
                    }
                }
                if (candidates.size == 1 && nearbyCandidateCount == 1) {
                    val (existingId, existingNote) = candidates.single()
                    val sourceNote = "تمت مطابقة إشعار $source مع عملية من مصدر آخر بالاتجاه والمرسل والمبلغ والعملة والوقت؛ لم تُنشأ عملية ثانية."
                    if (!existingNote.contains(sourceNote)) {
                        db.update("operations", ContentValues().apply {
                            put("note", listOf(existingNote, sourceNote).filter { it.isNotBlank() }.joinToString(" • "))
                        }, "id=?", arrayOf(existingId.toString()))
                    }
                    recordEvent(existingId)
                    db.setTransactionSuccessful()
                    return false
                } else if (nearbyCandidateCount > 0) {
                    possibleCrossSourceCandidate = true
                }
            }

            val closedPeriod = isOperationTimestampClosed(db, createdAt)
            val needsReview = requiresReview || person.isBlank() || reference.isBlank() ||
                closedPeriod || duplicateReference || crossSourceReferenceConflict || possibleCrossSourceCandidate
            val reviewReasons = buildList {
                if (requiresReview) add("بيانات الإشعار غير مكتملة؛ يلزم التحقق اليدوي.")
                if (reference.isBlank()) add("رقم المرجع غير موجود في الإشعار؛ يلزم استكماله.")
                if (duplicateReference) add("رقم المرجع مكرر لهذا المصدر؛ تحقق من العملية ثم اختر مكرر ملغي إذا كانت مكررة.")
                if (crossSourceReferenceConflict) add("ظهر رقم المرجع من مصدر آخر دون تطابق آمن بين قناة البنك وواتساب أو مع اختلاف الاتجاه أو المبلغ أو العملة؛ لم يتم الدمج ويلزم التحقق اليدوي.")
                if (possibleCrossSourceCandidate) add("يوجد إشعار من مصدر آخر قريب في الوقت وبنفس المبلغ والعملة؛ لم يتم الدمج تلقائياً لوجود تطابق محتمل أو ملتبس.")
                if (closedPeriod) add("إشعار مالي لفترة مقفلة؛ يتطلب مراجعة ولا يغيّر كشف الإقفال.")
            }
            val reviewNote = (listOf(note) + reviewReasons).filter { it.isNotBlank() }.joinToString(" • ")
            val values = ContentValues().apply {
                put("direction", direction)
                put("source", source)
                put("person", person.ifBlank { "غير محدد" })
                put("amount", amount)
                put("currency", currency)
                put("reference", reference)
                put("created_at", createdAt)
                put("status", if (needsReview) "يحتاج مراجعة" else "بانتظار التسليم")
                put("note", reviewNote)
            }
            val operationId = db.insertOrThrow("operations", null, values)
            recordEvent(operationId)
            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
        }
    }

    fun saveUnparsedNotification(
        source: String,
        rawText: String,
        receivedAt: Long,
        fingerprint: String,
        reason: String,
        conversationKey: String = "",
        senderKey: String = ""
    ): Boolean {
        require(source in setOf("محفظة شلن", "بنك الشرق اليمني", "بنك الكريمي", "إيزي كاش", "Haseb Payment", "واتساب") &&
            rawText.isNotBlank() && fingerprint.isNotBlank()) {
            "بيانات الإشعار غير المكتمل غير صالحة."
        }
        database.query(
            "notification_events", arrayOf("operation_id"), "source=? AND fingerprint=?",
            arrayOf(source, fingerprint), null, null, null
        ).use {
            if (it.moveToFirst()) return false
        }
        val inserted = database.insertWithOnConflict("notification_inbox", null, ContentValues().apply {
            put("source", source)
            put("raw_text", rawText)
            put("received_at", receivedAt)
            put("fingerprint", fingerprint)
            put("reason", reason)
            put("conversation_key", conversationKey)
            put("sender_key", senderKey)
        }, SQLiteDatabase.CONFLICT_IGNORE)
        return inserted != -1L
    }

    fun listUnparsedNotifications(): List<UnparsedNotification> {
        val result = mutableListOf<UnparsedNotification>()
        database.query("notification_inbox", null, null, null, null, null, "received_at DESC, id DESC").use { c ->
            while (c.moveToNext()) result += UnparsedNotification(
                c.getLong(c.getColumnIndexOrThrow("id")),
                c.getString(c.getColumnIndexOrThrow("source")),
                c.getString(c.getColumnIndexOrThrow("raw_text")),
                c.getLong(c.getColumnIndexOrThrow("received_at")),
                c.getString(c.getColumnIndexOrThrow("fingerprint")),
                c.getString(c.getColumnIndexOrThrow("reason")),
                c.getString(c.getColumnIndexOrThrow("conversation_key")),
                c.getString(c.getColumnIndexOrThrow("sender_key"))
            )
        }
        return result
    }

    fun listRecentWhatsAppFragments(
        conversationKey: String,
        senderKey: String,
        receivedAt: Long
    ): List<UnparsedNotification> {
        if (conversationKey.isBlank() || senderKey.isBlank()) return emptyList()
        val result = mutableListOf<UnparsedNotification>()
        database.query(
            "notification_inbox", null,
            "source=? AND conversation_key=? AND sender_key=? AND received_at BETWEEN ? AND ?",
            arrayOf("واتساب", conversationKey, senderKey,
                (receivedAt - 90_000L).toString(), receivedAt.toString()),
            null, null, "received_at DESC, id DESC", "3"
        ).use { c ->
            while (c.moveToNext()) result += UnparsedNotification(
                c.getLong(c.getColumnIndexOrThrow("id")),
                c.getString(c.getColumnIndexOrThrow("source")),
                c.getString(c.getColumnIndexOrThrow("raw_text")),
                c.getLong(c.getColumnIndexOrThrow("received_at")),
                c.getString(c.getColumnIndexOrThrow("fingerprint")),
                c.getString(c.getColumnIndexOrThrow("reason")),
                c.getString(c.getColumnIndexOrThrow("conversation_key")),
                c.getString(c.getColumnIndexOrThrow("sender_key"))
            )
        }
        return result.sortedBy { it.receivedAt }
    }

    fun deleteUnparsedNotifications(ids: List<Long>): Int {
        if (ids.isEmpty()) return 0
        val placeholders = ids.joinToString(",") { "?" }
        return database.delete(
            "notification_inbox",
            "id IN ($placeholders)",
            ids.map { it.toString() }.toTypedArray()
        )
    }

    fun deleteRelatedUnparsedNotifications(source: String, completeText: String, receivedAt: Long): Int {
        // A shared reference is the only safe automatic link between a partial alert
        // and a completed message. Amount/currency or substring overlap alone can
        // describe two separate transfers, so ambiguous fragments remain for review.
        val referencePattern = Regex(
            """(?i)(?:رقم\s*(?:ال)?مرجع|المرجع|reference|ref|قيد\s*رقم|رقم\s*القيد|رقم\s*السند|رقم\s*العملية)\s*[:：#-]?\s*([A-Za-z0-9-]{4,})"""
        )
        fun normalizeReferenceDigits(value: String): String = buildString {
            value.forEach { ch ->
                append(when (ch) {
                    in '٠'..'٩' -> ('0'.code + (ch.code - '٠'.code)).toChar()
                    in '۰'..'۹' -> ('0'.code + (ch.code - '۰'.code)).toChar()
                    else -> ch
                })
            }
        }
        val completeReference = referencePattern.find(normalizeReferenceDigits(completeText))
            ?.groupValues?.get(1)?.uppercase() ?: return 0
        val candidates = mutableListOf<Long>()
        database.query(
            "notification_inbox",
            arrayOf("id", "raw_text"),
            "source=? AND received_at BETWEEN ? AND ?",
            arrayOf(source, (receivedAt - 120_000L).toString(), (receivedAt + 120_000L).toString()),
            null, null, null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val raw = cursor.getString(cursor.getColumnIndexOrThrow("raw_text"))
                val partialReference = referencePattern.find(normalizeReferenceDigits(raw))?.groupValues?.get(1)
                    ?.uppercase()
                if (partialReference != null && partialReference == completeReference) {
                    candidates += cursor.getLong(cursor.getColumnIndexOrThrow("id"))
                }
            }
        }
        if (candidates.size != 1) return 0
        return database.delete("notification_inbox", "id=?", arrayOf(candidates.single().toString()))
    }

    fun deleteUnparsedNotification(id: Long): Boolean =
        database.delete("notification_inbox", "id=?", arrayOf(id.toString())) == 1

    fun listOperations(): List<MoneyOperation> {
        val result = mutableListOf<MoneyOperation>()
        database.query("operations", null, null, null, null, null, "created_at DESC, id DESC").use { c ->
            while (c.moveToNext()) result += MoneyOperation(
                c.getLong(c.getColumnIndexOrThrow("id")),
                c.getString(c.getColumnIndexOrThrow("direction")),
                c.getString(c.getColumnIndexOrThrow("source")),
                c.getString(c.getColumnIndexOrThrow("person")),
                c.getDouble(c.getColumnIndexOrThrow("amount")),
                c.getString(c.getColumnIndexOrThrow("currency")),
                c.getString(c.getColumnIndexOrThrow("reference")),
                c.getLong(c.getColumnIndexOrThrow("created_at")),
                c.getString(c.getColumnIndexOrThrow("status")),
                c.getString(c.getColumnIndexOrThrow("note")),
                if (c.isNull(c.getColumnIndexOrThrow("delivered_at"))) null else c.getLong(c.getColumnIndexOrThrow("delivered_at"))
            )
        }
        return result
    }

    fun updateOperation(id: Long, direction: String, source: String, person: String, amount: Double, currency: String, reference: String, note: String, createdAt: Long): Boolean {
        if (!validOperationFields(direction, source, person, amount, currency)) return false
        val db = database
        db.beginTransaction()
        try {
            if (isOperationDayClosed(db, id) || isOperationTimestampClosed(db, createdAt)) return false
            val old = ContentValues()
            db.query("operations", arrayOf("direction", "source", "person", "amount", "currency", "reference", "note", "created_at"),
                "id=?", arrayOf(id.toString()), null, null, null).use { c ->
                if (!c.moveToFirst()) return false
                for (i in 0 until c.columnCount) old.put(c.getColumnName(i), c.getString(i))
            }
            if (reference.isNotBlank()) {
                db.query("operations", arrayOf("id"), "source=? AND reference=? AND id<>?",
                    arrayOf(source, reference, id.toString()), null, null, null).use {
                    if (it.moveToFirst()) return false
                }
            }
            val previousTimestamp = old.getAsString("created_at")?.toLongOrNull()
            val previousReference = old.getAsString("reference") ?: ""
            val previousSource = old.getAsString("source") ?: ""
            var effectiveNote = note
            if (reference.isNotBlank()) {
                effectiveNote = effectiveNote.replace("رقم المرجع غير موجود في الإشعار؛ يلزم استكماله.", "").trim()
            }
            if (reference != previousReference || source != previousSource) {
                effectiveNote = effectiveNote.replace("رقم المرجع مكرر لهذا المصدر؛ تحقق من العملية ثم اختر مكرر ملغي إذا كانت مكررة.", "").trim()
            }
            val dateMinuteChanged = previousTimestamp?.let {
                Math.floorDiv(it, 60_000L) != Math.floorDiv(createdAt, 60_000L)
            } == true
            if (dateMinuteChanged) {
                effectiveNote = effectiveNote.replace("تاريخ الإشعار غير مكتمل أو غير صالح؛ يلزم التحقق اليدوي.", "").trim()
            }
            val next = linkedMapOf(
                "direction" to direction, "source" to source, "person" to person,
                "amount" to amount.toString(), "currency" to currency,
                "reference" to reference, "note" to effectiveNote, "created_at" to createdAt.toString()
            )
            val labels = mapOf(
                "direction" to "نوع العملية", "source" to "المصدر", "person" to "الاسم",
                "amount" to "المبلغ", "currency" to "العملة", "reference" to "رقم الحوالة",
                "note" to "الملاحظات", "created_at" to "تاريخ العملية"
            )
            val now = System.currentTimeMillis()
            next.forEach { (field, value) ->
                val before = old.getAsString(field) ?: ""
                if (before != value) db.insertOrThrow("operation_edit_audit", null, ContentValues().apply {
                    put("operation_id", id); put("field_name", labels[field] ?: field)
                    put("old_value", before); put("new_value", value); put("changed_at", now)
                })
            }
            val changed = db.update("operations", ContentValues().apply {
                put("direction", direction); put("source", source); put("person", person)
                put("amount", amount); put("currency", currency); put("reference", reference); put("note", effectiveNote); put("created_at", createdAt)
            }, "id=?", arrayOf(id.toString()))
            if (changed != 1) return false
            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Atomically confirms delivery for a selected batch. Any invalid, already changed,
     * or closed-period operation rejects the whole batch.
     */
    fun markDeliveredBatch(ids: Set<Long>): Int {
        if (ids.isEmpty()) return 0
        val db = database
        db.beginTransaction()
        try {
            val now = System.currentTimeMillis()
            val eligible = mutableListOf<Long>()
            ids.forEach { id ->
                var status: String? = null
                db.query("operations", arrayOf("status"), "id=?", arrayOf(id.toString()), null, null, null).use {
                    if (it.moveToFirst()) status = it.getString(0)
                }
                if (status != "بانتظار التسليم" || isOperationDayClosed(db, id)) return 0
                eligible += id
            }
            eligible.forEach { id ->
                val changed = db.update("operations", ContentValues().apply {
                    put("status", "تم التسليم")
                    put("delivered_at", now)
                }, "id=? AND status=?", arrayOf(id.toString(), "بانتظار التسليم"))
                if (changed != 1) return 0
                db.insertOrThrow("operation_audit", null, ContentValues().apply {
                    put("operation_id", id)
                    put("old_status", "بانتظار التسليم")
                    put("new_status", "تم التسليم")
                    put("changed_at", now)
                })
            }
            db.setTransactionSuccessful()
            return eligible.size
        } finally {
            db.endTransaction()
        }
    }

    fun updateStatus(id: Long, status: String): Boolean {
        val db = database
        db.beginTransaction()
        try {
            var oldStatus: String? = null
            db.query("operations", arrayOf("status"), "id=?", arrayOf(id.toString()), null, null, null).use { c ->
                if (c.moveToFirst()) oldStatus = c.getString(0)
            }
            // A late review record in a closed period may be canceled as a duplicate only.
            // Existing closed-period operations and snapshots remain unchanged.
            if (isOperationDayClosed(db, id) &&
                !(status == "مكرر ملغي" && oldStatus == "يحتاج مراجعة")) return false
            val allowedStatuses = setOf("بانتظار التسليم", "تم التسليم", "يحتاج مراجعة", "مكرر ملغي")
            if (status !in allowedStatuses || oldStatus == null || oldStatus == "مكرر ملغي" || oldStatus == "تم التسليم") return false
            val allowedTransition = when (status) {
                "تم التسليم" -> oldStatus == "بانتظار التسليم"
                "مكرر ملغي" -> oldStatus == "بانتظار التسليم" || oldStatus == "يحتاج مراجعة"
                "يحتاج مراجعة" -> oldStatus == "بانتظار التسليم"
                "بانتظار التسليم" -> oldStatus == "يحتاج مراجعة"
                else -> false
            }
            if (!allowedTransition || oldStatus == status) return false
            if (oldStatus == "يحتاج مراجعة" && status == "بانتظار التسليم") {
                var reviewReady = false
                db.query("operations", arrayOf("person", "reference", "note"), "id=?",
                    arrayOf(id.toString()), null, null, null).use { c ->
                    if (c.moveToFirst()) {
                        val person = c.getString(0)
                        val reference = c.getString(1)
                        val note = c.getString(2)
                        val unresolvedMarkers = listOf(
                            "تاريخ الإشعار غير مكتمل",
                            "تاريخ الإشعار غير صالح",
                            "رقم المرجع غير موجود",
                            "رقم المرجع مكرر",
                            "فترة مقفلة"
                        )
                        reviewReady = person.isNotBlank() && person != "غير محدد" &&
                            reference.isNotBlank() && unresolvedMarkers.none { note.contains(it) }
                    }
                }
                if (!reviewReady) return false
            }
            val now = System.currentTimeMillis()
            val changed = db.update("operations", ContentValues().apply {
                put("status", status)
                if (status == "تم التسليم") put("delivered_at", now) else putNull("delivered_at")
            }, "id=? AND status=?", arrayOf(id.toString(), oldStatus))
            if (changed != 1) return false
            db.insertOrThrow("operation_audit", null, ContentValues().apply {
                put("operation_id", id); put("old_status", oldStatus)
                put("new_status", status); put("changed_at", now)
            })
            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
        }
    }


    fun listDailyClosures(): List<ClosureRecord> {
        val result = mutableListOf<ClosureRecord>()
        database.query("daily_closures", null, null, null, null, null, "date_key DESC").use { c ->
            while (c.moveToNext()) result += ClosureRecord(
                c.getString(c.getColumnIndexOrThrow("date_key")), "يومي",
                c.getDouble(c.getColumnIndexOrThrow("yer_in")), c.getDouble(c.getColumnIndexOrThrow("yer_out")),
                c.getDouble(c.getColumnIndexOrThrow("sar_in")), c.getDouble(c.getColumnIndexOrThrow("sar_out")),
                c.getDouble(c.getColumnIndexOrThrow("usd_in")), c.getDouble(c.getColumnIndexOrThrow("usd_out")),
                c.getInt(c.getColumnIndexOrThrow("operation_count")), c.getInt(c.getColumnIndexOrThrow("delivered_count")),
                c.getInt(c.getColumnIndexOrThrow("pending_count")), c.getInt(c.getColumnIndexOrThrow("review_count")),
                c.getInt(c.getColumnIndexOrThrow("duplicate_count")), c.getLong(c.getColumnIndexOrThrow("closed_at"))
            )
        }
        return result
    }

    fun listMonthlyClosures(): List<ClosureRecord> {
        val result = mutableListOf<ClosureRecord>()
        database.query("monthly_closures", null, null, null, null, null, "month_key DESC").use { c ->
            while (c.moveToNext()) result += ClosureRecord(
                c.getString(c.getColumnIndexOrThrow("month_key")), "شهري",
                c.getDouble(c.getColumnIndexOrThrow("yer_in")), c.getDouble(c.getColumnIndexOrThrow("yer_out")),
                c.getDouble(c.getColumnIndexOrThrow("sar_in")), c.getDouble(c.getColumnIndexOrThrow("sar_out")),
                c.getDouble(c.getColumnIndexOrThrow("usd_in")), c.getDouble(c.getColumnIndexOrThrow("usd_out")),
                c.getInt(c.getColumnIndexOrThrow("operation_count")), c.getInt(c.getColumnIndexOrThrow("delivered_count")),
                c.getInt(c.getColumnIndexOrThrow("pending_count")), 0,
                c.getInt(c.getColumnIndexOrThrow("duplicate_count")), c.getLong(c.getColumnIndexOrThrow("closed_at"))
            )
        }
        return result
    }

    fun auditFor(operationId: Long): List<AuditEntry> {
        val result = mutableListOf<AuditEntry>()
        database.query("operation_audit", null, "operation_id=?", arrayOf(operationId.toString()),
            null, null, "changed_at DESC").use { c ->
            while (c.moveToNext()) result += AuditEntry(
                c.getLong(c.getColumnIndexOrThrow("id")), c.getLong(c.getColumnIndexOrThrow("operation_id")),
                c.getString(c.getColumnIndexOrThrow("old_status")), c.getString(c.getColumnIndexOrThrow("new_status")),
                c.getLong(c.getColumnIndexOrThrow("changed_at"))
            )
        }
        return result
    }

    fun editAuditFor(operationId: Long): List<EditAuditEntry> {
        val result = mutableListOf<EditAuditEntry>()
        database.query("operation_edit_audit", null, "operation_id=?", arrayOf(operationId.toString()),
            null, null, "changed_at DESC, id DESC").use { c ->
            while (c.moveToNext()) result += EditAuditEntry(
                c.getLong(c.getColumnIndexOrThrow("id")), c.getLong(c.getColumnIndexOrThrow("operation_id")),
                c.getString(c.getColumnIndexOrThrow("field_name")), c.getString(c.getColumnIndexOrThrow("old_value")),
                c.getString(c.getColumnIndexOrThrow("new_value")), c.getLong(c.getColumnIndexOrThrow("changed_at"))
            )
        }
        return result
    }
}