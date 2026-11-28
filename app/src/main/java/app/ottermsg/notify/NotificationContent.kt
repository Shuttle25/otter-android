package app.ottermsg.notify

import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.proto.v1.FileShare
import app.ottermsg.proto.v1.Location

fun ByteArray.toHexKey(): String = joinToString("") { "%02x".format(it) }

/** What one conversation's notification shows (D62); pure, unit-tested. */
data class NotificationContent(val title: String, val group: Boolean, val lines: List<Line>, val news: Boolean = false) {
    data class Line(val sender: String, val text: String, val timeMs: Long)

    companion object {
        const val MAX_LINES = 6

        /**
         * The last [MAX_LINES] incoming texts/photos/news (photo → «Фото», a caption appended); [names] by sender id hex.
         * News lines (D64) are from [newsSender] («Выдра» / "Otter"); their text is the stored body (phone's language).
         * A location (D140) is [locationLabel] or, for a live start, [liveLabel]: never its coordinates (lock screen).
         * A file (D147) is «📎 {name}» (+ «: caption»); [fileLabel] when the share has no readable name.
         */
        fun build(title: String, group: Boolean, messages: List<MessageEntity>, names: Map<String, String>, photoLabel: String,
                  newsSender: String? = null, locationLabel: String = "📍 Местоположение",
                  liveLabel: String = "📍 Трансляция местоположения", fileLabel: String = "Файл") =
            NotificationContent(title, group, messages.filter { !it.outgoing && it.kind in SHOWN }
                .sortedBy { it.sentMs }.takeLast(MAX_LINES).map { m ->
                    val text = when (m.kind) {
                        MessageKind.PHOTO -> if (m.body.isBlank()) photoLabel else "$photoLabel: ${m.body}"
                        MessageKind.LOCATION -> if (isLive(m.systemData)) liveLabel else locationLabel
                        MessageKind.FILE -> fileLine(m, fileLabel)
                        else -> m.body
                    }
                    val sender = if (m.kind == MessageKind.NEWS && newsSender != null) newsSender else names[m.senderId.toHexKey()] ?: title
                    Line(sender, text, m.sentMs)
                }, news = newsSender != null)

        private val SHOWN = setOf(MessageKind.TEXT, MessageKind.PHOTO, MessageKind.NEWS, MessageKind.LOCATION, MessageKind.FILE)

        private fun fileLine(m: MessageEntity, fileLabel: String): String {
            val name = m.systemData?.let { runCatching { FileShare.parseFrom(it).name }.getOrNull() }?.takeIf { it.isNotBlank() } ?: fileLabel
            return "📎 $name" + if (m.body.isBlank()) "" else ": ${m.body}"
        }

        private fun isLive(systemData: ByteArray?): Boolean =
            systemData?.let { runCatching { Location.parseFrom(it).livePeriodS != 0 }.getOrNull() } == true
    }
}
