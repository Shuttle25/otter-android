package app.ottermsg.feature.media

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ottermsg.core.data.directory.FoundPerson
import app.ottermsg.core.data.directory.PersonFinder
import app.ottermsg.core.data.directory.UsernameLookup
import app.ottermsg.core.data.media.DownloadResult
import app.ottermsg.core.data.media.FileItem
import app.ottermsg.core.data.media.FileState
import app.ottermsg.core.data.media.FileStore
import app.ottermsg.core.data.media.FileUi
import app.ottermsg.core.data.media.LinkItem
import app.ottermsg.core.data.media.MediaItem
import app.ottermsg.core.data.media.PhotoStore
import app.ottermsg.core.data.media.PlaceItem
import app.ottermsg.core.data.media.SharedItem
import app.ottermsg.core.data.media.SharedMediaSource
import app.ottermsg.core.data.media.byMonth
import app.ottermsg.core.data.messaging.ConversationStore
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.entity.ContactEntity
import app.ottermsg.core.database.entity.ConversationEntity
import app.ottermsg.core.database.entity.LiveLocationEntity
import app.ottermsg.core.database.model.AttachmentState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

/** One month of a tab, newest first. */
@Immutable
data class Section<T>(val title: String, val items: List<T>)

/** [sender] null = «Вы»; [name] is an original photo's file name (for «Открыть в…»). */
@Immutable
data class PhotoCell(val item: MediaItem, val state: FileState, val sender: String?, val date: String, val name: String? = null)

@Immutable
data class FileRow(val item: FileItem, val file: FileUi?, val sender: String?, val date: String)

/** [domain]: the host of a URL (no `www.`), or the `@username` itself. */
@Immutable
data class LinkRow(val item: LinkItem, val domain: String, val sender: String?, val date: String)

enum class PlaceStatus { PIN, LIVE, ENDED }

/** [focus]: the hex message id the live map is focused on. */
@Immutable
data class PlaceRow(val item: PlaceItem, val coords: String, val sender: String?, val date: String, val status: PlaceStatus, val focus: String)

enum class MediaEvent { NoSpace }

/** D149: «Вложения» of one chat — tabs Фото · Файлы · Ссылки · Места (mockups 4–6). Reads only the phone's own data. */
@HiltViewModel
class SharedMediaViewModel @Inject constructor(
    private val store: ConversationStore, private val media: SharedMediaSource, private val photoStore: PhotoStore,
    private val fileStore: FileStore, savedState: SavedStateHandle,
    private val people: PersonFinder = PersonFinder.NONE,
) : ViewModel() {
    val cid: Long = checkNotNull(savedState.get<Long>(ContactProfileViewModel.ARG_CID)) { "conversation id missing" }
    val startTab: MediaTab = MediaTab.of(savedState.get<String>(MediaRoutes.ARG_TAB))
    var zone: ZoneId = ZoneId.systemDefault()
    var locale: Locale = Locale.getDefault()
    var now: () -> Long = System::currentTimeMillis

    val title: StateFlow<String> = store.observeConversation(cid).map { it?.title.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    /** Sender names: null for own items, the contact's name, else the 1:1 chat's title. */
    private class Names(conv: ConversationEntity?, contacts: List<ContactEntity>) {
        private val byId = contacts.associate { it.userId.hex() to it.displayName }
        private val fallback = if (conv?.groupId == null) conv?.title else null
        fun of(item: SharedItem): String? = if (item.outgoing) null else byId[item.senderId.hex()] ?: fallback ?: "?"
    }

    private val names: Flow<Names> = combine(store.observeConversation(cid), store.observeContacts()) { c, cs -> Names(c, cs) }

    private fun date(ms: Long): String = DateTimeFormatter.ofPattern("d MMM", locale).format(Instant.ofEpochMilli(ms).atZone(zone))

    private fun <T : SharedItem, R> sections(items: List<T>, row: (T) -> R): List<Section<R>> =
        byMonth(items, zone, locale).map { s -> Section(s.title, s.items.map(row)) }

    /** Each listed file's details (name, state, thumbnail), keyed by local id. */
    private fun details(ids: List<Long>): Flow<Map<Long, FileUi?>> =
        if (ids.isEmpty()) flowOf(emptyMap()) else combine(ids.map { id -> fileStore.observeFile(id).map { id to it } }) { it.toMap() }

    @OptIn(ExperimentalCoroutinesApi::class)
    val photos: StateFlow<List<Section<PhotoCell>>?> = media.observePhotos(cid).flatMapLatest { items ->
        val originals = items.filter { it.kind == MediaItem.Kind.ORIGINAL }.map { it.localId }
        combine(photoStore.observe(cid), details(originals), names) { atts, files, n ->
            sections(items) { item ->
                if (item.kind == MediaItem.Kind.PHOTO) PhotoCell(item, photoState(atts[item.localId]), n.of(item), date(item.sentMs))
                else files[item.localId].let { f -> PhotoCell(item, f?.state ?: FileState.INVALID, n.of(item), date(item.sentMs), f?.name) }
            }
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _query = MutableStateFlow("")
    /** «Поиск по названию» on the Files tab (local only). */
    val query: StateFlow<String> = _query
    fun onQuery(q: String) { _query.value = q }

    @OptIn(ExperimentalCoroutinesApi::class)
    val files: StateFlow<List<Section<FileRow>>?> = media.observeFiles(cid).flatMapLatest { items ->
        combine(details(items.map { it.localId }), names, _query) { files, n, q ->
            val needle = q.trim()
            val shown = if (needle.isEmpty()) items else items.filter { files[it.localId]?.name?.contains(needle, ignoreCase = true) == true }
            sections(shown) { FileRow(it, files[it.localId], n.of(it), date(it.sentMs)) }
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val links: StateFlow<List<Section<LinkRow>>?> = combine(media.observeLinks(cid), names) { items, n ->
        sections(items) { LinkRow(it, it.url?.let(::domainOf) ?: it.text, n.of(it), date(it.sentMs)) }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Live share rows with the time they were read at; re-read every [LIVE_TICK_MS] while any is still live (as the chat). */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val live: Flow<Pair<Map<String, LiveLocationEntity>, Long>> = store.observeLiveLocations(cid).flatMapLatest { rows ->
        val byId = rows.associateBy { it.messageId.hex() }
        flow {
            while (true) {
                val t = now()
                emit(byId to t)
                if (rows.none { ticking(it, t) }) break
                delay(LIVE_TICK_MS)
            }
        }
    }

    /** Rows are built off Main; only the live/ended label follows the ticker. */
    val places: StateFlow<List<Section<PlaceRow>>?> = combine(
        combine(media.observePlaces(cid), names) { items, n ->
            sections(items) { p -> PlaceRow(p, coords(p.latE7, p.lonE7), n.of(p), date(p.sentMs), PlaceStatus.PIN, p.messageId.hex()) }
        }.flowOn(Dispatchers.Default),
        live,
    ) { sections, (rows, t) ->
        sections.map { s ->
            s.copy(items = s.items.map { r ->
                r.copy(status = when {
                    !r.item.live -> PlaceStatus.PIN
                    rows[r.focus]?.let { ticking(it, t) } == true -> PlaceStatus.LIVE
                    else -> PlaceStatus.ENDED
                })
            })
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** A tile's thumbnail, decoded on [Dispatchers.Default]: compressed photos from [PhotoStore.thumb], originals from their file. */
    suspend fun thumb(item: MediaItem): ImageBitmap? = withContext(Dispatchers.Default) {
        if (item.kind == MediaItem.Kind.PHOTO) photoStore.thumb(item.localId)?.asImageBitmap()
        else fileStore.observeFile(item.localId).first()?.thumb?.let(::decodeThumb)
    }

    private val _events = MutableSharedFlow<MediaEvent>(extraBufferCapacity = 2)
    val events: SharedFlow<MediaEvent> = _events

    fun downloadPhoto(localId: Long) = viewModelScope.launch { photoStore.download(localId) }
    fun downloadFile(localId: Long) = viewModelScope.launch {
        if (fileStore.downloadFile(localId) == DownloadResult.NoSpace) _events.tryEmit(MediaEvent.NoSpace)
    }
    fun cancelFile(localId: Long) = viewModelScope.launch { fileStore.cancel(localId) }
    /** «Повторить»: an own file is sent again, a received one downloaded again (as the bubble). */
    fun retryFile(localId: Long, outgoing: Boolean) { if (outgoing) viewModelScope.launch { store.retry(localId) } else downloadFile(localId) }
    suspend fun contentUri(localId: Long) = fileStore.contentUri(localId)

    // ---- `@username` (M9.5, D137): the exact lookup, then the person card ----
    private val _person = MutableStateFlow<FoundPerson?>(null)
    val person: StateFlow<FoundPerson?> = _person
    private val _lookupFailed = MutableSharedFlow<UsernameLookup.Result>(extraBufferCapacity = 1)
    val lookupFailed: SharedFlow<UsernameLookup.Result> = _lookupFailed
    private var looking = false

    fun openUsername(mention: String) {
        if (looking) return
        looking = true
        viewModelScope.launch {
            try {
                val (found, r) = people.find(mention)
                if (found != null) _person.value = found else _lookupFailed.tryEmit(r)
            } finally { looking = false }
        }
    }

    fun dismissPerson() { _person.value = null }

    /** «Написать» / «Открыть чат» on the card. */
    fun writeTo(userId: ByteArray, onOpen: (Long) -> Unit) {
        _person.value = null
        viewModelScope.launch { onOpen(people.chatWith(userId)) }
    }

    companion object {
        /** As the chat's live lines (ConversationViewModel.LIVE_TICK_MS). */
        const val LIVE_TICK_MS = 30_000L
    }
}

/** A share still moving (M11, D140). */
private fun ticking(row: LiveLocationEntity, now: Long) = !row.stopped && row.liveUntilMs > now

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

/** A compressed photo's tile state from its attachment row (an own photo is on the phone while it uploads). */
internal fun photoState(a: AttachmentEntity?): FileState = when (a?.state) {
    null -> FileState.GONE
    AttachmentState.REMOTE -> FileState.REMOTE
    AttachmentState.QUEUED -> FileState.MOVING
    AttachmentState.FAILED, AttachmentState.UPLOAD_FAILED, AttachmentState.UPLOAD_QUOTA -> FileState.FAILED // the tile retries as the bubble
    AttachmentState.GONE -> FileState.GONE
    AttachmentState.NOT_IN_BACKUP -> FileState.NOT_IN_BACKUP
    else -> FileState.READY
}

/** «55.75580, 37.61730». */
internal fun coords(latE7: Int, lonE7: Int): String = String.format(Locale.US, "%.5f, %.5f", latE7 / 1e7, lonE7 / 1e7)

/** `https://www.Example.org:8080/a` → `example.org`. */
internal fun domainOf(url: String): String =
    url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
        .substringBefore(':').lowercase(Locale.ROOT).removePrefix("www.")
