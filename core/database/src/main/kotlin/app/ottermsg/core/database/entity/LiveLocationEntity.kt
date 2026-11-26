package app.ottermsg.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A live location share (D140), ours ([outgoing]) or a member's. Keyed by the DataMessage that started it. Live while
 * `!stopped && liveUntilMs > now`; [liveUntilMs] = Long.MAX_VALUE until stopped. [updatedMs] is the receiver clock of
 * the last accepted update. Never backed up: a restored phone shows the start message as a plain pin.
 */
@Entity(tableName = "live_locations", indices = [Index("conversation_id")])
data class LiveLocationEntity(
    @PrimaryKey @ColumnInfo(name = "message_id") val messageId: ByteArray,
    @ColumnInfo(name = "conversation_id") val conversationId: Long,
    @ColumnInfo(name = "sender_id") val senderId: ByteArray,
    @ColumnInfo(name = "outgoing") val outgoing: Boolean,
    @ColumnInfo(name = "lat_e7") val latE7: Int,
    @ColumnInfo(name = "lon_e7") val lonE7: Int,
    @ColumnInfo(name = "accuracy_m") val accuracyM: Int,
    @ColumnInfo(name = "heading_deg") val headingDeg: Int = 0,
    @ColumnInfo(name = "speed_cms") val speedCms: Int = 0,
    @ColumnInfo(name = "fix_ms") val fixMs: Long,
    @ColumnInfo(name = "live_until_ms") val liveUntilMs: Long,
    @ColumnInfo(name = "stopped") val stopped: Boolean = false,
    @ColumnInfo(name = "updated_ms") val updatedMs: Long,
)
