package app.ottermsg.feature.settings

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatterySaver
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Settings as SettingsIcon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.NotificationManagerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewModelScope
import app.ottermsg.core.data.push.PushMode
import app.ottermsg.core.data.push.PushMonitor
import app.ottermsg.core.data.push.PushSwitches
import app.ottermsg.core.data.settings.Settings as AppSettings
import app.ottermsg.core.ui.components.OtterSettingsRow
import app.ottermsg.core.ui.components.OtterStatusRow
import app.ottermsg.core.ui.components.OtterTopBar
import app.ottermsg.core.ui.components.SwitchRow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class NotificationsUi(val mode: PushMode, val enabled: Boolean, val googleWake: Boolean = true)

/**
 * «Уведомления» (D61/D62/D94): the push mode, «Показывать уведомления», «Пробуждение через Google» (always shown,
 * even without Google services), and a link to Android's notification settings.
 */
@HiltViewModel
class NotificationsViewModel internal constructor(
    mode: Flow<PushMode>, enabled: Flow<Boolean>, wake: Flow<Boolean>,
    private val save: suspend (Boolean) -> Unit, private val saveWake: suspend (Boolean) -> Unit,
) : ViewModel() {
    @Inject constructor(monitor: PushMonitor, settings: AppSettings, switches: PushSwitches) :
        this(monitor.observeMode(), settings.observeNotificationsEnabled(), settings.observeGoogleWake(),
            { switches.setNotifications(it) }, { switches.setGoogleWake(it) })

    val ui: StateFlow<NotificationsUi?> = combine(mode, enabled, wake) { m, e, w -> NotificationsUi(m, e, w) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setEnabled(v: Boolean) { viewModelScope.launch { save(v) } }
    fun setGoogleWake(v: Boolean) { viewModelScope.launch { saveWake(v) } }
}

@Composable
fun NotificationsRoute(onBack: () -> Unit, vm: NotificationsViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Re-read on every resume: the member may come back from Android's settings with notifications allowed.
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val systemOn = remember(state) { NotificationManagerCompat.from(context).areNotificationsEnabled() }
    NotificationsScreen(ui, systemOn, onBack, vm::setEnabled, onSystem = {
        context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }, onGoogleWake = vm::setGoogleWake)
}

@Composable
fun NotificationsScreen(
    ui: NotificationsUi?, systemOn: Boolean, onBack: () -> Unit, onEnabled: (Boolean) -> Unit, onSystem: () -> Unit,
    onGoogleWake: (Boolean) -> Unit = {},
) {
    Scaffold(containerColor = MaterialTheme.colorScheme.background,
        topBar = { OtterTopBar(stringResource(R.string.settings_notifications), onBack = onBack) }) { padding ->
        val u = ui ?: return@Scaffold
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            val fast = u.mode == PushMode.FAST
            // «Быстрые уведомления» is a status (F6): working in FAST mode, unavailable in battery-saver mode.
            OtterStatusRow(stringResource(R.string.notif_mode_fast), stringResource(if (fast) R.string.notif_status_on else R.string.notif_status_off),
                icon = Icons.Outlined.NotificationsActive)
            if (!fast) OtterSettingsRow(stringResource(R.string.notif_mode_saver),
                subtitle = stringResource(if (!u.googleWake) R.string.notif_mode_saver_off_hint else R.string.notif_mode_saver_hint),
                icon = Icons.Outlined.BatterySaver)
            if (!systemOn) OtterSettingsRow(stringResource(R.string.notif_blocked), icon = Icons.Outlined.NotificationsOff)
            SwitchRow(stringResource(R.string.notif_show), null, u.enabled, onEnabled, icon = Icons.Outlined.Notifications)
            SwitchRow(stringResource(R.string.notif_google_wake), stringResource(R.string.notif_google_wake_hint), u.googleWake, onGoogleWake,
                icon = Icons.Outlined.CloudSync)
            if (!u.googleWake) OtterSettingsRow(stringResource(R.string.notif_google_wake_off_warning), icon = Icons.Outlined.NotificationsOff)
            OtterSettingsRow(stringResource(R.string.notif_system), icon = Icons.Outlined.SettingsIcon, onClick = onSystem)
        }
    }
}
