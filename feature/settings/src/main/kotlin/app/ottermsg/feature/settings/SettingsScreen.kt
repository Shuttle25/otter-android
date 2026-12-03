package app.ottermsg.feature.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.material.icons.outlined.PhoneLocked
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.viewModelScope
import app.ottermsg.core.data.account.LocalAccount
import app.ottermsg.core.data.profile.ProfileRepository
import androidx.compose.material.icons.outlined.TravelExplore
import app.ottermsg.core.data.settings.Settings as AppSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import app.ottermsg.core.ui.components.OtterAvatar
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.DataSaverOn
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ottermsg.core.data.account.AccountRepository
import app.ottermsg.core.data.sync.SyncEngine
import app.ottermsg.core.network.ConnectionState
import app.ottermsg.core.ui.components.OtterSectionHeader
import app.ottermsg.core.ui.components.OtterSettingsRow
import app.ottermsg.core.ui.components.OtterTopBar
import app.ottermsg.core.ui.components.SwitchRow
import app.ottermsg.core.ui.components.TrailingChevron
import androidx.compose.ui.platform.testTag
import app.ottermsg.core.ui.theme.Dimens
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel internal constructor(
    val account: StateFlow<LocalAccount?>, val connection: StateFlow<ConnectionState>,
    relayOnly: Flow<Boolean>, private val saveRelayOnly: suspend (Boolean) -> Unit,
    appLockOn: Flow<Boolean> = emptyFlow(), screenSecure: Flow<Boolean> = emptyFlow(),
    private val saveScreenSecure: suspend (Boolean) -> Unit = {}, themeMode: Flow<Int> = emptyFlow(),
    listed: Flow<Boolean> = emptyFlow(), private val saveListed: suspend (Boolean) -> Unit = {},
    saver: Flow<Boolean> = emptyFlow(), private val saveSaver: suspend (Boolean) -> Unit = {},
    needsReprotect: Flow<Boolean> = emptyFlow(),
) : ViewModel() {
    @Inject constructor(accounts: AccountRepository, sync: SyncEngine, settings: AppSettings, profile: ProfileRepository,
                        backups: BackupControl) :
        this(accounts.account, sync.connection, settings.observeCallsRelayOnly(), { settings.setCallsRelayOnly(it) },
            settings.observeAppLockOn(), settings.observeScreenSecure(), { settings.setScreenSecure(it) }, settings.observeThemeMode(),
            settings.observeCatalogListed(), { profile.setListed(it) }, settings.observeVideoSaver(), { settings.setVideoSaver(it) },
            backups.needsReprotect)

    /** «Резервная копия» row dot (D168): the backup still needs «Обновите защиту копии». */
    val backupNeedsUpdate: StateFlow<Boolean> = needsReprotect.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** «Звонки только через сервер» (D79), on by default. */
    val callsRelayOnly: StateFlow<Boolean> = relayOnly.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    fun setCallsRelayOnly(v: Boolean) { viewModelScope.launch { saveRelayOnly(v) } }

    /** «Блокировка приложения» subtitle (D121). */
    val appLockOn: StateFlow<Boolean> = appLockOn.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    /** «Запрет скриншотов» (D121): MainActivity applies it at once. */
    val screenSecure: StateFlow<Boolean> = screenSecure.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    fun setScreenSecure(v: Boolean) { viewModelScope.launch { saveScreenSecure(v) } }
    /** «Оформление» subtitle (D124). */
    val themeMode: StateFlow<Int> = themeMode.stateIn(viewModelScope, SharingStarted.Eagerly, 0)
    /** «Показывать меня в каталоге сети» (D136): signed into our own entry, off by default. */
    val catalogListed: StateFlow<Boolean> = listed.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    fun setCatalogListed(v: Boolean) { viewModelScope.launch { saveListed(v) } }
    /** «Экономить трафик в видеозвонках» (D126), off by default. */
    val videoSaver: StateFlow<Boolean> = saver.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    fun setVideoSaver(v: Boolean) { viewModelScope.launch { saveSaver(v) } }
}

fun connectionLabel(state: ConnectionState): Int = when (state) {
    is ConnectionState.Online -> R.string.settings_online
    ConnectionState.Connecting -> R.string.settings_connecting
    else -> R.string.settings_offline
}

/** The profile row's data (from the account), kept apart so the list can be drawn without an account. */
class ProfileHeader(val name: String, val username: String, val userId: ByteArray)

/** Everything the main Settings list shows. */
data class SettingsUi(
    val profile: ProfileHeader? = null, val connection: ConnectionState = ConnectionState.Connecting,
    val relayOnly: Boolean = true, val appLockOn: Boolean = false, val screenSecure: Boolean = false, val themeMode: Int = 0,
    val catalogListed: Boolean = false, val saver: Boolean = false, val fsiBlocked: Boolean = false,
    val backupNeedsUpdate: Boolean = false,
)

/** Settings: rows grouped under five section headers (D170). */
@Composable
fun SettingsRoute(onBack: () -> Unit, onInvite: () -> Unit, onProfile: () -> Unit, onPhotos: () -> Unit = {}, onBackup: () -> Unit = {},
                  onNotifications: () -> Unit = {}, onNetwork: () -> Unit = {}, onAppLock: () -> Unit = {},
                  onAppearance: () -> Unit = {}, onPhrase: () -> Unit = {}, versionText: String = "", vm: SettingsViewModel = hiltViewModel()) {
    val account by vm.account.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()
    val relayOnly by vm.callsRelayOnly.collectAsStateWithLifecycle()
    val appLockOn by vm.appLockOn.collectAsStateWithLifecycle()
    val screenSecure by vm.screenSecure.collectAsStateWithLifecycle()
    val themeMode by vm.themeMode.collectAsStateWithLifecycle()
    val catalogListed by vm.catalogListed.collectAsStateWithLifecycle()
    val saver by vm.videoSaver.collectAsStateWithLifecycle()
    val backupNeedsUpdate by vm.backupNeedsUpdate.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Re-read on every resume: the member may come back from Android's settings with full-screen ringing allowed.
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val fsiBlocked = remember(lifecycle) {
        Build.VERSION.SDK_INT >= 34 && !NotificationManagerCompat.from(context).canUseFullScreenIntent()
    }
    val ui = SettingsUi(account?.let { ProfileHeader(it.displayName, it.username, it.userId) }, connection, relayOnly, appLockOn,
        screenSecure, themeMode, catalogListed, saver, fsiBlocked, backupNeedsUpdate)
    SettingsScreen(ui, onBack, onInvite, onProfile, onPhotos, onBackup, onNotifications, onNetwork, onAppLock, onAppearance, onPhrase,
        versionText, onScreenSecure = vm::setScreenSecure, onCatalogListed = vm::setCatalogListed, onRelayOnly = vm::setCallsRelayOnly,
        onSaver = vm::setVideoSaver, onFsiFix = {
            if (Build.VERSION.SDK_INT >= 34) runCatching {
                context.startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + context.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        })
}

/** The main Settings list from data only (the route above reads the view model and the system). */
@Composable
internal fun SettingsScreen(
    ui: SettingsUi, onBack: () -> Unit = {}, onInvite: () -> Unit = {}, onProfile: () -> Unit = {}, onPhotos: () -> Unit = {},
    onBackup: () -> Unit = {}, onNotifications: () -> Unit = {}, onNetwork: () -> Unit = {}, onAppLock: () -> Unit = {},
    onAppearance: () -> Unit = {}, onPhrase: () -> Unit = {}, versionText: String = "", onScreenSecure: (Boolean) -> Unit = {},
    onCatalogListed: (Boolean) -> Unit = {}, onRelayOnly: (Boolean) -> Unit = {}, onSaver: (Boolean) -> Unit = {}, onFsiFix: () -> Unit = {},
) {
    Scaffold(containerColor = MaterialTheme.colorScheme.background,
        topBar = { OtterTopBar(stringResource(R.string.settings_title), onBack = onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            Spacer(Modifier.heightIn(min = Dimens.s8))
            ui.profile?.let { ProfileRow(it.name, it.username, it.userId, onProfile) }
            OtterSectionHeader(stringResource(R.string.settings_section_general))
            OtterSettingsRow(stringResource(R.string.settings_invite), icon = Icons.Outlined.PersonAdd, onClick = onInvite)
            OtterSettingsRow(stringResource(R.string.settings_notifications), icon = Icons.Outlined.Notifications, onClick = onNotifications)
            OtterSettingsRow(stringResource(R.string.settings_appearance), subtitle = stringResource(appearanceLabel(ui.themeMode)),
                icon = Icons.Outlined.Palette, onClick = onAppearance)
            OtterSettingsRow(stringResource(R.string.settings_photos), icon = Icons.Outlined.PhotoLibrary, onClick = onPhotos)
            OtterSectionHeader(stringResource(R.string.settings_section_privacy))
            SecurityRows(ui.appLockOn, onAppLock, ui.screenSecure, onScreenSecure)
            SwitchRow(stringResource(R.string.settings_catalog_listed), stringResource(R.string.settings_catalog_listed_sub),
                ui.catalogListed, onCatalogListed, icon = Icons.Outlined.TravelExplore)
            OtterSectionHeader(stringResource(R.string.settings_section_data))
            // D168: a dot while the backup needs «Обновите защиту копии»; the backup screen then opens the dialog
            OtterSettingsRow(stringResource(R.string.settings_backup), icon = Icons.Outlined.CloudDone, onClick = onBackup,
                dot = if (ui.backupNeedsUpdate) stringResource(R.string.reprotect_needed_cd) else null)
            OtterSettingsRow(stringResource(R.string.settings_phrase), icon = Icons.Outlined.Key, onClick = onPhrase)
            OtterSectionHeader(stringResource(R.string.settings_section_calls))
            CallSettingsRows(ui.relayOnly, onRelayOnly, ui.fsiBlocked, onFsiFix = onFsiFix, saver = ui.saver, onSaver = onSaver)
            OtterSectionHeader(stringResource(R.string.settings_section_network))
            val online = ui.connection as? ConnectionState.Online
            // title «Сеть», the status in the subtitle: label, node and transport only (never the address); opens «Состояние сети» (D123)
            val status = stringResource(connectionLabel(ui.connection))
            OtterSettingsRow(stringResource(R.string.settings_network),
                subtitle = online?.let { "$status · ${it.nodeLabel} · ${transportOf(it.url)}" } ?: status,
                icon = Icons.Outlined.Wifi, onClick = onNetwork)
            if (versionText.isNotEmpty()) VersionFooter(versionText)
        }
    }
}

/**
 * Call rows: the relay-only switch, the video data saver switch right under it (D126) and, when Android 14+ forbids
 * full-screen ringing on the lock screen, a one-tap fix that opens the system page.
 */
@Composable
internal fun CallSettingsRows(relayOnly: Boolean, onRelayOnly: (Boolean) -> Unit, fsiBlocked: Boolean, onFsiFix: () -> Unit,
                              saver: Boolean = false, onSaver: (Boolean) -> Unit = {}) {
    SwitchRow(stringResource(R.string.settings_calls_relay_only), stringResource(R.string.settings_calls_relay_only_sub),
        relayOnly, onRelayOnly, icon = Icons.Outlined.Dns)
    SwitchRow(stringResource(R.string.settings_calls_video_saver), stringResource(R.string.settings_calls_video_saver_sub),
        saver, onSaver, icon = Icons.Outlined.DataSaverOn)
    if (fsiBlocked) OtterSettingsRow(stringResource(R.string.settings_calls_fsi), icon = Icons.Outlined.PhoneLocked, onClick = onFsiFix)
}

/** «Otter 0.5.0 (abc1234)» at the very bottom of Settings (D63). */
@Composable
fun VersionFooter(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.screenGutter, vertical = Dimens.s24))
}

/** Avatar 48 dp + 12 dp gap (D160), name, @username and a chevron; the whole row opens Profile. */
@Composable
private fun ProfileRow(name: String, username: String, userId: ByteArray, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = Dimens.settingsRowWithCaptionMin).clickable(onClick = onClick)
            .padding(horizontal = Dimens.screenGutter, vertical = Dimens.s8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OtterAvatar(name, seed = userId, size = Dimens.avatarList)
        Spacer(Modifier.width(Dimens.s12))
        Column(Modifier.weight(1f).testTag("profile_text")) {
            Text(name, style = MaterialTheme.typography.titleMedium)
            Text("@$username", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TrailingChevron()
    }
}

/** A section heading inside sub-screens (e.g. «Состояние сети»); the main Settings list has none (owner 2026-11-16). */
@Composable
internal fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = Dimens.screenGutter, end = Dimens.screenGutter, top = Dimens.s24, bottom = Dimens.s8)
            .semantics { heading() })
}
