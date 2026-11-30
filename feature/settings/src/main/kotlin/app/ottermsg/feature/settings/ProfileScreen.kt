package app.ottermsg.feature.settings

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import app.ottermsg.feature.conversation.PhotoEditorDialog
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Share
import android.content.Intent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ottermsg.core.ui.components.OtterAvatar
import app.ottermsg.core.ui.components.OtterSettingsRow
import app.ottermsg.core.ui.components.OtterTopBar
import app.ottermsg.core.ui.theme.Dimens

/**
 * Profile (guide §10): avatar, name, username, account code; the name opens Edit name. D162: the avatar's camera badge
 * opens «Выбрать фото» / «Сделать фото» / «Удалить фото»; a picked photo opens the round 1:1 editor; with a photo set,
 * a tap on the avatar opens it full screen ([onOpenPhoto]).
 */
@Composable
fun ProfileRoute(onBack: () -> Unit, onEditName: () -> Unit, onOpenPhoto: () -> Unit = {}, vm: ProfileViewModel = hiltViewModel()) {
    val profile by vm.profile.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    val hasPhoto by vm.hasPhoto.collectAsStateWithLifecycle()
    val editing by vm.editing.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val shareTitle = stringResource(R.string.profile_share_username)
    val snackbar = remember { SnackbarHostState() }
    val saved = stringResource(R.string.profile_photo_saved)
    val failed = stringResource(R.string.profile_photo_failed)
    LaunchedEffect(Unit) { vm.results.collect { snackbar.showSnackbar(if (it == PhotoResult.Saved) saved else failed) } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { vm.onPicked(it) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { vm.onCameraResult(it) }
    fun launchCamera() {
        val f = vm.newCameraFile()
        val uri = FileProvider.getUriForFile(context, context.packageName + ".photos", f)
        runCatching { camera.launch(uri) }.onFailure { vm.onCameraResult(false) }
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera()
    }
    ProfileScreen(profile, pending, onBack, onEditName, onShareUsername = {
        // «Поделиться именем пользователя» (M9.5): "@name" through the system chooser, so others can find us exactly (D137)
        profile?.let { me ->
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "@${me.username}")
            runCatching { context.startActivity(Intent.createChooser(send, shareTitle)) }
        }
    }, hasPhoto = hasPhoto, photo = ProfilePhotoActions(
        onChoose = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        onTake = {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) launchCamera()
            else cameraPermission.launch(Manifest.permission.CAMERA)
        },
        onRemove = vm::removePhoto, onView = onOpenPhoto,
    ), snackbar = snackbar)
    editing?.let { path ->
        PhotoEditorDialog(path, onCancel = { vm.cancelEdit() }, onDone = vm::save, fixedRatio = 1f, round = true,
            onUnreadable = { vm.cancelEdit(unreadable = true) })
    }
}

/** D162: what the profile photo controls do (the route launches the picker / camera). */
class ProfilePhotoActions(val onChoose: () -> Unit = {}, val onTake: () -> Unit = {}, val onRemove: () -> Unit = {},
                          val onView: () -> Unit = {})

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(me: ProfileInfo?, pending: Boolean, onBack: () -> Unit, onEditName: () -> Unit, onShareUsername: () -> Unit = {},
                  hasPhoto: Boolean = false, photo: ProfilePhotoActions = ProfilePhotoActions(),
                  snackbar: SnackbarHostState = remember { SnackbarHostState() }, sheetOpen: Boolean = false) {
    var sheet by rememberSaveable { mutableStateOf(sheetOpen) }
    var confirmRemove by rememberSaveable { mutableStateOf(false) }
    Scaffold(containerColor = MaterialTheme.colorScheme.background, snackbarHost = { SnackbarHost(snackbar) },
        topBar = { OtterTopBar(stringResource(R.string.profile_title), onBack = onBack) }) { padding ->
        if (me == null) return@Scaffold
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(Dimens.s4)) // + the badge room = 24 dp, as before
            AvatarWithBadge(me, hasPhoto, onAvatar = { if (hasPhoto) photo.onView() else sheet = true }, onBadge = { sheet = true },
                onChoose = photo.onChoose, onTake = photo.onTake, onRemove = { confirmRemove = true })
            Text(me.displayName, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = Dimens.screenGutter))
            Text("@${me.username}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (pending) {
                Text(stringResource(R.string.profile_pending), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = Dimens.screenGutter, vertical = Dimens.s8))
            }
            Spacer(Modifier.height(Dimens.s24))
            OtterSettingsRow(stringResource(R.string.profile_name), subtitle = me.displayName, icon = Icons.Outlined.Badge,
                onClick = onEditName)
            OtterSettingsRow(stringResource(R.string.profile_username),
                subtitle = "@${me.username} · ${stringResource(R.string.profile_username_fixed)}", icon = Icons.Outlined.AlternateEmail)
            OtterSettingsRow(stringResource(R.string.profile_share_username), icon = Icons.Outlined.Share, onClick = onShareUsername)
            AccountCodeRow(accountCode(me.userId))
        }
    }
    if (sheet) ModalBottomSheet(onDismissRequest = { sheet = false }) {
        Column(Modifier.padding(bottom = Dimens.s16)) {
            val c = MaterialTheme.colorScheme.onSurface
            PhotoSheetRow(Icons.Outlined.Image, stringResource(R.string.profile_photo_choose), c) { sheet = false; photo.onChoose() }
            PhotoSheetRow(Icons.Outlined.PhotoCamera, stringResource(R.string.profile_photo_take), c) { sheet = false; photo.onTake() }
            if (hasPhoto) PhotoSheetRow(Icons.Outlined.Delete, stringResource(R.string.profile_photo_remove), MaterialTheme.colorScheme.error) {
                sheet = false; confirmRemove = true
            }
        }
    }
    if (confirmRemove) AlertDialog(onDismissRequest = { confirmRemove = false },
        text = { Text(stringResource(R.string.profile_photo_remove_q)) },
        confirmButton = { TextButton(onClick = { confirmRemove = false; photo.onRemove() }) { Text(stringResource(R.string.profile_photo_remove)) } },
        dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(stringResource(android.R.string.cancel)) } })
}

/**
 * D162: the big avatar with a camera badge. A tap on the avatar opens the photo (when set) or the photo sheet; the badge
 * always opens the sheet. TalkBack: one «Фото профиля» button with the sheet's choices as custom actions.
 */
@Composable
private fun AvatarWithBadge(me: ProfileInfo, hasPhoto: Boolean, onAvatar: () -> Unit, onBadge: () -> Unit,
                            onChoose: () -> Unit, onTake: () -> Unit, onRemove: () -> Unit) {
    val cd = stringResource(R.string.profile_photo_cd)
    val choose = stringResource(R.string.profile_photo_choose)
    val take = stringResource(R.string.profile_photo_take)
    val remove = stringResource(R.string.profile_photo_remove)
    Box(Modifier.size(Dimens.avatarProfile + BADGE_OVERHANG * 2)) {
        Box(Modifier.align(Alignment.Center).clip(CircleShape).clickable(role = Role.Button, onClick = onAvatar)
            .semantics {
                contentDescription = cd
                customActions = listOfNotNull(
                    CustomAccessibilityAction(choose) { onChoose(); true },
                    CustomAccessibilityAction(take) { onTake(); true },
                    if (hasPhoto) CustomAccessibilityAction(remove) { onRemove(); true } else null,
                )
            }.testTag(PROFILE_AVATAR_TAG)) {
            OtterAvatar(me.displayName, seed = me.userId, size = Dimens.avatarProfile)
        }
        // touch only: TalkBack reaches the same choices through the avatar's custom actions
        val latestOnBadge by rememberUpdatedState(onBadge)
        Box(Modifier.align(Alignment.BottomEnd).size(Dimens.minTouch).testTag(PROFILE_PHOTO_BADGE_TAG)
            .pointerInput(Unit) { detectTapGestures { latestOnBadge() } }, contentAlignment = Alignment.Center) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
                border = BorderStroke(2.dp, MaterialTheme.colorScheme.background)) {
                Icon(Icons.Outlined.PhotoCamera, contentDescription = null, modifier = Modifier.padding(5.dp).size(16.dp))
            }
        }
    }
}

/** Room around the avatar for the badge's 48 dp touch target, so it never covers the avatar's centre. */
private val BADGE_OVERHANG = 20.dp
const val PROFILE_AVATAR_TAG = "profile_avatar"
const val PROFILE_PHOTO_BADGE_TAG = "profile_photo_badge"

/** D162: «Выбрать фото» / «Сделать фото» / «Удалить фото» (the last only when a photo is set). */
@Composable
private fun PhotoSheetRow(icon: ImageVector, text: String, color: Color, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = Dimens.settingsRowMin).clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = Dimens.screenGutter), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = color)
        Spacer(Modifier.width(Dimens.s16))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = color)
    }
}

/**
 * «Код аккаунта» (D111): the user id as 32 hex digits in 8 groups of 4, to be read aloud to the admin after a lost
 * phone (`otter-admin user rekey NAME --new CODE` accepts it with or without the spaces).
 */
fun accountCode(userId: ByteArray): String = userId.joinToString("") { "%02x".format(it) }.chunked(4).joinToString(" ")

/** The account code; a long press copies it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AccountCodeRow(code: String) {
    val clipboard = LocalClipboardManager.current
    val copy = stringResource(R.string.profile_account_code_copy)
    Row(Modifier.fillMaxWidth()
        .combinedClickable(onClick = {}, onLongClick = { clipboard.setText(AnnotatedString(code)) }, onLongClickLabel = copy)
        .semantics { customActions = listOf(CustomAccessibilityAction(copy) { clipboard.setText(AnnotatedString(code)); true }) }
        .padding(horizontal = Dimens.screenGutter, vertical = Dimens.s8),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Key, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(Dimens.s16))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.profile_account_code), style = MaterialTheme.typography.bodyLarge)
            Text(code, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
            Text(stringResource(R.string.profile_account_code_hint), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
