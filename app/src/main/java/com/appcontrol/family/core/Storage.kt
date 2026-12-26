package com.appcontrol.family.core

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts small secrets with a key that never leaves this phone's keystore. */
object SecretBox {
    private const val ALIAS = "appcontrol"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }.generateKey()
    }

    @Synchronized fun seal(plain: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return SecureChannel.toBase64(cipher.iv + cipher.doFinal(plain))
    }

    @Synchronized fun open(sealed: String): ByteArray? = runCatching {
        val b = SecureChannel.fromBase64(sealed)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12))
        cipher.doFinal(b, 12, b.size - 12)
    }.getOrNull()
}

enum class Role { UNSET, PARENT, CHILD }

/** Settings that exist in both roles: which side this device is, and the PIN that guards the app. */
class AppPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("app", Context.MODE_PRIVATE)

    var role: Role
        get() = runCatching { Role.valueOf(prefs.getString("role", null) ?: "UNSET") }.getOrDefault(Role.UNSET)
        set(v) { prefs.edit().putString("role", v.name).apply() }

    val hasPin: Boolean get() = prefs.contains("pin")

    fun setPin(pin: String) {
        val salt = SecureChannel.randomHex(16)
        prefs.edit().putString("pinSalt", salt).putString("pin", hash(pin, salt)).remove("pinFails").apply()
    }

    /** Seconds to wait before another PIN may be tried. */
    fun pinWaitSeconds(now: Long = System.currentTimeMillis()): Int {
        val left = prefs.getLong("pinWaitUntil", 0) - now
        // A clock moved backwards must not lock the parent out for longer than the longest wait.
        return if (left in 1..MAX_WAIT_MS) (left / 1000 + 1).toInt() else 0
    }

    fun checkPin(pin: String): Boolean {
        if (pinWaitSeconds() > 0) return false
        val salt = prefs.getString("pinSalt", null) ?: return false
        val ok = MessageDigest.isEqual(hash(pin, salt).toByteArray(), prefs.getString("pin", "")!!.toByteArray())
        if (ok) {
            prefs.edit().remove("pinFails").remove("pinWaitUntil").apply()
        } else {
            val fails = prefs.getInt("pinFails", 0) + 1
            val edit = prefs.edit().putInt("pinFails", fails)
            if (fails >= 5) {
                val wait = (30_000L shl (fails - 5).coerceAtMost(5)).coerceAtMost(MAX_WAIT_MS)
                edit.putLong("pinWaitUntil", System.currentTimeMillis() + wait)
            }
            edit.apply()
        }
        return ok
    }

    private fun hash(pin: String, salt: String) = SecureChannel.toBase64(SecureChannel.deriveKey(pin, salt))

    private companion object { const val MAX_WAIT_MS = 15 * 60_000L }
}

/**
 * The activity log. A child device writes its own events (owner "") and the parent phone keeps a
 * copy per child, so history is readable while the child device is off.
 */
class ActivityLog private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "activity.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE events(owner TEXT NOT NULL, id INTEGER NOT NULL, rev INTEGER NOT NULL, first INTEGER NOT NULL, " +
                "last INTEGER NOT NULL, type TEXT NOT NULL, title TEXT NOT NULL, detail TEXT NOT NULL, " +
                "blocked INTEGER NOT NULL, count INTEGER NOT NULL, PRIMARY KEY(owner, id))",
        )
        db.execSQL("CREATE INDEX by_rev ON events(owner, rev)")
        db.execSQL("CREATE INDEX by_time ON events(owner, last)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    /** Adds an event, or extends the previous one if the same thing happened within [mergeMs]. */
    @Synchronized
    fun record(type: EventType, title: String, detail: String = "", blocked: Boolean = false, mergeMs: Long = 10 * 60_000L) {
        val db = writableDatabase
        val now = System.currentTimeMillis()
        val rev = latestRev("") + 1
        val existing = db.rawQuery(
            "SELECT id, count FROM events WHERE owner='' AND type=? AND title=? AND detail=? AND blocked=? AND last>? ORDER BY last DESC LIMIT 1",
            arrayOf(type.name, title, detail, if (blocked) "1" else "0", (now - mergeMs).toString()),
        ).use { if (it.moveToFirst()) it.getLong(0) to it.getInt(1) else null }
        if (existing != null) {
            db.execSQL(
                "UPDATE events SET rev=?, last=?, count=? WHERE owner='' AND id=?",
                arrayOf<Any>(rev, now, existing.second + 1, existing.first),
            )
        } else {
            // Revisions only ever grow, so the current one doubles as a unique id.
            insert(db, "", ActivityEvent(rev, rev, now, now, type, title.take(300), detail.take(300), blocked, 1))
            if (rev % 200 == 0L) prune(db, now)
        }
    }

    @Synchronized
    fun store(owner: String, events: List<ActivityEvent>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            events.forEach { insert(db, owner, it) }
            prune(db, System.currentTimeMillis())
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun since(owner: String, rev: Long, limit: Int): List<ActivityEvent> = read(
        "SELECT id,rev,first,last,type,title,detail,blocked,count FROM events WHERE owner=? AND rev>? ORDER BY rev LIMIT $limit",
        arrayOf(owner, rev.toString()),
    )

    fun recent(owner: String, limit: Int): List<ActivityEvent> = read(
        "SELECT id,rev,first,last,type,title,detail,blocked,count FROM events WHERE owner=? ORDER BY last DESC LIMIT $limit",
        arrayOf(owner),
    )

    fun latestRev(owner: String): Long = readableDatabase
        .rawQuery("SELECT IFNULL(MAX(rev),0) FROM events WHERE owner=?", arrayOf(owner))
        .use { it.moveToFirst(); it.getLong(0) }

    fun clear(owner: String) { writableDatabase.delete("events", "owner=?", arrayOf(owner)) }

    private fun insert(db: SQLiteDatabase, owner: String, e: ActivityEvent) {
        db.insertWithOnConflict("events", null, ContentValues().apply {
            put("owner", owner); put("id", e.id); put("rev", e.rev); put("first", e.firstTime); put("last", e.lastTime)
            put("type", e.type.name); put("title", e.title); put("detail", e.detail)
            put("blocked", if (e.blocked) 1 else 0); put("count", e.count)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Keeps two weeks, but never the newest row, because revisions continue from it. */
    private fun prune(db: SQLiteDatabase, now: Long) {
        db.execSQL(
            "DELETE FROM events WHERE last < ? AND rev < (SELECT MAX(rev) FROM events e WHERE e.owner = events.owner)",
            arrayOf<Any>(now - 14 * 86_400_000L),
        )
    }

    private fun read(sql: String, args: Array<String>): List<ActivityEvent> =
        readableDatabase.rawQuery(sql, args).use { c -> buildList { while (c.moveToNext()) add(c.toEvent()) } }

    private fun Cursor.toEvent() = ActivityEvent(
        getLong(0), getLong(1), getLong(2), getLong(3), EventType.valueOf(getString(4)),
        getString(5), getString(6), getInt(7) == 1, getInt(8),
    )

    companion object {
        @Volatile private var instance: ActivityLog? = null
        fun get(context: Context): ActivityLog =
            instance ?: synchronized(this) { instance ?: ActivityLog(context).also { instance = it } }
    }
}
