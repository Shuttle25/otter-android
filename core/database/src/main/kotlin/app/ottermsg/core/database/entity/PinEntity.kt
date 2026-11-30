package app.ottermsg.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey

/**
 * A pinned message (D161), keyed by chat + the message's DataMessage.message_id. [shared] = pinned for everyone (sent
 * as PinMessage), else for me only. [hidden] = a shared pin I hid on this phone. [active] = false after an unpin (the
 * row stays as the last-writer-wins tombstone). [updatedMs] = the clamped sent_ms of the last accepted event.
 * [pending] = a shared pin whose message has not arrived yet (not shown, not backed up). Deleted with its chat.
 */
@Entity(
    tableName = "pins", primaryKeys = ["conversation_id", "message_id"],
    foreignKeys = [ForeignKey(entity = ConversationEntity::class, parentColumns = ["id"], childColumns = ["conversation_id"],
        onDelete = ForeignKey.CASCADE)],
)
data class PinEntity(
    @ColumnInfo(name = "conversation_id") val conversationId: Long,
    @ColumnInfo(name = "message_id") val messageId: ByteArray,
    val author: ByteArray,
    val shared: Boolean,
    val hidden: Boolean = false,
    val active: Boolean = true,
    @ColumnInfo(name = "pinned_by") val pinnedBy: ByteArray,
    @ColumnInfo(name = "pinned_ms") val pinnedMs: Long,
    @ColumnInfo(name = "updated_ms") val updatedMs: Long,
    val pending: Boolean = false,
) {
    /** Identity is the key (chat + message id); ByteArray fields would otherwise compare by reference. */
    override fun equals(other: Any?): Boolean =
        other is PinEntity && conversationId == other.conversationId && messageId.contentEquals(other.messageId)
    override fun hashCode(): Int = 31 * conversationId.hashCode() + messageId.contentHashCode()
}
