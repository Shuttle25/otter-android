package app.ottermsg.feature.media

import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ottermsg.core.data.directory.UsernameLookup
import app.ottermsg.core.data.media.FileKind
import app.ottermsg.core.data.media.FileNames
import app.ottermsg.core.data.media.FileState
import app.ottermsg.core.data.media.MediaItem
import app.ottermsg.core.ui.components.OtterEmptyState
import app.ottermsg.core.ui.components.OtterTopBar
import app.ottermsg.core.ui.components.PersonCard
import app.ottermsg.core.ui.theme.Dimens
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.PHOTO_SCRIM_ALPHA
import kotlinx.coroutines.launch
import app.ottermsg.core.ui.R as UiR

/** Loads a tile's thumbnail off the main thread (the view model; a fake in tests). */
fun interface ThumbLoader { suspend fun load(item: MediaItem): ImageBitmap? }

/** What a tap does on the media tabs; files and original photos behave as their chat bubble (D147). */
class SharedMediaActions(
    val onQuery: (String) -> Unit = {},
    val onOpenPhoto: (Long) -> Unit = {}, val onDownloadPhoto: (Long) -> Unit = {},
    val onOpenFile: (Long, String) -> Unit = { _, _ -> }, val onDownloadFile: (Long) -> Unit = {},
    val onCancelFile: (Long) -> Unit = {}, val onRetryFile: (Long, Boolean) -> Unit = { _, _ -> },
    val onOpenUrl: (String) -> Unit = {}, val onUsername: (String) -> Unit = {},
    /** The hex message id the live map is focused on. */
    val onOpenPlace: (String) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedMediaRoute(
    onBack: () -> Unit, onOpenPhoto: (Long) -> Unit, onOpenPlace: (String) -> Unit, onOpenConversation: (Long) -> Unit = {},
    vm: SharedMediaViewModel = hiltViewModel(),
) {
    val title by vm.title.collectAsStateWithLifecycle()
    val photos by vm.photos.collectAsStateWithLifecycle()
    val files by vm.files.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val links by vm.links.collectAsStateWithLifecycle()
    val places by vm.places.collectAsStateWithLifecycle()
    val person by vm.person.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val noSpace = stringResource(R.string.media_no_space)
    val unreadable = stringResource(R.string.media_unreadable)
    val openWith = stringResource(R.string.media_open_with)
    val noApp = stringResource(R.string.media_no_app)
    val noBrowser = stringResource(R.string.media_no_browser)
    LaunchedEffect(Unit) { vm.events.collect { if (it == MediaEvent.NoSpace) snackbar.showSnackbar(noSpace) } }
    LaunchedEffect(Unit) { vm.lookupFailed.collect { r -> lookupMessage(r)?.let { snackbar.showSnackbar(context.getString(it)) } } }
    val actions = SharedMediaActions(
        onQuery = vm::onQuery,
        onOpenPhoto = onOpenPhoto, onDownloadPhoto = { vm.downloadPhoto(it) },
        onOpenFile = { id, name ->
            scope.launch {
                val uri = vm.contentUri(id) ?: run { snackbar.showSnackbar(unreadable); return@launch }
                if (!viewFile(context, uri, name, openWith)) snackbar.showSnackbar(noApp)
            }
        },
        onDownloadFile = { vm.downloadFile(it) }, onCancelFile = { vm.cancelFile(it) }, onRetryFile = vm::retryFile,
        onOpenUrl = { url ->
            // only http(s) links are ever opened
            browsableUri(url)?.let { uri ->
                val view = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
                if (runCatching { context.startActivity(view) }.isFailure) scope.launch { snackbar.showSnackbar(noBrowser) }
            }
        },
        onUsername = vm::openUsername, onOpenPlace = onOpenPlace,
    )
    SharedMediaScreen(title, vm.startTab, photos, files, query, links, places, onBack, actions, thumbs = ThumbLoader(vm::thumb), snackbar = snackbar)
    person?.let { p ->
        ModalBottomSheet(onDismissRequest = vm::dismissPerson) {
            PersonCard(p.contact.displayName, p.contact.username, p.contact.userId, p.hasChat,
                onWrite = { vm.writeTo(p.contact.userId, onOpenConversation) })
        }
    }
}

/** D149 (mockups 4–6): «Вложения» with the chat's name; each tab keeps its own scroll while the screen lives. */
@Composable
fun SharedMediaScreen(
    title: String, startTab: MediaTab,
    photos: List<Section<PhotoCell>>?, files: List<Section<FileRow>>?, query: String,
    links: List<Section<LinkRow>>?, places: List<Section<PlaceRow>>?,
    onBack: () -> Unit, actions: SharedMediaActions = SharedMediaActions(), thumbs: ThumbLoader = ThumbLoader { null },
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
) {
    var tab by rememberSaveable { mutableStateOf(startTab) }
    val photoGrid = rememberLazyGridState()
    val fileList = rememberLazyListState()
    val linkList = rememberLazyListState()
    val placeList = rememberLazyListState()
    // survives rotation: the id, name and sender as primitives
    var riskyId by rememberSaveable { mutableStateOf<Long?>(null) }
    var riskyName by rememberSaveable { mutableStateOf("") }
    var riskySender by rememberSaveable { mutableStateOf("") }
    val you = stringResource(R.string.media_you)

    /** The bubble's tap: open (a risky received file asks first), download, cancel or retry. */
    fun tapFile(id: Long, name: String?, state: FileState?, risky: Boolean, outgoing: Boolean, sender: String?) {
        when (fileTap(state)) {
            FileTap.OPEN -> if (name != null) {
                if (risky && !outgoing) { riskyName = name; riskySender = sender ?: you; riskyId = id } else actions.onOpenFile(id, name)
            }
            FileTap.DOWNLOAD -> actions.onDownloadFile(id)
            FileTap.CANCEL -> actions.onCancelFile(id)
            FileTap.RETRY -> actions.onRetryFile(id, outgoing)
            FileTap.NONE -> {}
        }
    }

    Scaffold(containerColor = MaterialTheme.colorScheme.background, snackbarHost = { SnackbarHost(snackbar) },
        topBar = { OtterTopBar(stringResource(R.string.media_title), onBack = onBack, subtitle = title.ifEmpty { null }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            PrimaryTabRow(selectedTabIndex = tab.ordinal, containerColor = MaterialTheme.colorScheme.background) {
                for (t in MediaTab.entries) {
                    Tab(selected = tab == t, onClick = { tab = t },
                        text = { Text(stringResource(t.label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        selectedContentColor = MaterialTheme.colorScheme.primary,
                        unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            when (tab) {
                MediaTab.PHOTOS -> PhotosTab(photos, photoGrid, thumbs) { c ->
                    if (c.item.kind == MediaItem.Kind.PHOTO) when (c.state) {
                        FileState.READY -> actions.onOpenPhoto(c.item.localId)
                        FileState.REMOTE -> actions.onDownloadPhoto(c.item.localId)
                        // as the bubble: an own photo is sent again, a received one downloaded again
                        FileState.FAILED -> if (c.item.outgoing) actions.onRetryFile(c.item.localId, true)
                            else actions.onDownloadPhoto(c.item.localId)
                        else -> {}
                    } else tapFile(c.item.localId, c.name, c.state, risky = false, c.item.outgoing, c.sender)
                }
                MediaTab.FILES -> FilesTab(files, query, fileList, actions.onQuery) { r ->
                    tapFile(r.item.localId, r.file?.name, r.file?.state, r.file?.risky == true, r.item.outgoing, r.sender)
                }
                MediaTab.LINKS -> RowsTab(links, linkList, R.string.media_empty_links, Icons.Outlined.Link, key = { i, r -> "l${r.item.localId}:$i" }) { r ->
                    LinkRowView(r) {
                        val url = r.item.url
                        if (url != null) actions.onOpenUrl(url) else r.item.username?.let(actions.onUsername)
                    }
                }
                MediaTab.PLACES -> RowsTab(places, placeList, R.string.media_empty_places, Icons.Outlined.Place, key = { _, r -> r.item.localId }) { r -> PlaceRowView(r) { actions.onOpenPlace(r.focus) } }
            }
        }
    }
    riskyId?.let { id ->
        RiskyFileDialog(riskySender, onOpen = { riskyId = null; actions.onOpenFile(id, riskyName) }, onCancel = { riskyId = null })
    }
}

private val MediaTab.label get() = when (this) {
    MediaTab.PHOTOS -> R.string.media_tab_photos
    MediaTab.FILES -> R.string.media_tab_files
    MediaTab.LINKS -> R.string.media_tab_links
    MediaTab.PLACES -> R.string.media_tab_places
}

@Composable
private fun MonthHeader(title: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(start = Dimens.screenGutter, end = Dimens.screenGutter, top = Dimens.s16, bottom = Dimens.s8)
            .semantics { heading() })
}

@Composable
private fun Empty(text: Int, icon: ImageVector) = OtterEmptyState(stringResource(text), Modifier.fillMaxSize(), icon = icon)

private val TILE_GAP = 2.dp

/** 3 columns with full-width month headers (mockup 4). */
@Composable
private fun PhotosTab(sections: List<Section<PhotoCell>>?, state: LazyGridState, thumbs: ThumbLoader, onTap: (PhotoCell) -> Unit) {
    if (sections == null) return
    if (sections.isEmpty()) { Empty(R.string.media_empty_photos, Icons.Outlined.PhotoLibrary); return }
    LazyVerticalGrid(GridCells.Fixed(3), state = state, modifier = Modifier.fillMaxSize().testTag("media_photos"),
        horizontalArrangement = Arrangement.spacedBy(TILE_GAP), verticalArrangement = Arrangement.spacedBy(TILE_GAP),
        contentPadding = PaddingValues(bottom = Dimens.s16)) {
        for (s in sections) {
            item(key = "h" + s.title, span = { GridItemSpan(maxLineSpan) }, contentType = "header") { MonthHeader(s.title) }
            items(s.items, key = { it.item.localId }, contentType = { "tile" }) { c -> PhotoTile(c, thumbs) { onTap(c) } }
        }
    }
}

@Composable
private fun PhotoTile(c: PhotoCell, thumbs: ThumbLoader, onClick: () -> Unit) {
    val image by produceState<ImageBitmap?>(null, c.item.localId, c.state) { value = thumbs.load(c.item) }
    val scrim = Color.Black.copy(alpha = PHOTO_SCRIM_ALPHA)
    val label = listOf(stringResource(R.string.media_photo), c.date, c.sender ?: stringResource(R.string.media_you)).joinToString(", ")
    Box(Modifier.aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceVariant).testTag("photo_${c.item.localId}")
        .clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label }) {
        image?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            ?: Icon(Icons.Outlined.Image, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.Center))
        if (c.item.kind == MediaItem.Kind.ORIGINAL) {
            Text(stringResource(R.string.media_original), style = MaterialTheme.typography.labelSmall, color = Color.White,
                modifier = Modifier.align(Alignment.TopStart).padding(Dimens.s4).background(scrim, RoundedCornerShape(Dimens.s4))
                    .padding(horizontal = Dimens.s4, vertical = 1.dp))
        }
        when (c.state) {
            FileState.REMOTE, FileState.FAILED -> Box(Modifier.align(Alignment.Center).size(40.dp).clip(CircleShape).background(scrim),
                contentAlignment = Alignment.Center) {
                Icon(if (c.state == FileState.REMOTE) Icons.Outlined.Download else Icons.Outlined.Refresh, tint = Color.White,
                    contentDescription = stringResource(if (c.state == FileState.REMOTE) R.string.media_download else R.string.media_retry))
            }
            FileState.MOVING -> Box(Modifier.align(Alignment.Center).size(40.dp).clip(CircleShape).background(scrim), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(28.dp))
            }
            FileState.NOT_IN_BACKUP -> Text(stringResource(R.string.media_not_in_backup), style = MaterialTheme.typography.labelSmall,
                color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().background(scrim).padding(horizontal = Dimens.s4, vertical = 2.dp))
            else -> {}
        }
    }
}

/** «Поиск по названию» and the file rows (mockup 5). */
@Composable
private fun FilesTab(sections: List<Section<FileRow>>?, query: String, state: LazyListState, onQuery: (String) -> Unit, onTap: (FileRow) -> Unit) {
    if (sections == null) return
    if (sections.isEmpty() && query.isEmpty()) { Empty(R.string.media_empty_files, Icons.Outlined.Description); return }
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = Dimens.s16)) {
        item(key = "search") {
            OutlinedTextField(query, onQuery, singleLine = true, label = { Text(stringResource(R.string.media_search)) },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.screenGutter, vertical = Dimens.s8))
        }
        if (sections.isEmpty()) item(key = "none") {
            Text(stringResource(R.string.media_search_none), style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(Dimens.screenGutter))
        }
        sections(sections, key = { _, r -> r.item.localId }) { r -> FileRowView(r) { onTap(r) } }
    }
}

/** Month headers and rows; [key] gets the row's index in its section (a message may hold several links). */
private fun <T> LazyListScope.sections(sections: List<Section<T>>, key: (Int, T) -> Any, row: @Composable (T) -> Unit) {
    for (s in sections) {
        item(key = "h" + s.title, contentType = "header") { MonthHeader(s.title) }
        itemsIndexed(s.items, key = key, contentType = { _, _ -> "row" }) { _, r -> row(r) }
    }
}

@Composable
private fun <T> RowsTab(sections: List<Section<T>>?, state: LazyListState, empty: Int, emptyIcon: ImageVector, key: (Int, T) -> Any, row: @Composable (T) -> Unit) {
    if (sections == null) return
    if (sections.isEmpty()) { Empty(empty, emptyIcon); return }
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = Dimens.s16)) { sections(sections, key, row) }
}

private val ROW_TILE = 44.dp

/** The leading square of a row: kind icon, amber for risky files. */
@Composable
private fun RowTile(icon: ImageVector, warning: Boolean = false) {
    val extra = OtterTheme.extraColors
    Box(Modifier.size(ROW_TILE).clip(RoundedCornerShape(Dimens.s12))
        .background(if (warning) extra.warningContainer else MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = if (warning) extra.warning else MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun ListRow(onClick: () -> Unit, leading: @Composable () -> Unit, trailing: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = Dimens.settingsRowWithCaptionMin).clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = Dimens.screenGutter, vertical = Dimens.s8), verticalAlignment = Alignment.CenterVertically) {
        leading()
        Spacer(Modifier.width(Dimens.s12))
        Column(Modifier.weight(1f)) { content() }
        Spacer(Modifier.width(Dimens.s8))
        trailing()
    }
}

@Composable
private fun Meta(text: String, maxLines: Int = 1) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = maxLines,
        overflow = TextOverflow.Ellipsis)

@Composable
private fun FileRowView(r: FileRow, onClick: () -> Unit) {
    val f = r.file
    val sender = r.sender ?: stringResource(R.string.media_you)
    ListRow(onClick, leading = { RowTile(fileKindIcon(f?.kind ?: FileKind.OTHER), warning = f?.risky == true) },
        trailing = { FileTrailing(f?.state, f?.progress ?: 0f) }) {
        Text(f?.name.orEmpty(), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis)
        Meta(stringResource(R.string.media_file_meta, FileNames.humanSize(f?.size ?: 0), r.date, sender), maxLines = 2)
        if (f?.risky == true) Text(stringResource(R.string.media_risky_line), style = MaterialTheme.typography.bodySmall,
            color = OtterTheme.extraColors.warning)
        if (f?.quota == true) Text(stringResource(R.string.media_file_quota), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error)
    }
}

/** Download mark / «35 %» / ✓ / «Недоступен» (mockup 5). */
@Composable
private fun FileTrailing(state: FileState?, progress: Float) {
    val cs = MaterialTheme.colorScheme
    when (state) {
        FileState.REMOTE -> Icon(Icons.Outlined.Download, contentDescription = stringResource(R.string.media_download), tint = cs.primary)
        FileState.MOVING -> Text(stringResource(R.string.media_percent, (progress.coerceIn(0f, 1f) * 100).toInt()),
            style = MaterialTheme.typography.labelLarge, color = cs.primary)
        FileState.READY -> Icon(Icons.Outlined.Check, contentDescription = stringResource(R.string.media_downloaded), tint = cs.primary)
        FileState.FAILED -> Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.media_retry), tint = cs.primary)
        FileState.GONE, FileState.NOT_IN_BACKUP, FileState.INVALID ->
            Text(stringResource(R.string.media_unavailable), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
        null -> {}
    }
}

/** Domain, the link, «snippet» and «sender · date»; nothing is fetched (mockup 6). */
@Composable
private fun LinkRowView(r: LinkRow, onClick: () -> Unit) {
    val sender = r.sender ?: stringResource(R.string.media_you)
    ListRow(onClick, leading = { RowTile(if (r.item.url != null) Icons.Outlined.Link else Icons.Outlined.AlternateEmail) }) {
        Text(r.domain, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (r.item.url != null) Text(r.item.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        val snippet = r.item.snippet.trim()
        if (snippet.isNotEmpty() && snippet != r.item.text) Text(stringResource(R.string.media_snippet, snippet),
            style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Meta(stringResource(R.string.media_meta, sender, r.date))
    }
}

/** Coordinates, «sender · date» and the pin / live / ended label under them (never squeezing the numbers); no map tiles. */
@Composable
private fun PlaceRowView(r: PlaceRow, onClick: () -> Unit) {
    val sender = r.sender ?: stringResource(R.string.media_you)
    val cs = MaterialTheme.colorScheme
    val live = r.status == PlaceStatus.LIVE
    ListRow(onClick, leading = { RowTile(Icons.Outlined.Place) }) {
        Text(r.coords, style = MaterialTheme.typography.titleMedium, maxLines = 1)
        Meta(stringResource(R.string.media_meta, sender, r.date))
        Text(stringResource(when (r.status) {
            PlaceStatus.PIN -> R.string.media_place_pin
            PlaceStatus.LIVE -> R.string.media_place_live
            PlaceStatus.ENDED -> R.string.media_place_ended
        }), style = MaterialTheme.typography.labelMedium, color = if (live) cs.onPrimaryContainer else cs.onSurfaceVariant,
            modifier = Modifier.padding(top = Dimens.s4).background(if (live) cs.primaryContainer else cs.surfaceVariant, RoundedCornerShape(Dimens.s8))
                .padding(horizontal = Dimens.s8, vertical = 2.dp))
    }
}

/** M9.5 snackbars for a mention that found nobody. */
private fun lookupMessage(r: UsernameLookup.Result): Int? = when (r) {
    UsernameLookup.Result.NotFound -> UiR.string.ui_lookup_not_found
    UsernameLookup.Result.Limited -> UiR.string.ui_lookup_limited
    UsernameLookup.Result.OldNode -> UiR.string.ui_lookup_old_node
    UsernameLookup.Result.Offline -> UiR.string.ui_lookup_offline
    UsernameLookup.Result.Self -> UiR.string.ui_lookup_self
    is UsernameLookup.Result.Found -> null
}
