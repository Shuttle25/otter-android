package app.ottermsg.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity

/**
 * D162: the version of my profile photo last queued to a target — a peer user id ([isGroup] = false) or a group id
 * ([isGroup] = true). A group's row is deleted when its membership changes, so new members get the photo.
 */
@Entity(tableName = "avatar_sent", primaryKeys = ["target", "is_group"])
data class AvatarSentEntity(
    val target: ByteArray,
    @ColumnInfo(name = "is_group") val isGroup: Boolean,
    val version: Long,
) {
    override fun equals(other: Any?): Boolean =
        other is AvatarSentEntity && target.contentEquals(other.target) && isGroup == other.isGroup && version == other.version
    override fun hashCode(): Int = 31 * target.contentHashCode() + isGroup.hashCode()
}
