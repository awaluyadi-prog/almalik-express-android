package com.almalikexpress.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class MoneyOperation(
    val id: Long,
    val direction: String,
    val source: String,
    val person: String,
    val amount: Double,
    val currency: String,
    val reference: String,
    val createdAt: Long,
    val status: String,
    val note: String
)

class LocalDatabase(context: Context) : SQLiteOpenHelper(context, "almalik_express.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE operations (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                direction TEXT NOT NULL,
                source TEXT NOT NULL,
                person TEXT NOT NULL,
                amount REAL NOT NULL,
                currency TEXT NOT NULL,
                reference TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL,
                status TEXT NOT NULL,
                note TEXT NOT NULL DEFAULT ''
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX operations_reference_idx ON operations(source, reference)")
        db.execSQL("CREATE INDEX operations_created_idx ON operations(created_at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Versioned migrations will be added without deleting existing records.
    }

    fun addOperation(
        direction: String, source: String, person: String, amount: Double,
        currency: String, reference: String, status: String, note: String
    ): Long {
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
                id = c.getLong(c.getColumnIndexOrThrow("id")),
                direction = c.getString(c.getColumnIndexOrThrow("direction")),
                source = c.getString(c.getColumnIndexOrThrow("source")),
                person = c.getString(c.getColumnIndexOrThrow("person")),
                amount = c.getDouble(c.getColumnIndexOrThrow("amount")),
                currency = c.getString(c.getColumnIndexOrThrow("currency")),
                reference = c.getString(c.getColumnIndexOrThrow("reference")),
                createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
                status = c.getString(c.getColumnIndexOrThrow("status")),
                note = c.getString(c.getColumnIndexOrThrow("note"))
            )
        }
        return result
    }

    fun updateStatus(id: Long, status: String) {
        writableDatabase.update("operations", ContentValues().apply { put("status", status) }, "id=?", arrayOf(id.toString()))
    }
}
