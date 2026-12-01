package app.ottermsg.feature.chats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ottermsg.core.data.directory.ContactRepository
import app.ottermsg.core.data.directory.DirectorySync
import app.ottermsg.core.ui.components.parseGroupEvent
import app.ottermsg.feature.chats.Names.Companion.hex
import app.ottermsg.proto.v1.GroupEvent
import app.ottermsg.core.data.messaging.MessageRepository
import app.ottermsg.core.data.sync.SyncEngine
import app.ottermsg.core.data.news.NewsText
import app.ottermsg.core.database.entity.ConversationType
import app.ottermsg.core.database.model.ConversationSummary
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.network.ConnectionState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

data class ChatRow(
    val id: Long, val title: String,
    /** Stable id for the avatar colour (peer user id). */
    val seed: ByteArray,
    /** Preview text, or null for an empty conversation. */
    val preview: String?,
    val previewIsSystem: Boolean, val outgoing: Boolean, val status: Int?,
    val time: String, val unread: Int,
    val isGroup: Boolean = false, val family: Boolean = false,
    /** Incoming group text: the author's name ("Имя: текст"). */
    val authorName: String? = null,
    /** Last item is a group system event (rendered as short text). */
    val event: GroupEvent? = null,
    /** Last message is a photo: «Фото» / «Фото: подпись». */
    val photo: Boolean = false,
    /** Last item: this contact restored their account (D53). */
    val resetBy: String? = null,
    /** Last item: this contact's account was re-keyed after a lost phone (D111). */
    val keyChangedBy: String? = null,
    /** The «Новости Выдры» chat (D64): localized title and the otter avatar in the UI. */
    val news: Boolean = false,
    /** Last item is a call line (D80): CallOutcome.code and duration; the preview is its text. */
    val callOutcome: Int? = null, val callDurationS: Long = 0,
    /** Last message is a location (D140): «📍 Местоположение» / «📍 Трансляция местоположения», never its coordinates. */
    val location: LocationPreview? = null,
    /** D146: muted on this phone: 🔕 after the title, grey unread badge. */
    val muted: Boolean = false,
    /** Last message is a file (D147): «📎 Файл» / «📎 подпись»; the preview is its caption. */
    val file: Boolean = false,
)

enum class LocationPreview { PIN, LIVE }

/** Pin or live start from the stored Location; unreadable bytes count as a pin. */
internal fun locationPreview(systemData: ByteArray?): LocationPreview {
    val live = systemData?.let { runCatching { app.ottermsg.proto.v1.Location.parseFrom(it).livePeriodS != 0 }.getOrNull() } == true
    return if (live) LocationPreview.LIVE else LocationPreview.PIN
}

/** Display names by user id (hex), for group previews and events. */
class Names(private val byId: Map<String, String>) {
    fun of(id: ByteArray): String = byId[id.hex()] ?: "?"
    companion object {
        fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
        val Empty = Names(emptyMap())
    }
}

/** Pure mapping, unit-tested: time "HH:mm" today, "d MMM" otherwise, in the device locale. */
fun chatRows(list: List<ConversationSummary>, nowMs: Long, zone: ZoneId, locale: Locale, names: Names = Names.Empty): List<ChatRow> {
    val today: LocalDate = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate() // API 26: no LocalDate.ofInstant
    val hm = DateTimeFormatter.ofPattern("HH:mm", locale)
    val dm = DateTimeFormatter.ofPattern("d MMM", locale)
    return list.map { s ->
        val t = Instant.ofEpochMilli(s.lastActivityMs).atZone(zone)
        val call = s.lastKind == MessageKind.CALL
        val location = s.lastKind == MessageKind.LOCATION
        ChatRow(
            id = s.id, title = s.title, seed = s.seed,
            preview = if (s.lastKind == MessageKind.SYSTEM_UNDECRYPTABLE || s.lastKind == MessageKind.SYSTEM_GROUP ||
                s.lastKind == MessageKind.SYSTEM_RESET || s.lastKind == MessageKind.SYSTEM_KEY_CHANGED) "" else if (location) null
                else if (s.lastKind == MessageKind.NEWS)
                NewsText.of(s.lastSystemData, locale.language) ?: s.lastBody else s.lastBody,
            previewIsSystem = s.lastKind == MessageKind.SYSTEM_UNDECRYPTABLE,
            outgoing = s.lastOutgoing == true,
            status = if (s.lastOutgoing == true && !call) s.lastStatus else null,
            time = if (t.toLocalDate() == today) hm.format(t) else dm.format(t),
            unread = s.unread,
            isGroup = s.groupId != null, family = s.family,
            authorName = if (s.groupId != null && s.lastOutgoing == false && (s.lastKind == MessageKind.TEXT || s.lastKind == MessageKind.PHOTO ||
                    s.lastKind == MessageKind.FILE || location))
                s.lastSenderId?.let(names::of) else null,
            event = if (s.lastKind == MessageKind.SYSTEM_GROUP) parseGroupEvent(s.lastSystemData) else null,
            photo = s.lastKind == MessageKind.PHOTO,
            resetBy = if (s.lastKind == MessageKind.SYSTEM_RESET) s.title else null, // resets live in direct chats
            // a re-key names the person: the chat title in a 1:1 chat, the sender (the new account) in a group
            keyChangedBy = if (s.lastKind != MessageKind.SYSTEM_KEY_CHANGED) null
                else if (s.groupId != null) s.lastSenderId?.let(names::of) ?: s.title else s.title,
            news = s.type == ConversationType.NEWS,
            callOutcome = if (call) s.lastCallOutcome ?: 0 else null, callDurationS = if (call) s.lastCallDurationS ?: 0 else 0,
            location = if (location) locationPreview(s.lastSystemData) else null,
            muted = s.muted,
            file = s.lastKind == MessageKind.FILE,
        )
    }
}

sealed interface ChatListState {
    data object Loading : ChatListState
    data object Empty : ChatListState
    data class Content(val rows: List<ChatRow>) : ChatListState
}

/**
 * The no-chats art must never flash while loading: an empty list counts as truly empty only after the first
 * directory sync of this session, or when we can't sync now (offline / waiting to retry).
 */
fun chatListState(rows: List<ChatRow>?, directorySynced: Boolean, connection: ConnectionState): ChatListState = when {
    rows == null -> ChatListState.Loading
    rows.isNotEmpty() -> ChatListState.Content(rows)
    directorySynced || connection is ConnectionState.Waiting || connection is ConnectionState.Offline -> ChatListState.Empty
    else -> ChatListState.Loading
}

@HiltViewModel
class ChatListViewModel @Inject constructor(
    private val messages: MessageRepository, sync: SyncEngine, directory: DirectorySync, contacts: ContactRepository,
    gate: app.ottermsg.core.data.news.AppVersionGate,
) : ViewModel() {
    val connection: StateFlow<ConnectionState> = sync.connection
    // removed and re-keyed accounts too: their old group messages keep the author's name
    val names: StateFlow<Names> = contacts.observeNames().map(::Names)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Names.Empty)
    private val rows = combine(messages.observeSummaries(), names) { list, n ->
        chatRows(list, System.currentTimeMillis(), ZoneId.systemDefault(), Locale.getDefault(), n) as List<ChatRow>?
    }.onStart { emit(null) }
    val state: StateFlow<ChatListState> = combine(rows, directory.synced, connection, ::chatListState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChatListState.Loading)

    /** D165: null = up to date; otherwise the strip, with «Обновить» only when the news holds a newer APK. */
    val outdated: StateFlow<app.ottermsg.core.data.news.Outdated?> = gate.outdated
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** D146: long-press menu in the chat list. */
    fun setMuted(id: Long, muted: Boolean) { viewModelScope.launch { messages.setMuted(id, muted) } }
}
