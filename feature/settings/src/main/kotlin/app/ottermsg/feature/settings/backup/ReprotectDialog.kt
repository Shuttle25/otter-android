package app.ottermsg.feature.settings.backup

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ottermsg.core.data.backup.BackupManager
import app.ottermsg.core.ui.theme.Dimens
import app.ottermsg.feature.settings.BackupControl
import app.ottermsg.feature.settings.R
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import app.ottermsg.core.data.settings.Settings as AppSettings

/**
 * «Обновите защиту копии» (D168): a phone with a real backup protected with Argon2 profile P1 is asked once, at the
 * first app start with the network reachable, to re-enter the backup password; the backup is then made again with P2.
 * «Позже» closes it; the «Резервная копия» row keeps a dot and the same action until it is done.
 */
@HiltViewModel
class ReprotectViewModel internal constructor(
    private val backups: BackupControl, private val shownMs: suspend () -> Long, private val markShown: suspend () -> Unit,
) : ViewModel() {
    @Inject constructor(backups: BackupControl, settings: AppSettings) :
        this(backups, settings::reprotectPromptShownMs, { settings.setReprotectPromptShownMs(System.currentTimeMillis()) })

    /** [fromPrompt]: opened by the app-start prompt; it counts as asked once it is on screen ([onShown]). */
    data class Ui(val open: Boolean = false, val pw: String = "", val busy: Boolean = false, @param:StringRes val error: Int? = null,
                  val fromPrompt: Boolean = false)

    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui
    val needed: StateFlow<Boolean> = backups.needsReprotect.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /**
     * App start: waits until the backup needs it and the app is online, then opens the dialog. It counts as asked —
     * once per install — when the dialog is first composed ([onShown]), not before.
     */
    suspend fun promptOnce() {
        if (shownMs() != 0L) return
        combine(backups.needsReprotect, backups.online) { need, online -> need && online }.first { it }
        if (shownMs() != 0L) return
        _ui.update { if (it.open) it else Ui(open = true, fromPrompt = true) }
    }

    private var marked = false
    /** The dialog is on screen: an app-start prompt is now asked (stored once). */
    fun onShown() {
        if (marked || !_ui.value.fromPrompt) return
        marked = true
        viewModelScope.launch { markShown() }
    }

    /** The «Резервная копия» screen (reached from the row with the dot) opens it while it is needed. */
    fun openIfNeeded() { viewModelScope.launch { if (backups.needsReprotect.first()) open() } }

    fun open() = _ui.update { if (it.open) it else Ui(open = true) }
    fun later() = _ui.update { if (it.busy) it else Ui() }
    fun onPw(v: String) = _ui.update { if (it.busy) it else it.copy(pw = v, error = null) }

    fun submit() {
        val u = _ui.value
        if (u.busy || u.pw.isEmpty()) return
        _ui.value = u.copy(busy = true, error = null)
        viewModelScope.launch {
            val r = backups.reprotect(u.pw)
            _ui.value = if (r == BackupManager.OK) Ui() else _ui.value.copy(busy = false, error = errorFor(r))
        }
    }

    companion object {
        fun errorFor(code: Int): Int = when (code) {
            BackupManager.ERR_WRONG_PASSWORD -> R.string.reprotect_wrong
            BackupManager.ERR_OFFLINE -> R.string.reprotect_offline
            BackupManager.ERR_MEMORY -> R.string.reprotect_memory
            BackupManager.ERR_QUOTA -> R.string.backup_quota
            else -> R.string.backup_failed
        }
    }
}

/**
 * App start hook: shows the dialog once while it is needed and the app is online. [ready]: the notification prompts
 * of the same start are done, so the two never stack (Android 14+ first start).
 */
@Composable
fun ReprotectPromptOnce(ready: Boolean, vm: ReprotectViewModel = hiltViewModel()) {
    LaunchedEffect(vm, ready) { if (ready) vm.promptOnce() }
    ReprotectHost(vm)
}

@Composable
fun ReprotectHost(vm: ReprotectViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    if (ui.open) {
        LaunchedEffect(Unit) { vm.onShown() }
        ReprotectDialog(ui, vm::onPw, vm::submit, vm::later)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReprotectDialog(ui: ReprotectViewModel.Ui, onPw: (String) -> Unit, onSubmit: () -> Unit, onLater: () -> Unit) {
    // the password is on screen: no screenshots or recents preview of this window
    BasicAlertDialog(onDismissRequest = { if (!ui.busy) onLater() }, properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)) {
        ReprotectCard(ui, onPw, onSubmit, onLater)
    }
}

/** The dialog's card (an AlertDialog's look); drawn on its own in the JVM screenshot tests. */
@Composable
internal fun ReprotectCard(ui: ReprotectViewModel.Ui, onPw: (String) -> Unit, onSubmit: () -> Unit, onLater: () -> Unit,
                           modifier: Modifier = Modifier) {
    var visible by rememberSaveable { mutableStateOf(false) }
    Surface(modifier, shape = AlertDialogDefaults.shape, color = AlertDialogDefaults.containerColor,
        tonalElevation = AlertDialogDefaults.TonalElevation) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(Dimens.s24), verticalArrangement = Arrangement.spacedBy(Dimens.s16)) {
            Text(stringResource(R.string.reprotect_title), style = MaterialTheme.typography.headlineSmall,
                color = AlertDialogDefaults.titleContentColor, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.reprotect_text), style = MaterialTheme.typography.bodyMedium,
                color = AlertDialogDefaults.textContentColor)
            OutlinedTextField(ui.pw, onPw, label = { Text(stringResource(R.string.backup_password)) }, singleLine = true,
                enabled = !ui.busy, isError = ui.error != null,
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { visible = !visible }) {
                        Icon(if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            contentDescription = stringResource(R.string.backup_show))
                    }
                },
                supportingText = ui.error?.let { e -> { Text(stringResource(e)) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onSubmit() }),
                modifier = Modifier.fillMaxWidth())
            if (ui.busy) Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(Dimens.s24), color = MaterialTheme.colorScheme.primary, strokeWidth = 2.dp)
                Spacer(Modifier.width(Dimens.s16))
                Text(stringResource(R.string.backup_preparing), style = MaterialTheme.typography.bodyMedium)
            }
            // «Позже» and «Обновить» end on the right, wrapping below each other when they do not fit (font 1.3)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.s8, Alignment.End)) {
                TextButton(onClick = onLater, enabled = !ui.busy) { Text(stringResource(R.string.reprotect_later)) }
                TextButton(onClick = onSubmit, enabled = ui.pw.isNotEmpty() && !ui.busy) { Text(stringResource(R.string.reprotect_update)) }
            }
        }
    }
}
