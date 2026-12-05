package app.ottermsg.feature.conversation

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.material3.SnackbarHost
import app.ottermsg.core.ui.components.PersonCard
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import app.ottermsg.core.ui.callLineText
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarResult
import app.ottermsg.core.data.calls.CallNotice
import app.ottermsg.core.data.media.FileNames
import app.ottermsg.core.data.media.mimeFor
import app.ottermsg.core.data.media.FileState
import app.ottermsg.core.data.media.FileUi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.ottermsg.core.ui.components.AnchoredMenu
import app.ottermsg.core.ui.components.DeliveryStatus
import app.ottermsg.core.ui.components.MenuAction
import app.ottermsg.core.ui.components.OtterAvatar
import app.ottermsg.core.ui.components.OtterEmptyState
import app.ottermsg.core.ui.components.groupEventText
import androidx.compose.ui.res.pluralStringResource
import app.ottermsg.core.ui.R as UiR
import androidx.compose.ui.unit.dp
import app.ottermsg.core.ui.components.OtterTopBar
import app.ottermsg.core.ui.theme.Dimens
import app.ottermsg.feature.location.SharingStrip
import app.ottermsg.feature.media.FileTap
import app.ottermsg.feature.media.RiskyFileDialog
import app.ottermsg.feature.media.fileTap
import app.ottermsg.feature.media.viewFile
import kotlinx.coroutines.launch

/** The «Обновить» state of news bubbles (D68): shown only for a versionCode above [installedCode]. */
class NewsUpdate(
    val installedCode: Int = Int.MAX_VALUE, val state: UpdateUi = UpdateUi.Idle,
    val onUpdate: (app.ottermsg.proto.v1.AppUpdate) -> Unit = {},
)

/** Photo callbacks of the conversation screen. */
class PhotoActions(
    val onPick: () -> Unit = {}, val onCamera: () -> Unit = {}, val onOpen: (Long) -> Unit = {},
    val onDownload: (Long) -> Unit = {}, val onSave: (Long) -> Unit = {},
)

/** File callbacks of the conversation screen (D147). [onOpen] and [onShare] get the local id and the file name. */
class FileActions(
    val onPick: () -> Unit = {},
    val observe: (Long) -> kotlinx.coroutines.flow.Flow<FileUi?> = { kotlinx.coroutines.flow.flowOf(null) },
    val onDownload: (Long) -> Unit = {}, val onCancel: (Long) -> Unit = {},
    val onOpen: (Long, String) -> Unit = { _, _ -> }, val onSave: (Long) -> Unit = {},
    val onShare: (Long, String) -> Unit = { _, _ -> },
)

/** Location callbacks of the conversation screen (M11). */
class LocationActions(
    val onPick: () -> Unit = {}, val onOpen: (String) -> Unit = {}, val onStopSharing: () -> Unit = {},
)

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ConversationRoute(
    onBack: () -> Unit, onOpenGroupInfo: (String) -> Unit = {}, onMessageInfo: (Long) -> Unit = {},
    onOpenPhoto: (Long) -> Unit = {},
    /** D149: the header of a 1:1 chat: the contact profile. */
    onOpenProfile: () -> Unit = {},
    /** A call was dialed (or one is in progress): open the call screen. */
    onCallStarted: () -> Unit = {},
    /** «Написать» on the card of a mentioned `@username`: open that direct conversation. */
    onOpenConversation: (Long) -> Unit = {},
    /** 📎 → «Местоположение»: the picker of this chat (D143). */
    onPickLocation: () -> Unit = {},
    /** A tap on a location bubble: the live map focused on that message (hex message id). */
    onOpenLocation: (String) -> Unit = {},
    /** D161: the strip's list icon: «Закреплённые сообщения» of this chat. */
    onOpenPins: () -> Unit = {},
    vm: ConversationViewModel = hiltViewModel(),
) {
    val pinIndex by vm.pinIndex.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val focus by vm.focus.collectAsStateWithLifecycle()
    val text by vm.text.collectAsStateWithLifecycle()
    val sending by vm.sending.collectAsStateWithLifecycle()
    val pending by vm.pendingPhoto.collectAsStateWithLifecycle()
    val photoSending by vm.photoSending.collectAsStateWithLifecycle()
    val updateState by vm.updateState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val snackbar = remember { SnackbarHostState() }
    var cameraDenied by remember { mutableStateOf(false) }
    var saveAfterPermission by remember { mutableStateOf<Long?>(null) }
    // Visible conversation = read: on enter and whenever new incoming messages arrive while resumed.
    LaunchedEffect(ui.lastIncomingId) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { vm.markRead() } }
    // While resumed this chat is the active one: incoming messages here post no notification (D62).
    LifecycleResumeEffect(vm.conversationId) {
        vm.onVisible(true)
        onPauseOrDispose { vm.onVisible(false) }
    }
    val unreadable = stringResource(R.string.conv_photo_unreadable)
    val editFailed = stringResource(R.string.photo_edit_failed)
    val saved = stringResource(R.string.conv_photo_saved)
    val saveFailed = stringResource(R.string.conv_photo_save_failed)
    LaunchedEffect(Unit) {
        vm.events.collect { e ->
            snackbar.showSnackbar(when (e) { PhotoEvent.Unreadable -> unreadable; PhotoEvent.EditFailed -> editFailed; PhotoEvent.Saved -> saved; PhotoEvent.SaveFailed -> saveFailed })
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { vm.onPicked(it) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { vm.onCameraResult(it) }
    fun launchCamera() {
        val f = vm.newCameraFile()
        val uri = FileProvider.getUriForFile(context, context.packageName + ".photos", f)
        runCatching { camera.launch(uri) }.onFailure { vm.onCameraResult(false) }
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera() else cameraDenied = true
    }
    val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val id = saveAfterPermission
        saveAfterPermission = null
        if (granted && id != null) vm.saveToGallery(id)
    }
    // Calls (D80): microphone permission (first time) → push.status → warning → dial.
    val callWarning by vm.callWarning.collectAsStateWithLifecycle()
    var micDenied by remember { mutableStateOf(false) }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.prepareCall() else micDenied = true
    }
    val startCall = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.prepareCall()
        else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }
    val mutedText = stringResource(R.string.conv_muted_done); val unmutedText = stringResource(R.string.conv_unmuted_done)
    LaunchedEffect(Unit) { vm.muteEvents.collect { snackbar.showSnackbar(if (it) mutedText else unmutedText) } }
    LaunchedEffect(Unit) { vm.callStarted.collect { onCallStarted() } }
    // `@username` mentions (M9.5): a hit opens the person card, anything else says why in a snackbar
    val person by vm.person.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        vm.lookupFailed.collect { r -> lookupMessage(r)?.let { snackbar.showSnackbar(context.getString(it)) } }
    }
    val unavailable = stringResource(R.string.conv_call_unavailable)
    LaunchedEffect(Unit) { vm.callNotices.collect { if (it == CallNotice.NotAvailable) snackbar.showSnackbar(unavailable) } }
    val micText = stringResource(R.string.conv_call_mic)
    val settingsText = stringResource(R.string.conv_camera_settings)
    LaunchedEffect(micDenied) {
        if (!micDenied) return@LaunchedEffect
        micDenied = false
        if (snackbar.showSnackbar(micText, actionLabel = settingsText) == SnackbarResult.ActionPerformed) {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        }
    }
    val pickImage = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    // ---- files (D147) ----
    val pendingFile by vm.pendingFile.collectAsStateWithLifecycle()
    val fileSending by vm.fileSending.collectAsStateWithLifecycle()
    val photoOriginal by vm.photoOriginal.collectAsStateWithLifecycle()
    val photoEdit by vm.photoEdit.collectAsStateWithLifecycle()
    val stripChoice by vm.stripChoice.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { vm.onFilePicked(it) }
    var saveFileAfterPermission by remember { mutableStateOf<Long?>(null) }
    val saveFailedText = stringResource(R.string.conv_photo_save_failed)
    val fileStoragePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val id = saveFileAfterPermission
        saveFileAfterPermission = null
        if (id != null) { if (granted) vm.saveFile(id) else scope.launch { snackbar.showSnackbar(saveFailedText) } }
    }
    val fileTexts = mapOf(
        FileEvent.TooLarge to stringResource(R.string.file_too_large), FileEvent.NoSpace to stringResource(R.string.file_no_space),
        FileEvent.Unreadable to stringResource(R.string.file_unreadable), FileEvent.NotMember to stringResource(R.string.file_not_member),
        FileEvent.Saved to stringResource(R.string.file_saved), FileEvent.SaveFailed to stringResource(R.string.conv_photo_save_failed),
    )
    LaunchedEffect(Unit) { vm.fileEvents.collect { snackbar.showSnackbar(fileTexts.getValue(it)) } }
    val openWith = stringResource(R.string.file_open_with)
    val noApp = stringResource(R.string.file_no_app)
    val shareTitle = stringResource(R.string.file_share)
    val fileActions = FileActions(
        onPick = { runCatching { documentPicker.launch(arrayOf("*/*")) } },
        observe = vm::observeFile,
        onDownload = { vm.downloadFile(it) }, onCancel = { vm.cancelFile(it) },
        onOpen = { id, name ->
            scope.launch {
                val uri = vm.openFile(id) ?: run { snackbar.showSnackbar(fileTexts.getValue(FileEvent.Unreadable)); return@launch }
                if (!viewFile(context, uri, name, openWith)) snackbar.showSnackbar(noApp)
            }
        },
        onSave = { id ->
            if (vm.downloadsNeedPermission()) { saveFileAfterPermission = id; fileStoragePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) }
            else vm.saveFile(id)
        },
        onShare = { id, name ->
            scope.launch {
                val uri = vm.openFile(id) ?: run { snackbar.showSnackbar(fileTexts.getValue(FileEvent.Unreadable)); return@launch }
                val send = Intent(Intent.ACTION_SEND).setType(FileNames.mimeFor(name)).putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                send.clipData = ClipData.newRawUri(name, uri)
                if (runCatching { context.startActivity(Intent.createChooser(send, shareTitle)) }.isFailure) snackbar.showSnackbar(noApp)
            }
        },
    )
    val actions = PhotoActions(
        onPick = pickImage,
        onCamera = {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) launchCamera()
            else cameraPermission.launch(Manifest.permission.CAMERA)
        },
        onOpen = onOpenPhoto,
        onDownload = { vm.download(it) },
        onSave = { id ->
            if (vm.galleryNeedsPermission()) { saveAfterPermission = id; storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) }
            else vm.saveToGallery(id)
        },
    )
    CompositionLocalProvider(LocalPhotoSource provides vm.photoSource) {
        ConversationScreen(ui, text, sending, onBack, vm::onText, vm::send, { vm.retry(it) }, { vm.delete(it) }, vm.sent,
            onOpenGroupInfo = { if (ui.isGroup) onOpenGroupInfo(ui.groupIdHex) }, onMessageInfo = onMessageInfo, onOpenProfile = onOpenProfile,
            photoActions = actions, snackbar = snackbar,
            update = NewsUpdate(vm.installedCode, updateState, vm::startUpdate),
            onCall = startCall, onCallBack = { if (ui.canCall) startCall() }, onUsername = vm::openUsername,
            location = LocationActions(onPick = onPickLocation, onOpen = onOpenLocation, onStopSharing = { vm.stopSharing() }),
            onToggleMute = vm::toggleMute, files = fileActions, focus = focus, onFocusShown = vm::focusShown,
            pins = PinActions(pinIndex, onPin = { id, shared -> vm.pin(id, shared) }, onUnpin = { id, all -> vm.unpin(id, all) },
                onStripTap = vm::onPinStripTap, onOpenList = onOpenPins))
    }
    person?.let { p ->
        ModalBottomSheet(onDismissRequest = vm::dismissPerson) {
            PersonCard(p.contact.displayName, p.contact.username, p.contact.userId, p.hasChat,
                onWrite = { vm.writeTo(p.contact.userId, onOpenConversation) })
        }
    }
    if (callWarning) {
        AlertDialog(
            onDismissRequest = vm::dismissCallWarning,
            text = { Text(stringResource(R.string.conv_call_no_push)) },
            confirmButton = { TextButton(onClick = vm::confirmCall) { Text(stringResource(R.string.conv_call_anyway)) } },
            dismissButton = { TextButton(onClick = vm::dismissCallWarning) { Text(stringResource(R.string.conv_cancel)) } },
        )
    }
    pending?.let { path ->
        PhotoPreview(path, text, photoSending, onCancel = vm::cancelPhoto, onSend = { vm.sendPhoto(it) },
            original = photoOriginal, onOriginal = vm::setPhotoOriginal, edit = photoEdit, onEdit = vm::setPhotoEdit)
    }
    // above the preview: an original photo whose format can't be cleaned
    if (stripChoice != null) StripChoiceDialog(onCompress = vm::compressInstead, onAsIs = vm::sendAsIs, onCancel = vm::dismissStripChoice)
    pendingFile?.let { uri ->
        // name and size from the provider; a lost grant (process death) shows «файл» and sending says it can't be read
        val info by androidx.compose.runtime.produceState<Pair<String, Long>?>(null, uri) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { pickedNameAndSize(context, uri) }
        }
        info?.let { (name, size) ->
            FilePreviewSheet(name, size, text, fileSending, onCancel = vm::closeFileSheet, onSend = vm::sendFile)
        }
    }
    if (cameraDenied) {
        AlertDialog(
            onDismissRequest = { cameraDenied = false },
            text = { Text(stringResource(R.string.conv_camera_denied)) },
            confirmButton = {
                TextButton(onClick = {
                    cameraDenied = false
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                }) { Text(stringResource(R.string.conv_camera_settings)) }
            },
            dismissButton = { TextButton(onClick = { cameraDenied = false; pickImage() }) { Text(stringResource(R.string.conv_camera_gallery)) } },
        )
    }
}

@Composable
fun ConversationScreen(
    ui: ConversationUi, text: String, sending: Boolean,
    onBack: () -> Unit, onText: (String) -> Unit, onSend: () -> Unit,
    onRetry: (Long) -> Unit, onDelete: (Long) -> Unit,
    sentEvents: kotlinx.coroutines.flow.Flow<Long> = kotlinx.coroutines.flow.emptyFlow(),
    onOpenGroupInfo: () -> Unit = {}, onMessageInfo: (Long) -> Unit = {},
    /** D149: a tap on a 1:1 chat's header opens the contact profile. */
    onOpenProfile: () -> Unit = {},
    photoActions: PhotoActions = PhotoActions(), snackbar: SnackbarHostState = remember { SnackbarHostState() },
    update: NewsUpdate = NewsUpdate(),
    /** Tap on a call line: call this contact back. */
    onCallBack: () -> Unit = {},
    /** Top-bar call button (1:1 chats only, [ConversationUi.canCall]). */
    onCall: () -> Unit = {},
    /** A tap on an `@username` mention in a message. */
    onUsername: (String) -> Unit = {},
    location: LocationActions = LocationActions(),
    /** D146: bell in the top bar. */
    onToggleMute: () -> Unit = {},
    files: FileActions = FileActions(),
    /** D149: «Показать в чате» — the local id to scroll to once (−1: none); [onFocusShown] after the scroll. */
    focus: Long = -1, onFocusShown: () -> Unit = {},
    /** D161: pin/unpin, the strip and the list. */
    pins: PinActions = PinActions(),
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val clipboard: ClipboardManager = LocalClipboardManager.current
    val reversed = remember(ui.items) { ui.items.asReversed() } // reverseLayout: index 0 is the newest, list starts at the bottom
    val atBottom by remember { derivedStateOf { listState.firstVisibleItemIndex <= 1 } }
    var newWhileAway by remember { mutableIntStateOf(0) }
    var lastSeenIncoming by remember { mutableStateOf(ui.lastIncomingId) }
    // F5: the message whose long-press menu is open; its row is highlighted until every dismiss path clears it
    var menuFor by remember { mutableStateOf<Long?>(null) }
    var confirmDelete by remember { mutableStateOf<MessageUi?>(null) }
    // survives rotation: the id, name and sender as primitives
    var riskyId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Long?>(null) }
    var riskyName by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var riskySender by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    // D161: the message whose «Закрепить» / «Открепить» dialog is open (survives rotation)
    var pinChoice by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Long?>(null) }
    var unpinChoice by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Long?>(null) }
    // D161: the focused message flashes briefly after the scroll (strip tap, «Показать в чате», the pins list)
    var highlight by remember { mutableStateOf(-1L) }
    LaunchedEffect(highlight) { if (highlight >= 0) { kotlinx.coroutines.delay(HIGHLIGHT_MS); highlight = -1L } }

    LaunchedEffect(ui.lastIncomingId) {
        if (ui.lastIncomingId != lastSeenIncoming) {
            // a pending focus wins over the jump to the newest message
            if (focus < 0) { if (!atBottom) newWhileAway++ else listState.animateScrollToItem(0) }
            lastSeenIncoming = ui.lastIncomingId
        }
    }
    LaunchedEffect(focus, reversed, ui.loaded) {
        if (focus < 0) return@LaunchedEffect
        val i = reversed.indexOfFirst { it is ConversationItem.Bubble && it.message.localId == focus }
        if (i >= 0) { listState.scrollToItem(i + 1); highlight = focus; onFocusShown() } // + 1: the bottom spacer item
        else if (ui.loaded) onFocusShown() // deleted meanwhile: drop it, so new messages scroll and count again
    }
    LaunchedEffect(atBottom) { if (atBottom) newWhileAway = 0 }
    LaunchedEffect(Unit) { sentEvents.collect { listState.scrollToItem(0) } }

    val copyLabel = stringResource(R.string.conv_copy)
    val deleteLabel = stringResource(R.string.conv_delete)
    val retryLabel = stringResource(R.string.conv_retry)
    val infoLabel = stringResource(R.string.conv_info)
    val saveLabel = stringResource(R.string.conv_photo_save)
    val saveDownloadsLabel = stringResource(R.string.file_save_downloads)
    val shareLabel = stringResource(R.string.file_share)
    val cancelFileLabel = stringResource(R.string.file_cancel)
    val language = LocalConfiguration.current.locales[0].language
    val pinLabel = stringResource(R.string.pin_action)
    val unpinLabel = stringResource(R.string.unpin_action)
    /** D161: «Закрепить» / «Открепить» of message [m], or null when it can't be pinned. Local pins need no dialog. */
    fun pinAction(m: MessageUi): Pair<String, () -> Unit>? {
        val pinned = ui.pins.firstOrNull { it.localId == m.localId }
        return when {
            pinned != null -> unpinLabel to {
                if (pinned.shared && ui.canSharePins) unpinChoice = m.localId else pins.onUnpin(m.localId, false)
            }
            m.pinnable && !m.system -> pinLabel to { if (ui.canSharePins) pinChoice = m.localId else pins.onPin(m.localId, false) }
            else -> null
        }
    }
    val highlightColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    // F5: the row whose menu is open, full width behind the bubble
    val menuRowColor = MaterialTheme.colorScheme.primary.copy(alpha = MENU_ROW_ALPHA)
    val res = LocalContext.current.resources

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            val title = if (ui.isNews) stringResource(R.string.news_title) else ui.title
            OtterTopBar(title, onBack = onBack, leading = {
                OtterAvatar(title, ui.seed, Dimens.avatarTopBar, family = ui.family, news = ui.isNews); Spacer(Modifier.width(Dimens.s12))
            }, onTitleClick = when { ui.isGroup -> onOpenGroupInfo; ui.isNews -> null; else -> onOpenProfile },
                onTitleClickLabel = if (!ui.isGroup && !ui.isNews) stringResource(R.string.conv_open_profile) else null,
                subtitle = if (ui.isGroup) pluralStringResource(R.plurals.conv_members, ui.memberCount, ui.memberCount) else null,
                actions = {
                    if (ui.loaded) { // a tap before the chat is read would flip a guessed flag
                        val bellLabel = stringResource(if (ui.muted) R.string.conv_unmute else R.string.conv_mute)
                        IconButton(onClick = onToggleMute) {
                            Icon(if (ui.muted) Icons.Outlined.NotificationsOff else Icons.Outlined.Notifications, bellLabel)
                        }
                    }
                    if (ui.canCall) IconButton(onClick = onCall) { Icon(Icons.Outlined.Call, stringResource(R.string.conv_call)) }
                })
        },
        bottomBar = {
            if (ui.canWrite) MessageComposer(text, sending, onText, onSend, Modifier.navigationBarsPadding().imePadding(),
                onPickPhoto = photoActions.onPick, onTakePhoto = photoActions.onCamera, onPickLocation = location.onPick,
                onPickFile = files.onPick)
            else if (ui.peerRemoved) PeerRemovedNotice(Modifier.navigationBarsPadding())
            else if (ui.peerRekeying) ComposerNotice(R.string.conv_peer_rekeying, Modifier.navigationBarsPadding())
            else if (!ui.isNews) NotMemberNotice(Modifier.navigationBarsPadding())
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
        // D161: pinned messages, right under the top bar
        PinStrip(ui.pins, pins.index, onTap = pins.onStripTap, onOpenList = pins.onOpenList)
        // D142: while an own live share runs in this chat
        if (ui.ownShares.isNotEmpty()) SharingStrip(onStop = location.onStopSharing, modifier = Modifier.fillMaxWidth())
        Box(Modifier.fillMaxWidth().weight(1f)) {
            if (ui.loaded && ui.items.isEmpty()) {
                OtterEmptyState(
                    title = stringResource(R.string.conv_empty_title), text = stringResource(R.string.conv_empty_text),
                    illustration = UiR.drawable.otter_empty_chat, illustrationMax = 160.dp,
                )
            }
            LazyColumn(state = listState, reverseLayout = true, modifier = Modifier.fillMaxSize()) {
                item { Spacer(Modifier.height(Dimens.s8)) }
                items(reversed, key = { it.key }) { item ->
                    val flash by androidx.compose.animation.animateColorAsState(
                        if (item is ConversationItem.Bubble && item.message.localId == highlight) highlightColor
                        else androidx.compose.ui.graphics.Color.Transparent, label = "highlight")
                    val menuOpen = item is ConversationItem.Bubble && item.message.localId == menuFor
                    Box(Modifier.fillMaxWidth().background(if (menuOpen) menuRowColor else flash)
                        .then(if (menuOpen) Modifier.semantics { selected = true } else Modifier)) {
                    when (item) {
                        is ConversationItem.DateChip -> DateChip(item.date)
                        is ConversationItem.Bubble -> if (item.message.pinLine != null) {
                            SystemEventChip(pinLineText(item.message.pinLine))
                        } else if (item.message.call != null) {
                            val c = item.message.call
                            CallLineChip(callLineText(res, c.outcome, c.durationS), item.message.outgoing,
                                missed = c.outcome == app.ottermsg.core.data.calls.CallOutcome.MISSED.code, onClick = onCallBack)
                        } else if (item.message.memberNote != null) {
                            SystemEventChip(stringResource(if (item.message.memberNote == "duplicate_invite") R.string.conv_member_duplicate
                                else R.string.conv_member_removed))
                        } else if (item.message.resetName != null) {
                            SystemEventChip(stringResource(R.string.conv_system_reset, item.message.resetName))
                        } else if (item.message.keyChangedName != null) {
                            SystemEventChip(stringResource(R.string.conv_system_key_changed, item.message.keyChangedName))
                        } else if (item.message.event != null) {
                            SystemEventChip(groupEventText(item.message.event, ui.me, ui::nameOf))
                        } else if (item.message.news != null) {
                            // News (D64): read-only; the only action is copying the text.
                            val m = item.message
                            val newsText = newsText(m, language)
                            val u = m.news.update.takeIf { m.news.hasUpdate() && it.versionCode > update.installedCode }
                            NewsBubble(m, newsText, item.firstInGroup,
                                slot = { if (u != null) UpdateRow(u.versionName, update.state) { update.onUpdate(u) } },
                                onLongPress = { menuFor = m.localId },
                                actions = buildList {
                                    add(CustomAccessibilityAction(copyLabel) { clipboard.setText(AnnotatedString(newsText)); true })
                                    pinAction(m)?.let { (label, act) -> add(CustomAccessibilityAction(label) { act(); true }) }
                                },
                                menu = {
                                    if (menuFor == m.localId) DisposableEffect(m.localId) { onDispose { if (menuFor == m.localId) menuFor = null } }
                                    AnchoredMenu(expanded = menuFor == m.localId, alignEnd = false,
                                        actions = buildList {
                                            add(MenuAction(copyLabel, Icons.Outlined.ContentCopy) { clipboard.setText(AnnotatedString(newsText)) })
                                            pinAction(m)?.let { (label, act) -> add(MenuAction(label, Icons.Outlined.PushPin, onClick = act)) }
                                        },
                                        onDismiss = { menuFor = null })
                                })
                        } else {
                            val m = item.message
                            val failed = m.outgoing && m.status == DeliveryStatus.FAILED
                            val photoReady = m.photo?.state == PhotoState.Ready
                            val canCopy = !m.system && m.text.isNotEmpty()
                            // D147: every FILE message is a file bubble, fed by its parts (collected only while started)
                            val file = if (m.file != null) androidx.compose.runtime.remember(m.localId) { files.observe(m.localId) }
                                .collectAsStateWithLifecycle(null).value else null
                            val fileReady = file?.state == FileState.READY
                            // D55: a restored file or photo has nothing to re-send
                            val canRetry = failed && file?.state != FileState.NOT_IN_BACKUP && m.photo?.state != PhotoState.NotInBackup
                            val openFile = {
                                if (file != null) {
                                    if (file.risky && !m.outgoing) { riskyName = file.name; riskySender = m.authorName; riskyId = m.localId }
                                    else files.onOpen(m.localId, file.name)
                                }
                            }
                            val retryFile = { if (m.outgoing) onRetry(m.localId) else files.onDownload(m.localId) }
                            MessageBubble(
                                m, item.firstInGroup,
                                onLongPress = { menuFor = m.localId },
                                file = file,
                                fileButtons = FileButtons(onDownload = { files.onDownload(m.localId) }, onCancel = { files.onCancel(m.localId) },
                                    onRetry = retryFile),
                                onTap = {
                                    when {
                                        failed -> menuFor = m.localId
                                        file != null -> when (fileTap(file.state)) {
                                            FileTap.OPEN -> openFile()
                                            FileTap.DOWNLOAD -> files.onDownload(m.localId)
                                            FileTap.CANCEL -> files.onCancel(m.localId)
                                            FileTap.RETRY -> retryFile()
                                            FileTap.NONE -> {}
                                        }
                                        m.location?.known == true -> location.onOpen(m.location.id)
                                        photoReady -> photoActions.onOpen(m.localId)
                                        m.photo?.state == PhotoState.Remote || m.photo?.state == PhotoState.Failed -> photoActions.onDownload(m.localId)
                                    }
                                },
                                onPhotoDownload = { photoActions.onDownload(m.localId) },
                                onUsername = onUsername,
                                actions = buildList {
                                    if (canRetry) add(CustomAccessibilityAction(retryLabel) { onRetry(m.localId); true })
                                    if (photoReady) add(CustomAccessibilityAction(saveLabel) { photoActions.onSave(m.localId); true })
                                    if (file?.state == FileState.MOVING) add(CustomAccessibilityAction(cancelFileLabel) { files.onCancel(m.localId); true })
                                    if (fileReady && file != null) {
                                        add(CustomAccessibilityAction(saveDownloadsLabel) { files.onSave(m.localId); true })
                                        add(CustomAccessibilityAction(shareLabel) { files.onShare(m.localId, file.name); true })
                                    }
                                    if (canCopy) add(CustomAccessibilityAction(copyLabel) { clipboard.setText(AnnotatedString(m.text)); true })
                                    pinAction(m)?.let { (label, act) -> add(CustomAccessibilityAction(label) { act(); true }) }
                                    if (ui.isGroup && m.outgoing) add(CustomAccessibilityAction(infoLabel) { onMessageInfo(m.localId); true })
                                    add(CustomAccessibilityAction(deleteLabel) { confirmDelete = m; true })
                                },
                                menu = {
                                    if (menuFor == m.localId) DisposableEffect(m.localId) { onDispose { if (menuFor == m.localId) menuFor = null } }
                                    AnchoredMenu(
                                        expanded = menuFor == m.localId, alignEnd = m.outgoing,
                                        actions = buildList {
                                            // F5: every row has an icon (D170); delete is the one destructive row
                                            if (canRetry) add(MenuAction(retryLabel, Icons.Outlined.Refresh) { onRetry(m.localId) })
                                            if (photoReady) add(MenuAction(saveLabel, Icons.Outlined.Download) { photoActions.onSave(m.localId) })
                                            if (fileReady && file != null) {
                                                add(MenuAction(saveDownloadsLabel, Icons.Outlined.Download) { files.onSave(m.localId) })
                                                add(MenuAction(shareLabel, Icons.Outlined.Share) { files.onShare(m.localId, file.name) })
                                            }
                                            if (canCopy) add(MenuAction(copyLabel, Icons.Outlined.ContentCopy) { clipboard.setText(AnnotatedString(m.text)) })
                                            pinAction(m)?.let { (label, act) -> add(MenuAction(label, Icons.Outlined.PushPin, onClick = act)) }
                                            if (ui.isGroup && m.outgoing) add(MenuAction(infoLabel, Icons.Outlined.Info) { onMessageInfo(m.localId) })
                                            add(MenuAction(deleteLabel, Icons.Outlined.Delete, destructive = true) { confirmDelete = m })
                                        },
                                        onDismiss = { menuFor = null },
                                    )
                                },
                            )
                        }
                    }
                    }
                }
            }
            if (!atBottom) {
                val jump = stringResource(R.string.conv_jump)
                SmallFloatingActionButton(
                    onClick = { scope.launch { listState.animateScrollToItem(0) } },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(Dimens.s16),
                ) {
                    BadgedBox(badge = { if (newWhileAway > 0) Badge { Text("$newWhileAway") } }) {
                        Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = jump)
                    }
                }
            }
        }
        }
    }

    pinChoice?.let { id ->
        PinChoiceDialog(peerName = if (ui.isGroup) null else ui.title, isGroup = ui.isGroup,
            onChoice = { shared -> pinChoice = null; pins.onPin(id, shared) }, onDismiss = { pinChoice = null })
    }
    unpinChoice?.let { id ->
        UnpinChoiceDialog(onChoice = { everyone -> unpinChoice = null; pins.onUnpin(id, everyone) }, onDismiss = { unpinChoice = null })
    }
    riskyId?.let { id ->
        RiskyFileDialog(riskySender, onOpen = { riskyId = null; files.onOpen(id, riskyName) }, onCancel = { riskyId = null })
    }
    confirmDelete?.let { m ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            text = { Text(stringResource(R.string.conv_delete_confirm)) },
            confirmButton = { TextButton(onClick = { confirmDelete = null; onDelete(m.localId) }) { Text(stringResource(R.string.conv_delete_ok)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.conv_cancel)) } },
        )
    }
}

/** D161: how long a focused message stays highlighted. */
private const val HIGHLIGHT_MS = 1_500L

/** F5 (D170): the long-pressed message's row while its menu is open — `primary` at 12 %. */
private const val MENU_ROW_ALPHA = 0.12f

/** Calm notice instead of the composer once we are no longer a member of the group. */
@Composable
fun NotMemberNotice(modifier: Modifier = Modifier) = ComposerNotice(R.string.conv_not_member, modifier)

/** Notice instead of the composer in a 1:1 chat with a removed member (D104). */
@Composable
fun PeerRemovedNotice(modifier: Modifier = Modifier) = ComposerNotice(R.string.conv_peer_removed, modifier)

@Composable
private fun ComposerNotice(@androidx.annotation.StringRes text: Int, modifier: Modifier) {
    Box(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(Dimens.screenGutter), contentAlignment = Alignment.Center) {
        Text(stringResource(text), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center)
    }
}

/** Display name (sanitized) and size of a picked document; («файл», -1) when the provider can't say (D147). */
internal fun pickedNameAndSize(context: android.content.Context, uri: Uri): Pair<String, Long> {
    val cols = arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE)
    val (name, size) = runCatching {
        context.contentResolver.query(uri, cols, null, null, null)?.use { c ->
            if (!c.moveToFirst()) null
            else (if (c.isNull(0)) null else c.getString(0)) to (if (c.isNull(1)) -1L else c.getLong(1))
        }
    }.getOrNull() ?: (null to -1L)
    return FileNames.sanitize(name ?: "") to size
}
