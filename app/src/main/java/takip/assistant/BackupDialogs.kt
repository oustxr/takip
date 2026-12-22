// SPDX-License-Identifier: AGPL-3.0-or-later
package takip.assistant

import android.app.Activity
import android.content.SharedPreferences
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
internal fun BackupDialogs(
    visible: Boolean,
    close: () -> Unit,
    prefs: SharedPreferences,
    diary: DiarySession,
    tr: (String) -> String
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<String?>(null) }
    var source by remember { mutableStateOf<JSONObject?>(null) }
    fun dismiss() {
        exporting = false
        source = null
        close()
    }
    fun toast(key: String) = Toast.makeText(context, tr(key), Toast.LENGTH_LONG).show()
    fun runAction(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                toast("backup_error")
            } finally {
                busy = false
            }
        }
    }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val encrypted = pending
        pending = null
        if (uri != null) runAction {
            withContext(Dispatchers.IO) {
                // Losing process state during the picker must never truncate an existing backup.
                checkNotNull(encrypted)
                checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use {
                    it.write(encrypted)
                }
            }
            toast("backup_exported")
        }
    }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runAction {
            source = withContext(Dispatchers.IO) {
                checkNotNull(context.contentResolver.openInputStream(uri)).use { BackupManager.read(it) }
            }
        }
    }

    val file = source
    val secure = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)
    if (busy) {
        AlertDialog(onDismissRequest = {}, confirmButton = {}, text = { LinearProgressIndicator() }, properties = secure)
    } else if (exporting || file != null) {
        val legacy = file?.optInt("version") == 1
        var password by remember { mutableStateOf("") }
        var repeat by remember { mutableStateOf("") }
        val passwordFocus = remember { FocusRequester() }
        val repeatFocus = remember { FocusRequester() }
        var submitted by remember { mutableStateOf(false) }
        val invalidLength = exporting && password.length !in 12..256
        val mismatch = exporting && !invalidLength && repeat != password
        AlertDialog(
            properties = secure,
            onDismissRequest = ::dismiss,
            title = { Text(tr(if (exporting) "backup_export" else "backup_import")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!exporting) Text(tr("backup_replace"), color = MaterialTheme.colorScheme.error)
                    if (legacy) {
                        Text(tr("backup_legacy"))
                    } else {
                        Text(tr("backup_hint"))
                        SecretField(password, tr("backup_password"), passwordFocus,
                            next = exporting, error = submitted && invalidLength) { password = it }
                        if (exporting) SecretField(repeat, tr("backup_repeat"), repeatFocus,
                            error = submitted && mismatch) { repeat = it }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = exporting || legacy || password.length in 12..256,
                    onClick = {
                        if (invalidLength || mismatch) {
                            submitted = true
                            if (invalidLength) {
                                passwordFocus.requestFocus()
                                toast("backup_length")
                            } else {
                                repeatFocus.requestFocus()
                                toast(if (repeat.isEmpty()) "backup_repeat" else "backup_mismatch")
                            }
                            return@TextButton
                        }
                        val pass = password
                        if (file == null) {
                            if (diary.configured && diary.key == null) {
                                toast("backup_unlock")
                                dismiss()
                            } else runAction {
                                pending = withContext(Dispatchers.IO) { BackupManager.export(prefs, pass) }
                                dismiss()
                                save.launch("takip-backup.json")
                            }
                        } else runAction {
                            diary.lock()
                            val oldReminders = ReminderStore.load(context)
                            withContext(Dispatchers.IO) { BackupManager.restore(prefs, file, pass) }
                            dismiss()
                            oldReminders.forEach { runCatching { ReminderScheduler.cancel(context, it.id) } }
                            toast("backup_imported")
                            (context as? Activity)?.recreate()
                        }
                    }
                ) { Text(tr(if (exporting) "backup_export" else "backup_import")) }
            },
            dismissButton = { TextButton(onClick = ::dismiss) { Text(tr("common_cancel")) } }
        )
    } else if (visible) {
        AlertDialog(
            properties = secure,
            onDismissRequest = ::dismiss,
            title = { Text(tr("backup_title")) },
            text = { Text(tr("backup_description")) },
            confirmButton = {
                if (diary.busy) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                } else TextButton(onClick = {
                    when {
                        !diary.ready -> toast("diary_error")
                        diary.configured && diary.key == null -> toast("backup_unlock")
                        else -> exporting = true
                    }
                }) { Text(tr("backup_export")) }
            },
            dismissButton = {
                Row {
                    TextButton(enabled = !diary.busy, onClick = {
                        dismiss()
                        // Some document providers report copied JSON files as generic binary data.
                        // BackupManager validates size, format and version before any restore.
                        load.launch(arrayOf("*/*"))
                    }) { Text(tr("backup_import")) }
                    TextButton(onClick = ::dismiss) { Text(tr("common_cancel")) }
                }
            }
        )
    }
}

@Composable
private fun SecretField(
    value: String,
    label: String,
    focus: FocusRequester,
    next: Boolean = false,
    error: Boolean = false,
    change: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = change,
        label = { Text(label) },
        isError = error,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            imeAction = if (next) ImeAction.Next else ImeAction.Done
        ),
        singleLine = true,
        modifier = Modifier.fillMaxWidth().focusRequester(focus)
    )
}
