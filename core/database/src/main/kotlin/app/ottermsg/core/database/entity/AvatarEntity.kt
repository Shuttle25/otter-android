package app.ottermsg.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A profile photo (D162), mine or a contact's, keyed by user id. [version] = the owner's change time in ms; a larger
 * version wins. [jpeg] = null after a removal (the tombstone keeps the version). [updatedMs] = local time of the change.
 */
@Entity(tableName = "avatars")
data class AvatarEntity(
    @PrimaryKey @ColumnInfo(name = "user_id") val userId: ByteArray,
    val version: Long,
    val jpeg: ByteArray?,
    @ColumnInfo(name = "updated_ms") val updatedMs: Long,
) {
    /** ByteArray fields would otherwise compare by reference. */
    override fun equals(other: Any?): Boolean =
        other is AvatarEntity && userId.contentEquals(other.userId) && version == other.version &&
            (jpeg?.contentEquals(other.jpeg) ?: (other.jpeg == null)) && updatedMs == other.updatedMs
    override fun hashCode(): Int = 31 * userId.contentHashCode() + version.hashCode()
}
