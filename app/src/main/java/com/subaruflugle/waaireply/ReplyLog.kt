package com.subaruflugle.waaireply

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Every reply ever sent, one row each, in the order they happened. */
class ReplyLog(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "replies.db", null, 3) {

    data class Entry(
        val id: Long,
        val ts: Long,
        val chat: String,
        val sender: String,
        val incoming: String,
        val reply: String,
        val status: String,
        val detail: String
    )

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE replies (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "ts INTEGER NOT NULL," +
                "chat TEXT NOT NULL DEFAULT ''," +
                "sender TEXT NOT NULL," +
                "incoming TEXT NOT NULL," +
                "reply TEXT NOT NULL," +
                "status TEXT NOT NULL," +
                "detail TEXT NOT NULL DEFAULT '')"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE replies ADD COLUMN chat TEXT NOT NULL DEFAULT ''")
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE replies ADD COLUMN detail TEXT NOT NULL DEFAULT ''")
        }
    }

    fun add(chat: String, sender: String, incoming: String, reply: String, status: String, detail: String = "") {
        val values = ContentValues().apply {
            put("ts", System.currentTimeMillis())
            put("chat", chat)
            put("sender", sender)
            put("incoming", incoming)
            put("reply", reply)
            put("status", status)
            put("detail", detail)
        }
        writableDatabase.insert("replies", null, values)
    }

    /** Every stored reply, newest first. */
    fun all(): List<Entry> {
        val out = ArrayList<Entry>()
        readableDatabase.query("replies", null, null, null, null, null, "id DESC")
            .use { c ->
                while (c.moveToNext()) {
                    out.add(
                        Entry(
                            id = c.getLong(c.getColumnIndexOrThrow("id")),
                            ts = c.getLong(c.getColumnIndexOrThrow("ts")),
                            chat = c.getString(c.getColumnIndexOrThrow("chat")),
                            sender = c.getString(c.getColumnIndexOrThrow("sender")),
                            incoming = c.getString(c.getColumnIndexOrThrow("incoming")),
                            reply = c.getString(c.getColumnIndexOrThrow("reply")),
                            status = c.getString(c.getColumnIndexOrThrow("status")),
                            detail = c.getString(c.getColumnIndexOrThrow("detail"))
                        )
                    )
                }
            }
        return out
    }

    fun count(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM replies", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun clear() {
        writableDatabase.delete("replies", null, null)
    }
}
