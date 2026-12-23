package com.almalikexpress.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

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

class LocalDatabase(context: Context) : SQLiteOpenHelper(context, "almalik_express.db", null, 5) {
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

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createAuditTable(db)
        if (oldVersion < 3) createEditAuditTable(db)
        if (oldVersion < 4) db.execSQL("ALTER TABLE operations ADD COLUMN delivered_at INTEGER")
        if (oldVersion < 5) createDailyClosuresTable(db)
    }

    fun addOperation(
        direction: String, source: String, person: String, amount: Double,
        currency: String, reference: String, status: String, note: String
    ): Long {
        if (isTodayClosed()) throw IllegalStateException("اليوم مقفل ولا يمكن إضافة عمليات جديدة.")
        val values = ContentValues().apply {
            put("direction", direction); put("source", source); put("person", person)
            put("amount", amount); put("currency", currency); put("reference", reference)
            put("created_at", System.currentTimeMillis()); put("status", status); put("note", note)
        }
        return writableDatabase.insertOrThrow("operations", null, values)
    }

    fun listOperations(): List<MoneyOperation> {
        val result = mutableListOf<MoneyOperation>()
        readableDatabase.query("operations", null, null, null, null, null, "created_at DESC, id DESC").use { c ->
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

    fun updateOperation(id: Long, direction: String, source: String, person: String, amount: Double, currency: String, reference: String, note: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (isOperationDayClosed(db, id)) return
            val old = ContentValues()
            db.query("operations", arrayOf("direction", "source", "person", "amount", "currency", "reference", "note"),
                "id=?", arrayOf(id.toString()), null, null, null).use { c ->
                if (!c.moveToFirst()) return
                for (i in 0 until c.columnCount) old.put(c.getColumnName(i), c.getString(i))
            }
            val next = linkedMapOf(
                "direction" to direction, "source" to source, "person" to person,
                "amount" to amount.toString(), "currency" to currency,
                "reference" to reference, "note" to note
            )
            val labels = mapOf(
                "direction" to "نوع العملية", "source" to "المصدر", "person" to "الاسم",
                "amount" to "المبلغ", "currency" to "العملة", "reference" to "رقم الحوالة",
                "note" to "الملاحظات"
            )
            val now = System.currentTimeMillis()
            next.forEach { (field, value) ->
                val before = old.getAsString(field) ?: ""
                if (before != value) db.insertOrThrow("operation_edit_audit", null, ContentValues().apply {
                    put("operation_id", id); put("field_name", labels[field] ?: field)
                    put("old_value", before); put("new_value", value); put("changed_at", now)
                })
            }
            db.update("operations", ContentValues().apply {
                put("direction", direction); put("source", source); put("person", person)
                put("amount", amount); put("currency", currency); put("reference", reference); put("note", note)
            }, "id=?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun updateStatus(id: Long, status: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (isOperationDayClosed(db, id)) return
            var oldStatus: String? = null
            db.query("operations", arrayOf("status"), "id=?", arrayOf(id.toString()), null, null, null).use { c ->
                if (c.moveToFirst()) oldStatus = c.getString(0)
            }
            if (oldStatus != null && oldStatus != status) {
                db.update("operations", ContentValues().apply {
                    put("status", status)
                    if (status == "تم التسليم") put("delivered_at", System.currentTimeMillis()) else putNull("delivered_at")
                }, "id=?", arrayOf(id.toString()))
                db.insertOrThrow("operation_audit", null, ContentValues().apply {
                    put("operation_id", id); put("old_status", oldStatus)
                    put("new_status", status); put("changed_at", System.currentTimeMillis())
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun auditFor(operationId: Long): List<AuditEntry> {
        val result = mutableListOf<AuditEntry>()
        readableDatabase.query("operation_audit", null, "operation_id=?", arrayOf(operationId.toString()),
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
        readableDatabase.query("operation_edit_audit", null, "operation_id=?", arrayOf(operationId.toString()),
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