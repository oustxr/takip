// SPDX-License-Identifier: AGPL-3.0-or-later
package takip.assistant

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.time.LocalDate
import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import org.json.JSONObject
import takip.assistant.VaultCrypto.aes
import takip.assistant.VaultCrypto.decode
import takip.assistant.VaultCrypto.derive
import takip.assistant.VaultCrypto.encode
import takip.assistant.VaultCrypto.randomBytes

internal class WrongPin : Exception()
internal class PinDelay(val seconds: Long) : Exception()

internal object DiaryVault {
    const val HEADER = "diary_vault_v2"
    const val DATA = "diary_data"
    const val OLD_KEY = "diary_pinhash"
    const val OLD_SALT = "diary_salt"
    private const val ALIAS = "takip.diary.device.v2"
    private const val FAILURES = "diary_failures"
    private const val RETRY = "diary_retry"
    private const val DEVICE = "takip:device:v2"
    private const val WRAP = "takip:diary-key:v2"

    private fun deviceKey(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        check(create && !store.containsAlias(ALIAS))
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return generator.generateKey()
    }

    fun configured(prefs: SharedPreferences) =
        prefs.contains(HEADER) || prefs.contains(OLD_KEY) || prefs.contains(OLD_SALT) || prefs.contains(DATA)

    // The portable header is still PIN-encrypted. Only expose it inside a password-encrypted backup.
    fun portable(header: String) = String(VaultCrypto.open(deviceKey(false), header, DEVICE), Charsets.UTF_8)

    fun protect(portable: String): String {
        val obj = JSONObject(portable)
        require(obj.getInt("rounds") in listOf(VaultCrypto.LEGACY_ROUNDS, VaultCrypto.ROUNDS))
        require(decode(obj.getString("salt")).size == 16)
        val parts = obj.getString("wrapped").split('.')
        require(parts.size == 2 && decode(parts[0]).size == 12 && decode(parts[1]).size == 48)
        return VaultCrypto.seal(deviceKey(true), portable.toByteArray(), DEVICE)
    }

    private fun header(key: SecretKeySpec, wrappingKey: SecretKeySpec, salt: ByteArray, rounds: Int): String {
        val bytes = key.encoded
        val wrapped = try { VaultCrypto.seal(wrappingKey, bytes, WRAP) } finally { bytes.fill(0) }
        return protect(JSONObject().put("salt", encode(salt)).put("rounds", rounds)
            .put("wrapped", wrapped).toString())
    }

    private fun newHeader(key: SecretKeySpec, pin: String): String {
        val salt = randomBytes(16)
        return header(key, derive(pin, salt), salt, VaultCrypto.ROUNDS)
    }

    private fun purpose(entry: DiaryEntry) = "takip:entry:v2:${entry.id}:${entry.date}"

    private fun encrypt(entry: DiaryEntry, text: ByteArray, key: SecretKeySpec): DiaryEntry {
        val value = VaultCrypto.seal(key, text, purpose(entry))
        return entry.copy(iv = value.substringBefore('.'), cipherText = value.substringAfter('.'))
    }

    fun createEntry(text: String, key: SecretKeySpec): DiaryEntry =
        encrypt(DiaryEntry(cipherText = "", iv = ""), text.toByteArray(), key)

    private fun read(entry: DiaryEntry, key: SecretKeySpec, legacy: Boolean = false) =
        VaultCrypto.open(key, entry.iv + "." + entry.cipherText, if (legacy) "" else purpose(entry))

    fun decrypt(entry: DiaryEntry, key: SecretKeySpec) = String(read(entry, key), Charsets.UTF_8)

    fun parse(raw: String): List<DiaryEntry> {
        val array = JSONArray(raw)
        val ids = mutableSetOf<String>()
        return List(array.length()) { i ->
            val obj = array.getJSONObject(i)
            val id = obj.getString("id")
            UUID.fromString(id)
            require(ids.add(id))
            val entry = DiaryEntry(id, LocalDate.parse(obj.getString("date")), obj.getString("cipherText"), obj.getString("iv"))
            require(decode(entry.iv).size == 12 && decode(entry.cipherText).size >= 16)
            entry
        }
    }

    fun serialize(entries: List<DiaryEntry>): String = JSONArray().apply {
        entries.forEach { e ->
            put(JSONObject().put("id", e.id).put("date", e.date.toString()).put("iv", e.iv).put("cipherText", e.cipherText))
        }
    }.toString()

    // v1 persisted the PIN-derived key itself. Authenticate every row before committing anything.
    // Use that key only as a temporary wrapping key, then upgrade it on the first successful login.
    fun migrateLegacy(rawKey: String, salt: String, rawData: String): Pair<String, String> {
        val bytes = decode(rawKey)
        val oldKey = try { aes(bytes) } finally { bytes.fill(0) }
        val key = aes(randomBytes(32))
        val entries = parse(rawData).map { row ->
            val text = read(row, oldKey, legacy = true)
            try { encrypt(row, text, key) } finally { text.fill(0) }
        }
        return header(key, oldKey, decode(salt), VaultCrypto.LEGACY_ROUNDS) to serialize(entries)
    }

    @Synchronized
    fun prepare(prefs: SharedPreferences): List<DiaryEntry> {
        val raw = prefs.getString(DATA, null) ?: "[]"
        if (!prefs.contains(OLD_KEY)) {
            check(!prefs.contains(OLD_SALT) && (!prefs.contains(DATA) || prefs.contains(HEADER)))
            return parse(raw)
        }
        check(!prefs.contains(HEADER))
        val (header, data) = migrateLegacy(requireNotNull(prefs.getString(OLD_KEY, null)),
            requireNotNull(prefs.getString(OLD_SALT, null)), raw)
        prefs.commitChecked(mapOf(HEADER to header, DATA to data, OLD_KEY to null, OLD_SALT to null))
        return parse(data)
    }

    @Synchronized
    fun authenticate(prefs: SharedPreferences, pin: String, setup: Boolean, newPin: String? = null): SecretKeySpec {
        require(pin.matches(Regex("[0-9]{4,12}")))
        if (newPin != null) require(newPin.matches(Regex("[0-9]{4,12}")))
        val remaining = prefs.getLong(RETRY, 0L) - System.currentTimeMillis()
        if (remaining > 0) throw PinDelay((remaining + 999) / 1000)
        if (setup) {
            check(!configured(prefs) && newPin == null)
            val key = aes(randomBytes(32))
            prefs.commitChecked(mapOf(HEADER to newHeader(key, pin), DATA to "[]"))
            return key
        }
        val obj = JSONObject(portable(requireNotNull(prefs.getString(HEADER, null))))
        val rounds = obj.getInt("rounds")
        val derived = derive(pin, decode(obj.getString("salt")), rounds)
        val bytes = try {
            VaultCrypto.open(derived, obj.getString("wrapped"), WRAP)
        } catch (_: AEADBadTagException) {
            val attempts = (prefs.getInt(FAILURES, 0) + 1).coerceAtMost(10)
            val seconds = if (attempts < 5) 0L else (30L shl (attempts - 5)).coerceAtMost(900L)
            prefs.commitChecked(mapOf(FAILURES to attempts, RETRY to System.currentTimeMillis() + seconds * 1000))
            if (seconds > 0) throw PinDelay(seconds)
            throw WrongPin()
        }
        val key = try { aes(bytes) } finally { bytes.fill(0) }
        val updates = mutableMapOf<String, Any?>(FAILURES to null, RETRY to null)
        if (newPin != null || rounds != VaultCrypto.ROUNDS) {
            parse(requireNotNull(prefs.getString(DATA, null))).forEach { read(it, key).fill(0) }
            updates[HEADER] = newHeader(key, newPin ?: pin)
        }
        prefs.commitChecked(updates)
        return key
    }
}

// SharedPreferences updates memory even on a failed disk commit. Restore only the touched keys.
internal fun SharedPreferences.commitChecked(changes: Map<String, Any?>) {
    val before = all
    fun write(values: Map<String, Any?>): Boolean {
        val editor = edit()
        values.forEach { (key, value) ->
            when (value) {
                null -> editor.remove(key)
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                else -> error("Unsupported preference")
            }
        }
        return editor.commit()
    }
    if (!write(changes)) {
        write(changes.keys.associateWith { before[it] })
        error("Preferences could not be saved")
    }
}
