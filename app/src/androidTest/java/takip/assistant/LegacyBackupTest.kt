// SPDX-License-Identifier: AGPL-3.0-or-later
package takip.assistant

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

// This file was exported by the published v1.0.0 APK on a disposable emulator.
// All records, including the diary PIN 1234, are artificial test data.
class LegacyBackupTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val file = "restore-test-" + UUID.randomUUID()
    private val prefs = inst.targetContext.getSharedPreferences(file, Context.MODE_PRIVATE)

    private fun original() = inst.context.assets.open("takip-v1-synthetic.json").use { BackupManager.read(it) }

    @After fun clean() { inst.targetContext.deleteSharedPreferences(file) }

    @Test fun realExportRestoresAllCollectionsAndUnlocksBothEntries() {
        val backup = original()
        val values = backup.getJSONObject("preferences")
        assertEquals(14, values.length())
        BackupManager.restore(prefs, backup, "")
        assertFalse(prefs.contains("diary_pinhash"))
        assertFalse(prefs.contains("diary_salt"))
        val rows = DiaryVault.prepare(prefs)
        val previous = DiaryVault.parse(values.getJSONObject("diary_data").getString("value"))
        assertEquals(previous.map { it.id to it.date }, rows.map { it.id to it.date })
        val key = DiaryVault.authenticate(prefs, "1234", false)
        assertEquals(listOf("İlk kayıt — merhaba ☀", "Tatil günü\nYeşil çay 🍵"), rows.map { DiaryVault.decrypt(it, key) })
        val after = prefs.all
        values.keys().forEach { name ->
            if (!name.startsWith("diary_")) assertEquals(name, values.getJSONObject(name).get("value"), after[name])
        }
        val tasks = JSONArray(after.getValue("routines_data") as String).getJSONObject(0).getJSONArray("items")
        assertEquals(100, tasks.length())
        assertTrue(tasks.getJSONObject(0).getBoolean("isChecked"))
        assertEquals("Task 100", tasks.getJSONObject(99).getString("text"))
        val entries = JSONArray(after.getValue("counter_groups_data") as String).getJSONObject(0)
            .getJSONArray("items").getJSONObject(0).getJSONArray("entries")
        val item = CounterItem(title = "Steps", entries = List(entries.length()) {
            CounterEntry(amount = requireNotNull(parseCounterAmount(entries.getJSONObject(it).get("amount").toString())))
        })
        assertEquals("25", item.total.toPlainString())
    }

    @Test fun invalidRecordDoesNotEraseExistingPreferences() {
        val backup = original()
        check(prefs.edit().putString("notes_data", "preserve").commit())
        val before = prefs.all
        backup.getJSONObject("preferences").getJSONObject("routines_data").put("value", "[{}]")
        assertTrue(runCatching { BackupManager.restore(prefs, backup, "") }.isFailure)
        assertEquals(before, prefs.all)
    }
}
