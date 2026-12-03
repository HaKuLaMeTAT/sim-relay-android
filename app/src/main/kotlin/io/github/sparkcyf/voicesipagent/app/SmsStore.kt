package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class RelaySms(val id: String, val sender: String, val body: String, val received: Long,
    val subscription: Int, val attempts: Int, val submitted: Boolean, val result: Int)

/** Accessed on gateway-runtime only. Pending records survive process death and upgrades. */
class SmsStore(context: Context) : SQLiteOpenHelper(context, "sms-relay.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE messages (id TEXT PRIMARY KEY, sender TEXT NOT NULL, body TEXT NOT NULL, received INTEGER NOT NULL, subscription INTEGER NOT NULL, attempts INTEGER NOT NULL DEFAULT 0, submitted INTEGER NOT NULL DEFAULT 0, next INTEGER NOT NULL DEFAULT 0, result INTEGER NOT NULL DEFAULT 0)")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = Unit
    fun add(id: String, sender: String, body: String, received: Long, subscription: Int) {
        writableDatabase.insertWithOnConflict("messages", null, ContentValues().apply {
            put("id", id); put("sender", sender); put("body", body)
            put("received", received); put("subscription", subscription)
        }, SQLiteDatabase.CONFLICT_IGNORE)
    }
    fun list(where: String = "1", limit: Int = 20, ascending: Boolean = false): List<RelaySms> = readableDatabase.rawQuery(
        "SELECT id,sender,body,received,subscription,attempts,submitted,result FROM messages WHERE $where ORDER BY received ${if (ascending) "ASC" else "DESC"} LIMIT $limit", null
    ).use { c -> buildList { while(c.moveToNext()) add(RelaySms(c.getString(0),c.getString(1),c.getString(2),c.getLong(3),c.getInt(4),c.getInt(5),c.getInt(6)==1,c.getInt(7))) } }
    fun pendingCount(): Long = readableDatabase.rawQuery("SELECT count(*) FROM messages WHERE submitted=0",null).use { it.moveToFirst(); it.getLong(0) }
    fun next(now: Long): RelaySms? = list("submitted=0 AND next<=$now", 1, ascending = true).firstOrNull()
    fun attempted(sms: RelaySms, now: Long) {
        writableDatabase.execSQL("UPDATE messages SET attempts=attempts+1,next=? WHERE id=?", arrayOf<Any>(now+120000, sms.id))
    }
    fun finish(sms: RelaySms, code: Int, now: Long) {
        val accepted = code in 200..299
        val delay = SmsPolicy.retryDelay(sms.attempts)
        writableDatabase.execSQL("UPDATE messages SET submitted=?,result=?,next=? WHERE id=?", arrayOf<Any>(if(accepted) 1 else 0,code,now+delay,sms.id))
    }
    fun retry() { writableDatabase.execSQL("UPDATE messages SET next=0 WHERE submitted=0") }
    fun prune(now: Long) { writableDatabase.delete("messages", "submitted=1 AND received<?", arrayOf((now-7*86400000L).toString())) }
}
