package dev.notifsync.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dev.notifsync.proto.Msg
import dev.notifsync.proto.MsgType

data class Peer(val id: String, val name: String, val platform: String, val lastSeen: Long)

data class Pending(val msgId: String, val json: String)

/**
 * Bilinen eşler ve eş başına gönderilmeyi bekleyen mesajlar (outbox).
 * Sadece SyncEngine thread'inden çağrılır.
 */
class Store(context: Context) : SQLiteOpenHelper(context, "notifsync.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE peers (id TEXT PRIMARY KEY, name TEXT NOT NULL, platform TEXT NOT NULL, last_seen INTEGER NOT NULL)")
        db.execSQL(
            "CREATE TABLE outbox (row INTEGER PRIMARY KEY AUTOINCREMENT, peer TEXT NOT NULL, msg_id TEXT NOT NULL, " +
                "type TEXT NOT NULL, nkey TEXT, json TEXT NOT NULL, created INTEGER NOT NULL)"
        )
        db.execSQL("CREATE INDEX outbox_peer ON outbox(peer, row)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun upsertPeer(id: String, name: String, platform: String) {
        writableDatabase.insertWithOnConflict(
            "peers", null,
            ContentValues().apply {
                put("id", id); put("name", name); put("platform", platform)
                put("last_seen", System.currentTimeMillis())
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun peers(): List<Peer> = readableDatabase.rawQuery(
        "SELECT id, name, platform, last_seen FROM peers ORDER BY name", null
    ).use { c ->
        buildList { while (c.moveToNext()) add(Peer(c.getString(0), c.getString(1), c.getString(2), c.getLong(3))) }
    }

    fun forgetPeer(id: String) {
        writableDatabase.delete("peers", "id = ?", arrayOf(id))
        writableDatabase.delete("outbox", "peer = ?", arrayOf(id))
    }

    fun pendingCount(peer: String): Int = readableDatabase.rawQuery(
        "SELECT COUNT(*) FROM outbox WHERE peer = ?", arrayOf(peer)
    ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    /**
     * Mesajı eşin kuyruğuna ekler. Aynı bildirimin (key) kuyrukta bekleyen eski sürümü yenisiyle değiştirilir.
     * Hiç gönderilmemiş bir bildirimin `remove`'u gelirse ikisi birden düşer.
     * [inFlight]: bu eşe gönderilmiş ama ack'i gelmemiş mesaj id'leri.
     */
    fun enqueue(peer: String, msg: Msg, inFlight: Set<String> = emptySet()) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (msg.key != null && (msg.type == MsgType.NOTIF || msg.type == MsgType.REMOVE)) {
                val older = db.rawQuery(
                    "SELECT msg_id FROM outbox WHERE peer = ? AND nkey = ? AND type = ?",
                    arrayOf(peer, msg.key, MsgType.NOTIF),
                ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
                older.forEach { db.delete("outbox", "peer = ? AND msg_id = ?", arrayOf(peer, it)) }
                val anySent = older.any { it in inFlight }
                if (msg.type == MsgType.REMOVE && older.isNotEmpty() && !anySent) {
                    db.setTransactionSuccessful()
                    return
                }
            }
            db.insert("outbox", null, ContentValues().apply {
                put("peer", peer); put("msg_id", msg.id); put("type", msg.type)
                put("nkey", msg.key); put("json", msg.toJson())
                put("created", System.currentTimeMillis())
            })
            // Eş başına en fazla MAX_PER_PEER mesaj tut; taşanı en eskiden sil.
            db.execSQL(
                "DELETE FROM outbox WHERE peer = ? AND row NOT IN " +
                    "(SELECT row FROM outbox WHERE peer = ? ORDER BY row DESC LIMIT $MAX_PER_PEER)",
                arrayOf(peer, peer),
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun pending(peer: String): List<Pending> = readableDatabase.rawQuery(
        "SELECT msg_id, json FROM outbox WHERE peer = ? ORDER BY row", arrayOf(peer)
    ).use { c -> buildList { while (c.moveToNext()) add(Pending(c.getString(0), c.getString(1))) } }

    fun ack(peer: String, msgId: String) {
        writableDatabase.delete("outbox", "peer = ? AND msg_id = ?", arrayOf(peer, msgId))
    }

    fun prune() {
        val cutoff = System.currentTimeMillis() - TTL_MS
        writableDatabase.delete("outbox", "created < ?", arrayOf(cutoff.toString()))
    }

    companion object {
        const val TTL_MS = 24L * 60 * 60 * 1000
        const val MAX_PER_PEER = 500
    }
}
