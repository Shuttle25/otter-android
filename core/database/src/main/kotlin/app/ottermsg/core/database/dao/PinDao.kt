package app.ottermsg.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import app.ottermsg.core.database.entity.PinEntity
import kotlinx.coroutines.flow.Flow

/** D161. Visible = active, not hidden, not pending; newest first, ties by message id bytes (= PinRules.ORDER). */
@Dao
interface PinDao {
    @Upsert suspend fun upsert(p: PinEntity)

    @Query("SELECT * FROM pins WHERE conversation_id = :cid AND message_id = :messageId")
    suspend fun get(cid: Long, messageId: ByteArray): PinEntity?

    @Query("SELECT * FROM pins WHERE conversation_id = :cid")
    suspend fun all(cid: Long): List<PinEntity>

    @Query("""SELECT * FROM pins WHERE conversation_id = :cid AND active = 1 AND hidden = 0 AND pending = 0
              ORDER BY pinned_ms DESC, message_id""")
    fun observeVisible(cid: Long): Flow<List<PinEntity>>

    @Query("""SELECT * FROM pins WHERE conversation_id = :cid AND active = 1 AND hidden = 0 AND pending = 0
              ORDER BY pinned_ms DESC, message_id""")
    suspend fun visible(cid: Long): List<PinEntity>

    @Query("SELECT * FROM pins WHERE pending = 1 AND message_id = :messageId")
    suspend fun pendingFor(messageId: ByteArray): List<PinEntity>

    @Query("SELECT COUNT(*) FROM pins WHERE conversation_id = :cid AND pending = 1")
    suspend fun pendingCount(cid: Long): Int

    @Query("DELETE FROM pins WHERE pending = 1 AND updated_ms < :beforeMs")
    suspend fun dropOldPending(beforeMs: Long): Int

    @Query("SELECT * FROM pins")
    suspend fun everything(): List<PinEntity>
}
