package app.ottermsg.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import app.ottermsg.core.database.entity.LiveLocationEntity
import kotlinx.coroutines.flow.Flow

/** Live location shares (D140). */
@Dao interface LiveLocationDao {
    @Upsert suspend fun upsert(e: LiveLocationEntity)
    @Query("SELECT * FROM live_locations WHERE message_id = :id") suspend fun get(id: ByteArray): LiveLocationEntity?
    @Query("SELECT * FROM live_locations WHERE conversation_id = :cid AND stopped = 0 AND live_until_ms > :now")
    fun observeActive(cid: Long, now: Long): Flow<List<LiveLocationEntity>>
    @Query("SELECT * FROM live_locations WHERE outgoing = 1 AND stopped = 0") suspend fun ownActive(): List<LiveLocationEntity>
    @Query("UPDATE live_locations SET stopped = 1 WHERE message_id = :id") suspend fun markStopped(id: ByteArray)
    /** A member left or was removed from the group [cid]: their shares there end (D140). */
    @Query("UPDATE live_locations SET stopped = 1 WHERE conversation_id = :cid AND sender_id = :sender AND stopped = 0")
    suspend fun stopFrom(cid: Long, sender: ByteArray): Int
    /** We are no longer in the group [cid]: every share there ends, ours and the members'. */
    @Query("UPDATE live_locations SET stopped = 1 WHERE conversation_id = :cid AND stopped = 0") suspend fun stopAllIn(cid: Long): Int
    /** [sender] was revoked or re-keyed: its shares end everywhere. */
    @Query("UPDATE live_locations SET stopped = 1 WHERE sender_id = :sender AND outgoing = 0 AND stopped = 0")
    suspend fun stopAllFrom(sender: ByteArray): Int
    @Query("SELECT * FROM live_locations WHERE message_id = :id") fun observe(id: ByteArray): Flow<LiveLocationEntity?>
    /** Every share of a conversation, ended ones too (their bubbles say «Трансляция завершена»). */
    @Query("SELECT * FROM live_locations WHERE conversation_id = :cid") fun observeAll(cid: Long): Flow<List<LiveLocationEntity>>
}
