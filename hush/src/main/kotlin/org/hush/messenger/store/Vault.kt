package org.hush.messenger.store

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.hush.messenger.crypto.PinnedTls
import org.hush.messenger.model.Chat
import org.hush.messenger.model.Contact
import org.hush.messenger.model.Invitation
import org.hush.messenger.model.Message
import org.hush.messenger.model.MessageState
import org.hush.messenger.model.Retention
import org.hush.messenger.model.newId
import org.hush.messenger.protocol.AckStatus
import org.hush.messenger.protocol.Frame
import org.i2pandroid.core.Encoding
import org.i2pandroid.core.sam.Destination
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Calendar
import java.util.Date
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.KeyManager
import javax.net.ssl.X509KeyManager
import javax.security.auth.x500.X500Principal

/**
 * Encrypted local storage for identity, contacts, conversations and messages.
 *
 * A non-exportable AES-256 key in Android Keystore wraps a separate random key for
 * each conversation and one for contact metadata. Message bodies, names and the
 * private I2P destination are encrypted; deleting a conversation deletes its key,
 * so remnants left in storage can no longer be decrypted. SQLite secure delete is on.
 */
class Vault private constructor(context: Context) {
    private val app = context.applicationContext
    private val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    private val random = SecureRandom()
    private val db: SQLiteDatabase
    private val master: SecretKey
    private val metaKey: ByteArray
    private val chatKeys = HashMap<String, ByteArray>()
    private val _changes = MutableStateFlow(0L)

    /** Increments after every change, so screens can refresh. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    init {
        val file = File(app.noBackupFilesDir, DATABASE)
        val exists = file.exists()
        removeLegacyData()
        if (!keyStore.containsAlias(MASTER)) {
            if (exists) throw GeneralSecurityException("The storage key is unavailable. Hush cannot open existing data.")
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
                init(
                    KeyGenParameterSpec.Builder(MASTER, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setKeySize(256)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build(),
                )
            }.generateKey()
        }
        master = keyStore.getKey(MASTER, null) as SecretKey
        db = Helper(app, file).writableDatabase
        val stored = metaBlob("metaKey")
        metaKey = if (stored != null) unwrap(stored) else ByteArray(32).also {
            random.nextBytes(it)
            putMeta("metaKey", wrap(it))
        }
        ensureIdentity()
        purge()
    }

    /** Removes storage from releases before 1.0, whose protocol is no longer supported. */
    private fun removeLegacyData() {
        for (name in listOf("direct-v1.enc", "direct-v1.enc.bak", "direct-v1.enc.new")) File(app.noBackupFilesDir, name).delete()
        for (alias in listOf("hush.direct.v1.vault", "hush.direct.v1.identity")) {
            try {
                if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
            } catch (_: Exception) {
            }
        }
    }

    private class Helper(context: Context, file: File) : SQLiteOpenHelper(context, file.absolutePath, null, 1) {
        override fun onConfigure(db: SQLiteDatabase) {
            // PRAGMA statements that return a row must go through rawQuery on Android.
            db.rawQuery("PRAGMA secure_delete=ON", null).use { it.moveToFirst() }
            db.disableWriteAheadLogging()
            db.setForeignKeyConstraintsEnabled(true)
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE meta (k TEXT PRIMARY KEY, v BLOB NOT NULL)")
            db.execSQL("CREATE TABLE contacts (pin TEXT PRIMARY KEY, name BLOB NOT NULL, destination TEXT NOT NULL UNIQUE, verified INTEGER NOT NULL, created INTEGER NOT NULL)")
            db.execSQL(
                "CREATE TABLE chats (id TEXT PRIMARY KEY, pin TEXT NOT NULL REFERENCES contacts(pin) ON DELETE CASCADE, name BLOB NOT NULL, " +
                    "key BLOB NOT NULL, ttl INTEGER NOT NULL, on_read INTEGER NOT NULL, shared INTEGER NOT NULL, peer_kill INTEGER NOT NULL, " +
                    "created INTEGER NOT NULL, activity INTEGER NOT NULL)",
            )
            db.execSQL(
                "CREATE TABLE messages (chat TEXT NOT NULL REFERENCES chats(id) ON DELETE CASCADE, id TEXT NOT NULL, outgoing INTEGER NOT NULL, " +
                    "body BLOB NOT NULL, sent INTEGER NOT NULL, deadline INTEGER NOT NULL, read INTEGER NOT NULL, request_read INTEGER NOT NULL, " +
                    "state INTEGER NOT NULL, receipt INTEGER NOT NULL, PRIMARY KEY (chat, id, outgoing))",
            )
            db.execSQL("CREATE INDEX messages_deadline ON messages(deadline)")
            db.execSQL("CREATE TABLE seen (h TEXT PRIMARY KEY, expires INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE terminated (h TEXT PRIMARY KEY, at INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE kills (request TEXT PRIMARY KEY, pin TEXT NOT NULL, chat TEXT NOT NULL, created INTEGER NOT NULL)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    // region Crypto helpers

    private fun wrap(key: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, master)
        return cipher.iv + cipher.doFinal(key)
    }

    private fun unwrap(blob: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, master, GCMParameterSpec(128, blob, 0, 12))
        return cipher.doFinal(blob, 12, blob.size - 12)
    }

    private fun seal(key: ByteArray, plaintext: ByteArray, aad: String): ByteArray {
        val iv = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad.toByteArray(StandardCharsets.UTF_8))
        return iv + cipher.doFinal(plaintext)
    }

    private fun open(key: ByteArray, blob: ByteArray, aad: String): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, blob, 0, 12))
        cipher.updateAAD(aad.toByteArray(StandardCharsets.UTF_8))
        return cipher.doFinal(blob, 12, blob.size - 12)
    }

    private fun sealText(text: String, aad: String) = seal(metaKey, text.toByteArray(StandardCharsets.UTF_8), aad)
    private fun openText(blob: ByteArray, aad: String) = String(open(metaKey, blob, aad), StandardCharsets.UTF_8)

    private fun chatKey(id: String): ByteArray? = chatKeys[id] ?: db.query("chats", arrayOf("key"), "id=?", arrayOf(id), null, null, null).use { c ->
        if (c.moveToFirst()) unwrap(c.getBlob(0)).also { chatKeys[id] = it } else null
    }

    private fun hash(vararg parts: String) = Encoding.hex(Encoding.sha256(parts.joinToString("\u0000").toByteArray(StandardCharsets.UTF_8)))

    // endregion

    // region Meta and identity

    private fun metaBlob(key: String): ByteArray? = db.query("meta", arrayOf("v"), "k=?", arrayOf(key), null, null, null).use { c ->
        if (c.moveToFirst()) c.getBlob(0) else null
    }

    private fun putMeta(key: String, value: ByteArray) {
        db.insertWithOnConflict("meta", null, ContentValues().apply { put("k", key); put("v", value) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun ensureIdentity() {
        if (keyStore.containsAlias(IDENTITY)) {
            val stored = metaBlob("identityPin")?.let { String(it, StandardCharsets.US_ASCII) }
            if (stored != null && stored != pin) throw GeneralSecurityException("The identity key changed. Hush cannot continue safely.")
            if (stored == null) putMeta("identityPin", pin.toByteArray(StandardCharsets.US_ASCII))
            return
        }
        if (metaBlob("identityPin") != null) throw GeneralSecurityException("The identity key is unavailable.")
        val until = Calendar.getInstance().apply { add(Calendar.YEAR, 25) }
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE).apply {
            initialize(
                KeyGenParameterSpec.Builder(IDENTITY, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                    .setCertificateSubject(X500Principal("CN=Hush"))
                    .setCertificateSerialNumber(BigInteger(128, random).add(BigInteger.ONE))
                    .setCertificateNotBefore(Date(System.currentTimeMillis() - 86_400_000L))
                    .setCertificateNotAfter(until.time)
                    .build(),
            )
        }.generateKeyPair()
        putMeta("identityPin", pin.toByteArray(StandardCharsets.US_ASCII))
    }

    /** SHA-256 of this device's identity public key, as 64 hex characters. */
    val pin: String get() = PinnedTls.pin(keyStore.getCertificate(IDENTITY) as X509Certificate)

    fun keyManagers(): Array<KeyManager> {
        val key = keyStore.getKey(IDENTITY, null) as PrivateKey
        val cert = keyStore.getCertificate(IDENTITY) as X509Certificate
        return arrayOf(object : X509KeyManager {
            private fun ec(type: String?) = type != null && (type == "EC" || type.startsWith("EC_"))
            override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = if (ec(keyType)) arrayOf(IDENTITY) else null
            override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: java.net.Socket?) = if (keyType?.any(::ec) == true) IDENTITY else null
            override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?) = getClientAliases(keyType, issuers)
            override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: java.net.Socket?) = if (ec(keyType)) IDENTITY else null
            override fun getCertificateChain(alias: String?) = if (alias == IDENTITY) arrayOf(cert) else null
            override fun getPrivateKey(alias: String?) = if (alias == IDENTITY) key else null
        })
    }

    @Synchronized
    fun destination(): Destination? {
        val blob = metaBlob("destination") ?: return null
        val text = String(open(metaKey, blob, "destination"), StandardCharsets.US_ASCII)
        return Destination(text.substringBefore('\n'), text.substringAfter('\n'))
    }

    @Synchronized
    fun saveDestination(d: Destination) {
        if (metaBlob("destination") != null) throw IOException("An address already exists")
        putMeta("destination", seal(metaKey, (d.publicKey + "\n" + d.privateKey).toByteArray(StandardCharsets.US_ASCII), "destination"))
    }

    fun invitation(): Invitation? = destination()?.let { Invitation(pin, it.publicKey) }

    // endregion

    // region Contacts

    private fun contact(c: Cursor) = Contact(
        pin = c.getString(0),
        name = openText(c.getBlob(1), "contact:" + c.getString(0)),
        destination = c.getString(2),
        verified = c.getInt(3) == 1,
        created = c.getLong(4),
    )

    @Synchronized
    fun contacts(): List<Contact> = db.query("contacts", CONTACT_COLUMNS, null, null, null, null, "created").use { c ->
        generateSequence { if (c.moveToNext()) contact(c) else null }.toList().sortedBy { it.name.lowercase() }
    }

    @Synchronized
    fun contact(pin: String): Contact? = db.query("contacts", CONTACT_COLUMNS, "pin=?", arrayOf(pin), null, null, null).use { c ->
        if (c.moveToFirst()) contact(c) else null
    }

    @Synchronized
    fun contactByDestination(destination: String): Contact? =
        db.query("contacts", CONTACT_COLUMNS, "destination=?", arrayOf(destination), null, null, null).use { c ->
            if (c.moveToFirst()) contact(c) else null
        }

    @Synchronized
    fun addContact(invitation: Invitation, name: String, verified: Boolean): Contact {
        val clean = name.trim()
        require(clean.isNotEmpty() && clean.length <= 60) { "Enter a name up to 60 characters" }
        require(invitation.pin != pin && invitation.destination != destination()?.publicKey) { "This is your own invitation" }
        require(contact(invitation.pin) == null && contactByDestination(invitation.destination) == null) { "This contact is already saved" }
        require(count("contacts") < 256) { "Contact limit reached" }
        val now = System.currentTimeMillis()
        db.insertOrThrow("contacts", null, ContentValues().apply {
            put("pin", invitation.pin)
            put("name", sealText(clean, "contact:" + invitation.pin))
            put("destination", invitation.destination)
            put("verified", if (verified) 1 else 0)
            put("created", now)
        })
        changed()
        return Contact(invitation.pin, clean, invitation.destination, verified, now)
    }

    @Synchronized
    fun renameContact(pin: String, name: String) {
        val clean = name.trim()
        require(clean.isNotEmpty() && clean.length <= 60) { "Enter a name up to 60 characters" }
        db.update("contacts", ContentValues().apply { put("name", sealText(clean, "contact:$pin")) }, "pin=?", arrayOf(pin))
        changed()
    }

    @Synchronized
    fun setVerified(pin: String, verified: Boolean) {
        db.update("contacts", ContentValues().apply { put("verified", if (verified) 1 else 0) }, "pin=?", arrayOf(pin))
        changed()
    }

    /** Removes a contact and all of its conversations. */
    @Synchronized
    fun deleteContact(pin: String) {
        db.beginTransaction()
        try {
            for (chat in chatIds(pin)) terminate(pin, chat)
            db.delete("kills", "pin=?", arrayOf(pin))
            db.delete("contacts", "pin=?", arrayOf(pin))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        chatKeys.clear()
        changed()
    }

    // endregion

    // region Chats

    private fun chat(c: Cursor) = Chat(
        id = c.getString(0),
        pin = c.getString(1),
        name = openText(c.getBlob(2), "chat:" + c.getString(0)),
        retention = Retention(c.getLong(3), c.getInt(4) == 1, c.getInt(5) == 1),
        allowPeerKill = c.getInt(6) == 1,
        created = c.getLong(7),
        lastActivity = c.getLong(8),
        unread = c.getInt(9),
    )

    private val chatQuery =
        "SELECT id, pin, name, ttl, on_read, shared, peer_kill, created, activity, " +
            "(SELECT COUNT(*) FROM messages m WHERE m.chat = chats.id AND m.outgoing = 0 AND m.read = 0) FROM chats"

    @Synchronized
    fun chats(): List<Chat> {
        purge()
        return db.rawQuery("$chatQuery ORDER BY activity DESC", null).use { c -> generateSequence { if (c.moveToNext()) chat(c) else null }.toList() }
    }

    @Synchronized
    fun chat(id: String): Chat? = db.rawQuery("$chatQuery WHERE id=?", arrayOf(id)).use { c -> if (c.moveToFirst()) chat(c) else null }

    private fun chatIds(pin: String): List<String> = db.query("chats", arrayOf("id"), "pin=?", arrayOf(pin), null, null, null).use { c ->
        generateSequence { if (c.moveToNext()) c.getString(0) else null }.toList()
    }

    @Synchronized
    fun createChat(pin: String, name: String, retention: Retention, id: String = newId()): Chat {
        val clean = name.trim()
        require(contact(pin) != null) { "Unknown contact" }
        require(clean.isNotEmpty() && clean.length <= 60) { "Enter a name up to 60 characters" }
        require(!terminated(pin, id)) { "This conversation was deleted" }
        require(count("chats") < 1024) { "Conversation limit reached" }
        val key = ByteArray(32).also(random::nextBytes)
        val now = System.currentTimeMillis()
        db.insertOrThrow("chats", null, ContentValues().apply {
            put("id", id)
            put("pin", pin)
            put("name", sealText(clean, "chat:$id"))
            put("key", wrap(key))
            put("ttl", retention.seconds)
            put("on_read", if (retention.onRead) 1 else 0)
            put("shared", if (retention.shared) 1 else 0)
            put("peer_kill", 0)
            put("created", now)
            put("activity", now)
        })
        chatKeys[id] = key
        changed()
        return chat(id)!!
    }

    @Synchronized
    fun renameChat(id: String, name: String) {
        val clean = name.trim()
        require(clean.isNotEmpty() && clean.length <= 60) { "Enter a name up to 60 characters" }
        db.update("chats", ContentValues().apply { put("name", sealText(clean, "chat:$id")) }, "id=?", arrayOf(id))
        changed()
    }

    @Synchronized
    fun setAllowPeerKill(id: String, allow: Boolean) {
        val chat = chat(id) ?: return
        require(chat.retention.shared) { "Only shared-retention conversations can be deleted by the contact" }
        db.update("chats", ContentValues().apply { put("peer_kill", if (allow) 1 else 0) }, "id=?", arrayOf(id))
        changed()
    }

    private fun touch(id: String, at: Long) {
        db.execSQL("UPDATE chats SET activity = MAX(activity, ?) WHERE id = ?", arrayOf<Any>(at, id))
    }

    @Synchronized
    fun terminated(pin: String, chat: String): Boolean =
        db.query("terminated", arrayOf("h"), "h=?", arrayOf(hash("t", pin, chat)), null, null, null).use { it.moveToFirst() }

    /** Deletes a conversation and its key, and blocks its ID from being recreated by replays. */
    private fun terminate(pin: String, id: String) {
        db.insertWithOnConflict("terminated", null, ContentValues().apply { put("h", hash("t", pin, id)); put("at", System.currentTimeMillis()) }, SQLiteDatabase.CONFLICT_IGNORE)
        db.delete("messages", "chat=?", arrayOf(id))
        db.delete("chats", "id=?", arrayOf(id))
        chatKeys.remove(id)?.fill(0)
    }

    @Synchronized
    fun killChat(id: String) {
        val chat = chat(id) ?: return
        db.beginTransaction()
        try {
            terminate(chat.pin, id)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        changed()
    }

    @Synchronized
    fun killAll() {
        db.beginTransaction()
        try {
            db.rawQuery("SELECT pin, id FROM chats", null).use { c -> generateSequence { if (c.moveToNext()) c.getString(0) to c.getString(1) else null }.toList() }
                .forEach { (pin, id) -> terminate(pin, id) }
            db.delete("kills", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        changed()
    }

    @Synchronized
    fun clearChat(id: String) {
        val chat = chat(id) ?: return
        db.query("messages", arrayOf("id", "outgoing"), "chat=?", arrayOf(id), null, null, null).use { c ->
            while (c.moveToNext()) remember(chat.pin, id, c.getString(0), c.getInt(1) == 1)
        }
        db.delete("messages", "chat=?", arrayOf(id))
        changed()
    }

    // endregion

    // region Messages

    private fun message(c: Cursor, pin: String, key: ByteArray): Message? {
        val chat = c.getString(0)
        val id = c.getString(1)
        val outgoing = c.getInt(2) == 1
        val text = try {
            String(open(key, c.getBlob(3), "$chat:$id:$outgoing"), StandardCharsets.UTF_8)
        } catch (e: GeneralSecurityException) {
            return null
        }
        return Message(id, chat, pin, outgoing, text, c.getLong(4), c.getLong(5), c.getLong(6), c.getInt(7) == 1, MessageState.entries[c.getInt(8)])
    }

    @Synchronized
    fun messages(chatId: String): List<Message> {
        purge()
        val chat = chat(chatId) ?: return emptyList()
        val key = chatKey(chatId) ?: return emptyList()
        return db.query("messages", MESSAGE_COLUMNS, "chat=?", arrayOf(chatId), null, null, "sent, rowid").use { c ->
            generateSequence { if (c.moveToNext()) c else null }.mapNotNull { message(it, chat.pin, key) }.toList()
        }
    }

    @Synchronized
    fun queueOutgoing(chatId: String, text: String): Message {
        val clean = text.trim()
        require(clean.isNotEmpty()) { "Message is empty" }
        require(clean.toByteArray(StandardCharsets.UTF_8).size <= org.hush.messenger.protocol.Frames.MAX_TEXT_BYTES) { "Message is too long" }
        val chat = chat(chatId) ?: throw IOException("Conversation not found")
        val key = chatKey(chatId) ?: throw IOException("Conversation not found")
        require(count("messages") < 20_000) { "Storage limit reached. Clear old conversations." }
        val id = newId()
        val now = System.currentTimeMillis()
        val deadline = chat.retention.deadline(now, 0)
        db.insertOrThrow("messages", null, ContentValues().apply {
            put("chat", chatId)
            put("id", id)
            put("outgoing", 1)
            put("body", seal(key, clean.toByteArray(StandardCharsets.UTF_8), "$chatId:$id:true"))
            put("sent", now)
            put("deadline", deadline)
            put("read", 0)
            put("request_read", if (chat.retention.shared && chat.retention.onRead) 1 else 0)
            put("state", MessageState.QUEUED.ordinal)
            put("receipt", 0)
        })
        touch(chatId, now)
        changed()
        return Message(id, chatId, chat.pin, true, clean, now, deadline, 0, chat.retention.shared && chat.retention.onRead, MessageState.QUEUED)
    }

    /** Outgoing messages that still need delivery to [pin], oldest first, as wire frames. */
    @Synchronized
    fun outbox(pin: String): List<Frame.Text> {
        purge()
        val out = ArrayList<Frame.Text>()
        db.rawQuery(
            "SELECT m.chat, m.id, m.outgoing, m.body, m.sent, m.deadline, m.read, m.request_read, m.state FROM messages m " +
                "JOIN chats c ON c.id = m.chat WHERE c.pin = ? AND m.outgoing = 1 AND m.state IN (?, ?) ORDER BY m.sent LIMIT 50",
            arrayOf(pin, MessageState.QUEUED.ordinal.toString(), MessageState.SENT.ordinal.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val chat = chat(c.getString(0)) ?: continue
                val key = chatKey(chat.id) ?: continue
                val m = message(c, pin, key) ?: continue
                out += Frame.Text(UUID.fromString(m.id), UUID.fromString(m.chat), m.sentAt, chat.retention.wire(), m.requestRead, m.text)
            }
        }
        return out
    }

    @Synchronized
    fun pins(): List<String> = db.query("contacts", arrayOf("pin"), null, null, null, null, null).use { c ->
        generateSequence { if (c.moveToNext()) c.getString(0) else null }.toList()
    }

    /** Contacts with anything waiting to be sent. */
    @Synchronized
    fun pendingPins(): Set<String> {
        val pins = HashSet<String>()
        db.rawQuery(
            "SELECT DISTINCT c.pin FROM messages m JOIN chats c ON c.id = m.chat WHERE (m.outgoing = 1 AND m.state IN (?, ?)) OR m.receipt = 1",
            arrayOf(MessageState.QUEUED.ordinal.toString(), MessageState.SENT.ordinal.toString()),
        ).use { c -> while (c.moveToNext()) pins += c.getString(0) }
        db.query("kills", arrayOf("pin"), null, null, null, null, null).use { c -> while (c.moveToNext()) pins += c.getString(0) }
        return pins
    }

    private fun setState(chat: String, id: String, outgoing: Boolean, state: MessageState) {
        db.update("messages", ContentValues().apply { put("state", state.ordinal) }, "chat=? AND id=? AND outgoing=?", arrayOf(chat, id, if (outgoing) "1" else "0"))
    }

    @Synchronized
    fun markSent(chat: String, id: String) {
        db.update(
            "messages", ContentValues().apply { put("state", MessageState.SENT.ordinal) },
            "chat=? AND id=? AND outgoing=1 AND state=?", arrayOf(chat, id, MessageState.QUEUED.ordinal.toString()),
        )
        changed()
    }

    /** Returns sent-but-unacknowledged messages to the queue after a connection drops. */
    @Synchronized
    fun requeue(pin: String) {
        db.execSQL(
            "UPDATE messages SET state = ? WHERE outgoing = 1 AND state = ? AND chat IN (SELECT id FROM chats WHERE pin = ?)",
            arrayOf<Any>(MessageState.QUEUED.ordinal, MessageState.SENT.ordinal, pin),
        )
    }

    @Synchronized
    fun acknowledge(pin: String, ack: Frame.Ack) {
        val chat = chat(ack.chat.toString()) ?: return
        if (chat.pin != pin) return
        val state = when (ack.status) {
            AckStatus.STORED -> MessageState.DELIVERED
            AckStatus.EXPIRED -> MessageState.EXPIRED_UNDELIVERED
            AckStatus.REJECTED -> MessageState.REJECTED
        }
        db.update(
            "messages", ContentValues().apply { put("state", state.ordinal) },
            "chat=? AND id=? AND outgoing=1 AND state IN (?, ?)",
            arrayOf(chat.id, ack.id.toString(), MessageState.QUEUED.ordinal.toString(), MessageState.SENT.ordinal.toString()),
        )
        changed()
    }

    private fun remember(pin: String, chat: String, id: String, outgoing: Boolean) {
        db.insertWithOnConflict(
            "seen", null,
            ContentValues().apply { put("h", hash("m", pin, chat, id, outgoing.toString())); put("expires", System.currentTimeMillis() + SEEN_RETENTION) },
            SQLiteDatabase.CONFLICT_IGNORE,
        )
    }

    private fun seen(pin: String, chat: String, id: String, outgoing: Boolean) =
        db.query("seen", arrayOf("h"), "h=?", arrayOf(hash("m", pin, chat, id, outgoing.toString())), null, null, null).use { it.moveToFirst() }

    /** Stores an incoming message and returns the acknowledgement to send. */
    @Synchronized
    fun receive(pin: String, frame: Frame.Text, defaultRetention: Retention): AckStatus {
        purge()
        val chatId = frame.chat.toString()
        val id = frame.id.toString()
        if (terminated(pin, chatId)) return AckStatus.REJECTED
        var chat = chat(chatId)
        if (chat != null && chat.pin != pin) return AckStatus.REJECTED
        if (chat == null) {
            if (count("chats") >= 1024) return AckStatus.REJECTED
            chat = createChat(pin, "Conversation " + chatId.take(4).uppercase(), if (frame.policy.shared) frame.policy else defaultRetention, chatId)
        }
        if (chat.retention.wire() != frame.policy) return AckStatus.REJECTED
        val existing = db.query("messages", arrayOf("id"), "chat=? AND id=? AND outgoing=0", arrayOf(chatId, id), null, null, null).use { it.moveToFirst() }
        if (existing) return AckStatus.STORED
        if (seen(pin, chatId, id, false)) return AckStatus.STORED
        val now = System.currentTimeMillis()
        val sent = minOf(frame.sentAt, now)
        val deadline = chat.retention.deadline(sent, 0)
        if (Retention.expired(deadline, now)) {
            remember(pin, chatId, id, false)
            return AckStatus.EXPIRED
        }
        if (count("messages") >= 20_000) return AckStatus.REJECTED
        val key = chatKey(chatId) ?: return AckStatus.REJECTED
        db.insertOrThrow("messages", null, ContentValues().apply {
            put("chat", chatId)
            put("id", id)
            put("outgoing", 0)
            put("body", seal(key, frame.text.toByteArray(StandardCharsets.UTF_8), "$chatId:$id:false"))
            put("sent", sent)
            put("deadline", deadline)
            put("read", 0)
            put("request_read", if (frame.requestRead) 1 else 0)
            put("state", MessageState.RECEIVED.ordinal)
            put("receipt", 0)
        })
        touch(chatId, now)
        changed()
        return AckStatus.STORED
    }

    /** Marks incoming messages of a conversation as read and queues requested read receipts. */
    @Synchronized
    fun markRead(chatId: String) {
        val chat = chat(chatId) ?: return
        val now = System.currentTimeMillis()
        val ids = db.query("messages", arrayOf("id", "sent", "request_read"), "chat=? AND outgoing=0 AND read=0", arrayOf(chatId), null, null, null).use { c ->
            generateSequence { if (c.moveToNext()) Triple(c.getString(0), c.getLong(1), c.getInt(2) == 1) else null }.toList()
        }
        if (ids.isEmpty()) return
        for ((id, sent, request) in ids) {
            db.update("messages", ContentValues().apply {
                put("read", now)
                if (chat.retention.onRead) put("deadline", chat.retention.deadline(sent, now))
                if (request) put("receipt", 1)
            }, "chat=? AND id=? AND outgoing=0", arrayOf(chatId, id))
        }
        changed()
    }

    @Synchronized
    fun pendingReceipts(pin: String): List<Frame.Read> = db.rawQuery(
        "SELECT m.id, m.chat, m.read FROM messages m JOIN chats c ON c.id = m.chat WHERE c.pin = ? AND m.receipt = 1 LIMIT 50",
        arrayOf(pin),
    ).use { c -> generateSequence { if (c.moveToNext()) Frame.Read(UUID.fromString(c.getString(0)), UUID.fromString(c.getString(1)), c.getLong(2)) else null }.toList() }

    @Synchronized
    fun receiptDelivered(pin: String, ack: Frame.ReadAck) {
        val chat = chat(ack.chat.toString()) ?: return
        if (chat.pin != pin) return
        db.update("messages", ContentValues().apply { put("receipt", 0) }, "chat=? AND id=? AND outgoing=0", arrayOf(chat.id, ack.id.toString()))
    }

    /** Applies an authenticated read receipt; returns true when the receipt refers to a known message. */
    @Synchronized
    fun receiveRead(pin: String, frame: Frame.Read): Boolean {
        val chat = chat(frame.chat.toString()) ?: return false
        if (chat.pin != pin) return false
        val now = System.currentTimeMillis()
        val row = db.query("messages", arrayOf("sent", "read", "request_read"), "chat=? AND id=? AND outgoing=1", arrayOf(chat.id, frame.id.toString()), null, null, null).use { c ->
            if (c.moveToFirst()) Triple(c.getLong(0), c.getLong(1), c.getInt(2) == 1) else null
        } ?: return seen(pin, chat.id, frame.id.toString(), true)
        if (!row.third) return true
        if (row.second == 0L) {
            val readAt = maxOf(row.first, minOf(frame.readAt, now))
            db.update("messages", ContentValues().apply {
                put("read", readAt)
                put("state", MessageState.READ.ordinal)
                if (chat.retention.onRead) put("deadline", chat.retention.deadline(row.first, readAt))
            }, "chat=? AND id=? AND outgoing=1", arrayOf(chat.id, frame.id.toString()))
            changed()
        }
        return true
    }

    // endregion

    // region Conversation termination

    /** Deletes a conversation locally and, when [remote], queues a request for the contact to delete it too. */
    @Synchronized
    fun kill(chatId: String, remote: Boolean): Boolean {
        val chat = chat(chatId) ?: return false
        val queue = remote && chat.retention.shared
        db.beginTransaction()
        try {
            terminate(chat.pin, chatId)
            if (queue) {
                db.insertOrThrow("kills", null, ContentValues().apply {
                    put("request", newId())
                    put("pin", chat.pin)
                    put("chat", chatId)
                    put("created", System.currentTimeMillis())
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        changed()
        return queue
    }

    @Synchronized
    fun pendingKills(pin: String): List<Frame.Kill> = db.query("kills", arrayOf("request", "chat"), "pin=?", arrayOf(pin), null, null, "created").use { c ->
        generateSequence { if (c.moveToNext()) Frame.Kill(UUID.fromString(c.getString(0)), UUID.fromString(c.getString(1))) else null }.toList()
    }

    @Synchronized
    fun killDelivered(pin: String, ack: Frame.KillAck) {
        db.delete("kills", "request=? AND pin=?", arrayOf(ack.request.toString(), pin))
        changed()
    }

    /** Handles a peer's deletion request. Accepted only for shared conversations whose owner allowed it. */
    @Synchronized
    fun receiveKill(pin: String, frame: Frame.Kill): Boolean {
        val id = frame.chat.toString()
        if (terminated(pin, id)) return true
        val chat = chat(id) ?: return false
        if (chat.pin != pin || !chat.retention.shared || !chat.allowPeerKill) return false
        db.beginTransaction()
        try {
            terminate(pin, id)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        changed()
        return true
    }

    // endregion

    // region Expiry

    /** Deletes expired messages. Returns true when anything was removed. */
    @Synchronized
    fun purge(): Boolean {
        val now = System.currentTimeMillis()
        val expired = db.rawQuery(
            "SELECT c.pin, m.chat, m.id, m.outgoing FROM messages m JOIN chats c ON c.id = m.chat WHERE m.deadline > 0 AND m.deadline <= ?",
            arrayOf(now.toString()),
        ).use { c -> generateSequence { if (c.moveToNext()) arrayOf(c.getString(0), c.getString(1), c.getString(2), c.getString(3)) else null }.toList() }
        db.delete("seen", "expires <= ?", arrayOf(now.toString()))
        if (expired.isEmpty()) {
            schedule()
            return false
        }
        db.beginTransaction()
        try {
            for (row in expired) {
                remember(row[0], row[1], row[2], row[3] == "1")
                db.delete("messages", "chat=? AND id=? AND outgoing=?", arrayOf(row[1], row[2], row[3]))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        schedule()
        changed()
        return true
    }

    private var scheduled = -1L

    private fun schedule() {
        val next = db.rawQuery("SELECT MIN(deadline) FROM messages WHERE deadline > 0", null).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L
        }
        if (next == scheduled) return
        scheduled = next
        val alarm = app.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(app, 1, Intent(app, ExpiryReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (next == 0L) alarm.cancel(intent) else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, maxOf(next, System.currentTimeMillis() + 1000), intent)
    }

    // endregion

    private fun count(table: String): Int = db.rawQuery("SELECT COUNT(*) FROM $table", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    private fun changed() {
        _changes.value = _changes.value + 1
    }

    companion object {
        private const val KEYSTORE = "AndroidKeyStore"
        private const val MASTER = "hush.vault.v2"
        private const val IDENTITY = "hush.identity.v2"
        private const val DATABASE = "hush-v2.db"
        private const val SEEN_RETENTION = 45L * 86_400_000L
        private val CONTACT_COLUMNS = arrayOf("pin", "name", "destination", "verified", "created")
        private val MESSAGE_COLUMNS = arrayOf("chat", "id", "outgoing", "body", "sent", "deadline", "read", "request_read", "state")

        @Volatile private var instance: Vault? = null

        fun open(context: Context): Vault = instance ?: synchronized(this) { instance ?: Vault(context).also { instance = it } }
    }
}
