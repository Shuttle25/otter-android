package app.ottermsg.feature.media

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import app.ottermsg.core.ui.components.LocalAvatarPhotos
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ottermsg.core.data.calls.CallNotice
import app.ottermsg.core.ui.components.MediaPreview
import app.ottermsg.core.ui.components.OtterAvatar
import app.ottermsg.core.ui.components.OtterTopBar
import app.ottermsg.core.ui.theme.Dimens
import kotlinx.coroutines.launch

@Composable
fun ContactProfileRoute(
    onBack: () -> Unit, onOpenMedia: (MediaTab) -> Unit,
    /** A call was dialed (or one is in progress): open the call screen. */
    onCallStarted: () -> Unit = {},
    /** D162: a tap on the avatar when the person has a profile photo: open it full screen. */
    onOpenAvatar: (ByteArray) -> Unit = {},
    vm: ContactProfileViewModel = hiltViewModel(),
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val previews by vm.previews.collectAsStateWithLifecycle()
    val callWarning by vm.callWarning.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val micText = stringResource(R.string.profile_call_mic)
    val settingsText = stringResource(R.string.profile_settings)
    val unavailable = stringResource(R.string.profile_call_unavailable)
    // Calls (D80): microphone permission (first time) → push.status → warning → dial, as in the chat
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.prepareCall() else scope.launch {
            if (snackbar.showSnackbar(micText, actionLabel = settingsText) == SnackbarResult.ActionPerformed) {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            }
        }
    }
    val mutedText = stringResource(R.string.profile_muted_done); val unmutedText = stringResource(R.string.profile_unmuted_done)
    LaunchedEffect(Unit) { vm.muteEvents.collect { snackbar.showSnackbar(if (it) mutedText else unmutedText) } }
    LaunchedEffect(Unit) { vm.callStarted.collect { onCallStarted() } }
    LaunchedEffect(Unit) { vm.callNotices.collect { if (it == CallNotice.NotAvailable) snackbar.showSnackbar(unavailable) } }
    ContactProfileScreen(ui, previews, onBack,
        onCall = {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.prepareCall()
            else micPermission.launch(Manifest.permission.RECORD_AUDIO)
        },
        onToggleMute = vm::toggleMute, onOpenMedia = onOpenMedia, snackbar = snackbar, onOpenAvatar = { onOpenAvatar(ui.seed) })
    if (callWarning) {
        AlertDialog(
            onDismissRequest = vm::dismissCallWarning,
            text = { Text(stringResource(R.string.profile_call_no_push)) },
            confirmButton = { TextButton(onClick = vm::confirmCall) { Text(stringResource(R.string.profile_call_anyway)) } },
            dismissButton = { TextButton(onClick = vm::dismissCallWarning) { Text(stringResource(R.string.profile_cancel)) } },
        )
    }
}

/** D149: avatar, name, @username, call and mute, the attachments card and the per-kind rows (mockup 3). */
@Composable
fun ContactProfileScreen(
    ui: ContactProfileUi, previews: List<MediaPreview>, onBack: () -> Unit, onCall: () -> Unit, onToggleMute: () -> Unit,
    onOpenMedia: (MediaTab) -> Unit, snackbar: SnackbarHostState = remember { SnackbarHostState() },
    onOpenAvatar: () -> Unit = {},
) {
    Scaffold(containerColor = MaterialTheme.colorScheme.background, snackbarHost = { SnackbarHost(snackbar) },
        topBar = { OtterTopBar(stringResource(R.string.profile_title), onBack = onBack) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(horizontal = Dimens.screenGutter, vertical = Dimens.s8),
            verticalArrangement = Arrangement.spacedBy(Dimens.s16),
        ) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Dimens.s4)) {
                // D162: with a profile photo, the avatar opens it full screen
                val hasPhoto = LocalAvatarPhotos.current.small(ui.seed) != null
                val photoCd = stringResource(R.string.profile_photo_cd)
                Box(if (!hasPhoto) Modifier else Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onOpenAvatar)
                    .semantics { contentDescription = photoCd }.testTag(CONTACT_AVATAR_TAG)) {
                    OtterAvatar(ui.name, ui.seed, Dimens.avatarContactProfile)
                }
                Spacer(Modifier.height(Dimens.s4))
                Text(ui.name, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() })
                if (ui.username.isNotEmpty()) Text("@" + ui.username, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.s8)) {
                if (ui.canCall) ActionTile(Icons.Outlined.Call, stringResource(R.string.profile_call), onCall, Modifier.weight(1f))
                if (ui.muted) ActionTile(Icons.Outlined.NotificationsActive, stringResource(R.string.profile_unmute), onToggleMute, Modifier.weight(1f))
                else ActionTile(Icons.Outlined.NotificationsOff, stringResource(R.string.profile_mute), onToggleMute, Modifier.weight(1f))
            }
            val c = ui.counts
            if (c.total > 0) ChatMediaCard(c.total, previews, onClick = { onOpenMedia(MediaTab.PHOTOS) })
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(Dimens.cardRadius), color = MaterialTheme.colorScheme.surface) {
                if (c.total == 0) {
                    Text(stringResource(R.string.profile_no_media), style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(Dimens.s16))
                } else Column {
                    val rows = listOf(
                        Triple(MediaTab.PHOTOS, c.photos, Icons.Outlined.Image to R.string.media_tab_photos),
                        Triple(MediaTab.FILES, c.files, Icons.Outlined.Description to R.string.media_tab_files),
                        Triple(MediaTab.LINKS, c.links, Icons.Outlined.Link to R.string.media_tab_links),
                        Triple(MediaTab.PLACES, c.places, Icons.Outlined.Place to R.string.media_tab_places),
                    ).filter { it.second > 0 }
                    rows.forEachIndexed { i, (tab, n, look) ->
                        if (i > 0) HorizontalDivider(Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        CountRow(look.first, stringResource(look.second), n) { onOpenMedia(tab) }
                    }
                }
            }
        }
    }
}

const val CONTACT_AVATAR_TAG = "contact_avatar"

/** A tonal square-ish button: icon over a label that may wrap (long «Включить уведомления» at 360 dp). */
@Composable
private fun ActionTile(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier) {
    Surface(modifier.heightIn(min = 72.dp), shape = RoundedCornerShape(Dimens.cardRadius), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.clickable(role = Role.Button, onClick = onClick).padding(Dimens.s12),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Dimens.s4)) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center)
        }
    }
}

/** «Фото 12» row: min 56 dp, one button. */
@Composable
private fun CountRow(icon: ImageVector, title: String, count: Int, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = Dimens.settingsRowMin).clickable(role = Role.Button, onClick = onClick).padding(horizontal = Dimens.s16),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(Dimens.s16))
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Text(count.toString(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(Dimens.s4))
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
