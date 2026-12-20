// SPDX-License-Identifier: AGPL-3.0-or-later
package takip.assistant

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import javax.crypto.Cipher
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class DiaryVaultTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = "vault-test-" + UUID.randomUUID()
    private val prefs = context.getSharedPreferences(file, Context.MODE_PRIVATE)
    private val password = "test-only-backup-passphrase"

    @After fun clean() { context.deleteSharedPreferences(file) }

    private fun seedV1(): DiaryEntry {
        val salt = VaultCrypto.randomBytes(16)
        val key = VaultCrypto.derive("1234", salt, 10_000)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val entry = DiaryEntry(
            cipherText = VaultCrypto.encode(cipher.doFinal("Günlük".toByteArray())),
            iv = VaultCrypto.encode(cipher.iv)
        )
        check(prefs.edit().putString("diary_pinhash", VaultCrypto.encode(key.encoded))
            .putString("diary_salt", VaultCrypto.encode(salt))
            .putString("diary_data", DiaryVault.serialize(listOf(entry))).commit())
        return entry
    }

    @Test fun migrationPinChangeAndBackupKeepOriginalEntry() {
        val old = seedV1()
        val row = DiaryVault.prepare(prefs).single()
        assertEquals(old.id, row.id)
        assertEquals(old.date, row.date)
        assertFalse(prefs.contains("diary_pinhash"))
        val key = DiaryVault.authenticate(prefs, "1234", false)
        assertEquals("Günlük", DiaryVault.decrypt(row, key))
        DiaryVault.authenticate(prefs, "1234", false, "987654")
        assertEquals(row, DiaryVault.prepare(prefs).single())
        assertTrue(runCatching { DiaryVault.authenticate(prefs, "1234", false) }.exceptionOrNull() is WrongPin)
        val backup = BackupManager.export(prefs, password)
        assertFalse(backup.contains("diary_data"))
        assertFalse(backup.contains("diary_pinhash"))
        val before = prefs.all
        assertTrue(runCatching { BackupManager.restore(prefs, JSONObject(backup), password + "!") }.isFailure)
        assertEquals(before, prefs.all)
        check(prefs.edit().clear().commit())
        BackupManager.restore(prefs, JSONObject(backup), password)
        val restored = DiaryVault.authenticate(prefs, "987654", false)
        assertEquals("Günlük", DiaryVault.decrypt(DiaryVault.prepare(prefs).single(), restored))
    }

    @Test fun invalidLegacyEntryCannotPartiallyReplaceData() {
        val row = seedV1()
        val broken = row.copy(id = UUID.randomUUID().toString(), cipherText = VaultCrypto.encode(ByteArray(24)))
        check(prefs.edit().putString("diary_data", DiaryVault.serialize(listOf(row, broken))).commit())
        val before = prefs.all
        assertTrue(runCatching { DiaryVault.prepare(prefs) }.isFailure)
        assertEquals(before, prefs.all)
    }

    @Test fun changingPinAbortsIfAnEntryIsUnreadable() {
        seedV1()
        val row = DiaryVault.prepare(prefs).single()
        DiaryVault.authenticate(prefs, "1234", false)
        val altered = row.copy(date = row.date.plusDays(1))
        check(prefs.edit().putString("diary_data", DiaryVault.serialize(listOf(altered))).commit())
        val before = prefs.all
        assertTrue(runCatching { DiaryVault.authenticate(prefs, "1234", false, "123456") }.isFailure)
        assertEquals(before, prefs.all)
    }

    @Test fun legacyBackupAndIntegerCountersCanBeImported() {
        val row = seedV1()
        val values = JSONObject()
        prefs.all.forEach { (name, value) -> values.put(name, JSONObject().put("type", "string").put("value", value)) }
        val counters = """[{"id":"g","title":"G","items":[{"id":"i","title":"I","entries":[
            {"id":"a","date":"2026-01-01","time":"12:00","amount":12}]}]}]"""
        values.put("counter_groups_data", JSONObject().put("type", "string").put("value", counters))
        val root = JSONObject().put("format", "takip_assistant_backup").put("version", 1).put("preferences", values)
        check(prefs.edit().clear().commit())
        BackupManager.restore(prefs, root, "")
        assertEquals(counters, prefs.getString("counter_groups_data", null))
        assertEquals(row.id, DiaryVault.prepare(prefs).single().id)
        assertFalse(prefs.contains("diary_pinhash"))
    }
}
