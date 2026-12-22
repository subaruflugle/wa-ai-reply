package com.subaruflugle.waaireply

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class ReplyLog(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "replies.db", null, 1) {

    data class Entry(
        val id: Long,
        val ts: Long,
        val sender: String,
        val incoming: String,
        val reply: String,
        val status: String
    )

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE replies (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "ts INTEGER NOT NULL," +
                "sender TEXT NOT NULL," +
                "incoming TEXT NOT NULL," +
                "reply TEXT NOT NULL," +
                "status TEXT NOT NULL)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS replies")
        onCreate(db)
    }

    fun add(sender: String, incoming: String, reply: String, status: String) {
        val values = ContentValues().apply {
            put("ts", System.currentTimeMillis())
            put("sender", sender)
            put("incoming", incoming)
            put("reply", reply)
            put("status", status)
        }
        writableDatabase.insert("replies", null, values)
    }

    fun recent(limit: Int): List<Entry> {
        val out = ArrayList<Entry>()
        readableDatabase.query("replies", null, null, null, null, null, "id DESC", limit.toString())
            .use { c ->
                while (c.moveToNext()) {
                    out.add(
                        Entry(
                            id = c.getLong(c.getColumnIndexOrThrow("id")),
                            ts = c.getLong(c.getColumnIndexOrThrow("ts")),
                            sender = c.getString(c.getColumnIndexOrThrow("sender")),
                            incoming = c.getString(c.getColumnIndexOrThrow("incoming")),
                            reply = c.getString(c.getColumnIndexOrThrow("reply")),
                            status = c.getString(c.getColumnIndexOrThrow("status"))
                        )
                    )
                }
            }
        return out
    }

    fun clear() {
        writableDatabase.delete("replies", null, null)
    }
}
