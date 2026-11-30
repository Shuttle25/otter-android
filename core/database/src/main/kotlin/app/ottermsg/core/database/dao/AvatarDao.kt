package app.ottermsg.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import app.ottermsg.core.database.entity.AvatarEntity
import app.ottermsg.core.database.entity.AvatarSentEntity
import kotlinx.coroutines.flow.Flow

/** D162: profile photos and the versions of mine already sent. */
@Dao
interface AvatarDao {
    @Upsert suspend fun upsert(a: AvatarEntity)

    @Query("SELECT * FROM avatars WHERE user_id = :userId")
    suspend fun get(userId: ByteArray): AvatarEntity?

    /** Photos only (tombstones left out); emits on every change. */
    @Query("SELECT * FROM avatars WHERE jpeg IS NOT NULL")
    fun observeAll(): Flow<List<AvatarEntity>>

    /** Every row, tombstones included (backup). */
    @Query("SELECT * FROM avatars")
    suspend fun everything(): List<AvatarEntity>

    @Query("DELETE FROM avatars WHERE user_id = :userId")
    suspend fun delete(userId: ByteArray)

    @Upsert suspend fun markSent(s: AvatarSentEntity)

    @Query("SELECT version FROM avatar_sent WHERE target = :target AND is_group = :isGroup")
    suspend fun sentVersion(target: ByteArray, isGroup: Boolean): Long?

    @Query("DELETE FROM avatar_sent WHERE target = :gid AND is_group = 1")
    suspend fun resetGroup(gid: ByteArray)
}
