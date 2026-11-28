package app.ottermsg.feature.media

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ottermsg.core.data.calls.CallNotice
import app.ottermsg.core.data.calls.CallStarter
import app.ottermsg.core.data.calls.CallState
import app.ottermsg.core.data.calls.Peer
import app.ottermsg.core.data.media.FileStore
import app.ottermsg.core.data.media.MediaItem
import app.ottermsg.core.data.media.PhotoStore
import app.ottermsg.core.data.media.SharedCounts
import app.ottermsg.core.data.media.SharedMediaSource
import app.ottermsg.core.data.messaging.ConversationStore
import app.ottermsg.core.database.entity.ConversationType
import app.ottermsg.core.ui.components.MediaPreview
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject

data class ContactProfileUi(
    val loaded: Boolean = false, val name: String = "", val username: String = "", val seed: ByteArray = ByteArray(0),
    /** 1:1 chat with a contact that is not removed or re-keying (D80, D104, D111): «Позвонить». */
    val canCall: Boolean = false,
    val muted: Boolean = false,
    val counts: SharedCounts = SharedCounts(0, 0, 0, 0),
)

/** D149: «Профиль» of a 1:1 chat's contact (mockup 3). */
@HiltViewModel
class ContactProfileViewModel @Inject constructor(
    private val store: ConversationStore, private val media: SharedMediaSource, private val photos: PhotoStore,
    private val files: FileStore, savedState: SavedStateHandle,
    private val calls: CallStarter = CallStarter.NONE,
) : ViewModel() {
    val cid: Long = checkNotNull(savedState.get<Long>(ARG_CID)) { "conversation id missing" }

    val ui: StateFlow<ContactProfileUi> = combine(
        store.observeConversation(cid), store.observeContacts(), store.observeRevokedIds(), media.observeCounts(cid),
    ) { conv, contacts, revoked, counts ->
        val peer = conv?.peerUserId
        val contact = peer?.let { p -> contacts.firstOrNull { it.userId.contentEquals(p) } }
        val direct = conv != null && conv.groupId == null && conv.type != ConversationType.NEWS && peer != null
        ContactProfileUi(
            loaded = conv != null, name = contact?.displayName ?: conv?.title.orEmpty(), username = contact?.username.orEmpty(),
            seed = peer ?: ByteArray(0), canCall = direct && peer!!.hex() !in revoked, muted = conv?.muted == true, counts = counts,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ContactProfileUi())

    /** The 4 newest previews: compressed photos from [PhotoStore.thumb], originals and files from [FileStore.observeFile]. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val previews: StateFlow<List<MediaPreview>> = media.observeRecent(cid, PREVIEWS).flatMapLatest { items ->
        if (items.isEmpty()) return@flatMapLatest flowOf(emptyList())
        combine(items.map { item ->
            if (item is MediaItem && item.kind == MediaItem.Kind.PHOTO) {
                flow { emit(MediaPreview(item.localId, photos.thumb(item.localId)?.asImageBitmap())) }
            } else {
                files.observeFile(item.localId).map { f ->
                    MediaPreview(item.localId, f?.thumb?.let(::decode), file = item !is MediaItem)
                }
            }
        }) { it.toList() }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val muteLock = Mutex()
    private val _muteEvents = MutableSharedFlow<Boolean>(extraBufferCapacity = 4)
    /** The new mute state after a tap (snackbar, as in the chat). */
    val muteEvents: SharedFlow<Boolean> = _muteEvents

    /** Taps are served one at a time, each from the stored flag after the previous write (as the chat's bell, D146). */
    fun toggleMute() {
        viewModelScope.launch {
            muteLock.withLock {
                val muted = store.observeConversation(cid).first()?.muted != true
                store.setMuted(cid, muted); _muteEvents.tryEmit(muted)
            }
        }
    }

    private val _callWarning = MutableStateFlow(false)
    /** The contact may not hear the call (no push): «Позвонить» / «Отмена» before dialing. */
    val callWarning: StateFlow<Boolean> = _callWarning
    private val _callStarted = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** A call was dialed (or one is in progress): the app opens the call screen. */
    val callStarted: SharedFlow<Unit> = _callStarted
    val callNotices: SharedFlow<CallNotice> = calls.notices
    private var preparing = false

    /** After the microphone permission: as the chat's call button (D80). */
    fun prepareCall() {
        if (!ui.value.canCall || preparing) return
        preparing = true
        viewModelScope.launch {
            try {
                if (calls.state.value != CallState.Idle) { _callStarted.tryEmit(Unit); return@launch }
                if (calls.peerHasPush(ui.value.seed)) dial() else _callWarning.value = true
            } finally {
                preparing = false
            }
        }
    }

    fun confirmCall() { if (_callWarning.value) { _callWarning.value = false; dial() } }
    fun dismissCallWarning() { _callWarning.value = false }

    private fun dial() {
        val u = ui.value
        calls.dial(Peer.of(u.seed, u.name))
        _callStarted.tryEmit(Unit)
    }

    companion object {
        const val ARG_CID = "cid"
        const val PREVIEWS = 4
    }
}

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

private fun decode(b: ByteArray) = runCatching { BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() }.getOrNull()

