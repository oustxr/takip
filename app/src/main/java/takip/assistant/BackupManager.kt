// SPDX-License-Identifier: AGPL-3.0-or-later
package takip.assistant

import android.content.SharedPreferences
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.LocalDate
import java.time.LocalTime
import org.json.JSONArray
import org.json.JSONObject

internal object BackupManager {
    private const val FORMAT = "takip_assistant_backup"
    private const val PURPOSE = "takip:backup:v2"
    private const val MAX_BYTES = 16 * 1024 * 1024
    private val collections = setOf("routines_data", "notes_data", "water_data", "savings_data",
        "scheduled_reminders_v1", "counter_groups_data")
    private val keys = collections + setOf("water_goal", "is_dark_theme", "selected_language_code",
        "savings_goal", "savings_currency", DiaryVault.DATA, DiaryVault.HEADER)

    fun read(input: InputStream): JSONObject {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(output.size() + count <= MAX_BYTES)
            output.write(buffer, 0, count)
        }
        val root = JSONObject(output.toString("UTF-8"))
        require(root.getString("format") == FORMAT && root.getInt("version") in 1..2)
        return root
    }

    fun export(prefs: SharedPreferences, password: String): String {
        require(password.length in 12..256)
        val snapshot = prefs.all
        check(DiaryVault.OLD_KEY !in snapshot && DiaryVault.OLD_SALT !in snapshot)
        val values = JSONObject()
        snapshot.filterKeys { it in keys }.forEach { (key, value) ->
            values.put(key, if (key == DiaryVault.HEADER) DiaryVault.portable(value as String) else value)
        }
        validate(values)
        val salt = VaultCrypto.randomBytes(16)
        val encrypted = VaultCrypto.seal(VaultCrypto.derive(password, salt), values.toString().toByteArray(), PURPOSE)
        val raw = JSONObject().put("format", FORMAT).put("version", 2)
            .put("salt", VaultCrypto.encode(salt)).put("encrypted", encrypted).toString()
        require(raw.toByteArray().size <= MAX_BYTES)
        return raw
    }

    private fun legacy(source: JSONObject): JSONObject {
        val values = JSONObject()
        source.keys().forEach { name ->
            require((name in keys && name != DiaryVault.HEADER) || name == DiaryVault.OLD_KEY || name == DiaryVault.OLD_SALT)
            val item = source.getJSONObject(name)
            val type = when (name) {
                "is_dark_theme" -> "boolean"
                "water_goal" -> "int"
                else -> "string"
            }
            require(item.getString("type") == type)
            values.put(name, item.get("value"))
        }
        if (values.has(DiaryVault.OLD_KEY) || values.has(DiaryVault.OLD_SALT)) {
            val (header, data) = DiaryVault.migrateLegacy(values.getString(DiaryVault.OLD_KEY),
                values.getString(DiaryVault.OLD_SALT), values.optString(DiaryVault.DATA, "[]"))
            values.remove(DiaryVault.OLD_KEY)
            values.remove(DiaryVault.OLD_SALT)
            values.put(DiaryVault.HEADER, header).put(DiaryVault.DATA, data)
        }
        return values
    }

    // Build and validate a complete replacement before editing any live preference.
    fun restore(prefs: SharedPreferences, root: JSONObject, password: String) {
        require(root.getString("format") == FORMAT)
        val values = when (root.getInt("version")) {
            1 -> legacy(root.getJSONObject("preferences"))
            2 -> {
                require(password.length in 12..256)
                val key = VaultCrypto.derive(password, VaultCrypto.decode(root.getString("salt")))
                val bytes = VaultCrypto.open(key, root.getString("encrypted"), PURPOSE)
                val data = try { JSONObject(String(bytes, Charsets.UTF_8)) } finally { bytes.fill(0) }
                if (data.has(DiaryVault.HEADER)) {
                    data.put(DiaryVault.HEADER, DiaryVault.protect(data.getString(DiaryVault.HEADER)))
                }
                data
            }
            else -> error("Unsupported backup version")
        }
        validate(values)
        val changes = keys.associateWith { values.opt(it) }.toMutableMap()
        changes[DiaryVault.OLD_KEY] = null
        changes[DiaryVault.OLD_SALT] = null
        prefs.commitChecked(changes)
    }

    private fun validate(values: JSONObject) {
        require(values.length() > 0 && values.has(DiaryVault.DATA) == values.has(DiaryVault.HEADER))
        values.keys().forEach { key ->
            require(key in keys)
            val value = values.get(key)
            when (key) {
                "is_dark_theme" -> require(value is Boolean)
                "water_goal" -> require(value is Int && value > 0)
                else -> {
                    require(value is String)
                    when (key) {
                        DiaryVault.DATA -> DiaryVault.parse(value)
                        in collections -> rows(JSONArray(value)) { validateRow(key, it) }
                    }
                }
            }
        }
    }

    private fun rows(array: JSONArray, check: (JSONObject) -> Unit) {
        val ids = mutableSetOf<String>()
        for (i in 0 until array.length()) {
            val row = array.getJSONObject(i)
            val id = row.get("id")
            require(id is String && id.isNotBlank() && ids.add(id))
            check(row)
        }
    }

    private fun validateRow(key: String, row: JSONObject) {
        if (key != "water_data" && key != "savings_data") require(row.get("title") is String)
        when (key) {
            "routines_data" -> {
                RoutineDateType.valueOf(row.getString("dateType"))
                row.getBoolean("isCompleted")
                listOf("startDate", "endDate", "completedDate").forEach {
                    row.optString(it, "").takeIf(String::isNotEmpty)?.let { day -> LocalDate.parse(day) }
                }
                rows(row.getJSONArray("items")) {
                    it.getString("text")
                    it.getBoolean("isChecked")
                    it.optString("checkedDate", "").takeIf(String::isNotEmpty)?.let { day -> LocalDate.parse(day) }
                }
            }
            "counter_groups_data" -> rows(row.getJSONArray("items")) { item ->
                item.getString("title")
                rows(item.getJSONArray("entries")) {
                    LocalDate.parse(it.getString("date"))
                    requireNotNull(parseCounterAmount(it.get("amount").toString()))
                }
            }
            "scheduled_reminders_v1" -> {
                val start = LocalDate.parse(row.getString("startDate"))
                require(!LocalDate.parse(row.getString("endDate")).isBefore(start))
                LocalTime.of(row.getInt("hour"), row.getInt("minute"))
                row.getBoolean("daily")
            }
            else -> {
                LocalDate.parse(row.getString("date"))
                when (key) {
                    "notes_data" -> row.getString("content")
                    "water_data" -> { row.getString("time"); row.getInt("amount") }
                    "savings_data" -> require(row.getDouble("amount").isFinite())
                }
            }
        }
    }
}
