// SPDX-License-Identifier: AGPL-3.0-or-later
package takip.assistant

import android.content.Context
import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class DiarySession(
    private val context: Context,
    private val prefs: SharedPreferences,
    private val scope: CoroutineScope
) {
    val entries = mutableStateListOf<DiaryEntry>()
    var configured by mutableStateOf(DiaryVault.configured(prefs))
        private set
    var ready by mutableStateOf(false)
        private set
    var busy by mutableStateOf(true)
        private set
    var key by mutableStateOf<SecretKeySpec?>(null)
        private set
    var generation by mutableIntStateOf(0)
        private set
    var changingPin by mutableStateOf(false)

    fun lock() {
        generation++
        key = null
        changingPin = false
    }

    suspend fun prepare() {
        try {
            entries.addAll(withContext(Dispatchers.IO) { DiaryVault.prepare(prefs) })
            ready = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Keep the encrypted data untouched and block writes on an incomplete migration.
            ready = false
        } finally {
            busy = false
        }
    }

    fun submit(pin: String, tr: (String) -> String, next: String? = null) {
        if (busy || !ready) return
        busy = true
        val session = generation
        val setup = !configured
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { DiaryVault.authenticate(prefs, pin, setup, next) }
                // Don't reopen the diary if the activity was paused while deriving the key.
                if (session == generation) {
                    key = result
                    changingPin = false
                    if (next != null) toast(tr("diary_changed"))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (delay: PinDelay) {
                toast(tr("diary_wait").replace("{seconds}", delay.seconds.toString()))
            } catch (_: WrongPin) {
                toast(tr("diary_wrong"))
            } catch (_: Exception) {
                toast(tr("diary_error"))
            } finally {
                configured = DiaryVault.configured(prefs)
                busy = false
            }
        }
    }

    private fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
}

@Composable
internal fun rememberDiarySession(prefs: SharedPreferences): DiarySession {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val diary = remember(prefs) { DiarySession(context, prefs, scope) }
    LaunchedEffect(diary) { diary.prepare() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, diary) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) diary.lock()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return diary
}
