package app.ottermsg.feature.conversation

import app.ottermsg.feature.location.LocationUi
import app.ottermsg.proto.v1.GroupEvent
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Ready-to-render message (no DB/Signal access in composables, guide §13). */
data class MessageUi(
    val localId: Long, val outgoing: Boolean, val text: String, val sentMs: Long,
    val status: Int, val system: Boolean, val authorName: String,
    /** Stable author key (user id hex); a change starts a new series. */
    val authorKey: String = if (outgoing) "me" else authorName,
    /** Group system event (rendered as a centered chip). */
    val event: GroupEvent? = null,
    /** Incoming message in a group: the author's name is shown at the start of a series. */
    val inGroup: Boolean = false,
    /** Photo message (text = caption). */
    val photo: PhotoUi? = null,
    /** SYSTEM_RESET: this contact restored their account (D53); rendered as a centered chip with their name. */
    val resetName: String? = null,
    /** kind = NEWS: the signed announcement (text picked in the phone's language at display time, D69). */
    val news: app.ottermsg.proto.v1.Announcement? = null,
    /** kind = CALL: a local call line (D80), rendered as a tappable chip. */
    val call: CallLineUi? = null,
    /** kind = SYSTEM_MEMBER (D104): "revoked" | "duplicate_invite", rendered as a centered chip. */
    val memberNote: String? = null,
    /** SYSTEM_KEY_CHANGED (D111): this contact's account was re-keyed after a lost phone; a chip with their name. */
    val keyChangedName: String? = null,
    /** kind = LOCATION (D140): pin or live share; [text] stays empty (the coordinate fallback body is never shown). */
    val location: LocationUi? = null,
    /** kind = FILE (D147): the message's local id for the file bubble; [text] is the caption. Set even for unreadable shares. */
    val file: Long? = null,
    /** SYSTEM_PIN (D161): a silent «Анна закрепила «…»» line, rendered as a centered chip. */
    val pinLine: PinLineUi? = null,
    /** D161: the message menu offers «Закрепить» (text, photo, file, location; news items in the news chat). */
    val pinnable: Boolean = false,
) {
    val isEvent: Boolean get() = event != null || resetName != null || call != null || memberNote != null || keyChangedName != null ||
        pinLine != null
}

/** [outcome] is CallOutcome.code. */
data class CallLineUi(val outcome: Int, val durationS: Long)

/** What a photo bubble shows (guide §8–§9). */
enum class PhotoState { Uploading, Ready, Remote, Downloading, Failed, Gone, NotInBackup }

data class PhotoUi(val width: Int, val height: Int, val state: PhotoState, val progress: Float? = null)

sealed interface ConversationItem {
    val key: String
    data class DateChip(val date: LocalDate) : ConversationItem { override val key = "d$date" }
    data class Bubble(val message: MessageUi, val firstInGroup: Boolean, val lastInGroup: Boolean) : ConversationItem {
        override val key = "m${message.localId}"
    }
}

const val GROUP_GAP_MS = 5 * 60 * 1000L

/**
 * Oldest-first list with date chips. A new series starts on author change, a system message, a date
 * change or a pause of more than five minutes (guide §7).
 */
fun groupMessages(list: List<MessageUi>, zone: ZoneId): List<ConversationItem> {
    fun date(m: MessageUi): LocalDate = Instant.ofEpochMilli(m.sentMs).atZone(zone).toLocalDate() // API 26: no LocalDate.ofInstant
    fun breaks(a: MessageUi, b: MessageUi) =
        a.outgoing != b.outgoing || a.authorKey != b.authorKey || a.system || b.system || a.isEvent || b.isEvent ||
            date(a) != date(b) || b.sentMs - a.sentMs > GROUP_GAP_MS
    val out = ArrayList<ConversationItem>(list.size + 4)
    list.forEachIndexed { i, m ->
        val prev = list.getOrNull(i - 1)
        val next = list.getOrNull(i + 1)
        if (prev == null || date(prev) != date(m)) out += ConversationItem.DateChip(date(m))
        out += ConversationItem.Bubble(m, firstInGroup = prev == null || breaks(prev, m), lastInGroup = next == null || breaks(m, next))
    }
    return out
}
