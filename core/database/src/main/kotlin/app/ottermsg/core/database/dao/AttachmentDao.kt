package app.ottermsg.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.model.AttachmentState
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.TransferStall
import kotlinx.coroutines.flow.Flow

@Dao interface AttachmentDao {
    @Insert suspend fun insert(a: AttachmentEntity): Long
    @Update suspend fun update(a: AttachmentEntity)
    @Query("SELECT * FROM attachments WHERE id = :id") suspend fun get(id: Long): AttachmentEntity?
    @Query("SELECT * FROM attachments WHERE message_local_id = :m ORDER BY part_index LIMIT 1") suspend fun forMessage(m: Long): AttachmentEntity?
    @Query("SELECT * FROM attachments WHERE message_local_id = :m ORDER BY part_index LIMIT 1") fun observeMessage(m: Long): Flow<AttachmentEntity?>
    @Query("SELECT * FROM attachments WHERE message_local_id = :m ORDER BY part_index") suspend fun parts(m: Long): List<AttachmentEntity>
    @Query("SELECT * FROM attachments WHERE message_local_id = :m ORDER BY part_index") fun observeParts(m: Long): Flow<List<AttachmentEntity>>
    @Query("SELECT COUNT(*) FROM attachments WHERE message_local_id = :m AND state != ${AttachmentState.UPLOADED}") suspend fun notUploaded(m: Long): Int
    @Query("SELECT * FROM attachments WHERE message_local_id IN (SELECT local_id FROM messages WHERE conversation_id = :cid)")
    fun observeConversation(cid: Long): Flow<List<AttachmentEntity>>
    /** D149: every part of the FILE messages of chat [cid], in one query for the shared media lists. */
    @Query("""SELECT a.* FROM attachments a JOIN messages m ON m.local_id = a.message_local_id
              WHERE m.conversation_id = :cid AND m.kind = ${MessageKind.FILE} ORDER BY a.message_local_id, a.part_index""")
    fun observeFileParts(cid: Long): Flow<List<AttachmentEntity>>
    /** Uploads and wanted downloads that are due. */
    @Query("""SELECT * FROM attachments WHERE state IN (${AttachmentState.UPLOADING}, ${AttachmentState.QUEUED})
              AND next_attempt_ms <= :now ORDER BY id LIMIT 8""")
    suspend fun due(now: Long): List<AttachmentEntity>
    @Query("SELECT MIN(next_attempt_ms) FROM attachments WHERE state IN (${AttachmentState.UPLOADING}, ${AttachmentState.QUEUED})")
    suspend fun nextAttemptAt(): Long?
    /** D148: file parts that still move (photos and stalled parts excluded): drives the transfer notification. */
    @Query("""SELECT a.* FROM attachments a JOIN messages m ON m.local_id = a.message_local_id
              WHERE m.kind = ${MessageKind.FILE} AND a.state IN (${AttachmentState.UPLOADING}, ${AttachmentState.QUEUED})
              AND a.attempts < ${TransferStall.ATTEMPTS}
              ORDER BY a.message_local_id, a.part_index""")
    fun observeActiveFileTransfers(): Flow<List<AttachmentEntity>>
    @Query("SELECT * FROM attachments WHERE state = ${AttachmentState.REMOTE} AND auto = 1") suspend fun autoRemote(): List<AttachmentEntity>
    @Query("SELECT * FROM attachments WHERE ack_pending = 1 LIMIT 32") suspend fun acksPending(): List<AttachmentEntity>
    @Query("UPDATE attachments SET done_chunks = :n WHERE id = :id") suspend fun progress(id: Long, n: Int)
    /** D147: download progress only while still wanted; 0 rows = cancelled. */
    @Query("UPDATE attachments SET done_chunks = :n WHERE id = :id AND state = ${AttachmentState.QUEUED}") suspend fun downloadProgress(id: Long, n: Int): Int
    /** D148: a chunk went up: the part moves again ([TransferStall]). */
    @Query("UPDATE attachments SET done_chunks = :n, attempts = 0 WHERE id = :id") suspend fun chunkUploaded(id: Long, n: Int)
    /**
     * D148: a chunk came down while still wanted (0 rows = cancelled). Attempts below the stall line are kept: digest
     * failures count there too (3 → FAILED), and a full re-download must not reset them.
     */
    @Query("""UPDATE attachments SET done_chunks = :n,
              attempts = CASE WHEN attempts >= ${TransferStall.ATTEMPTS} THEN 0 ELSE attempts END
              WHERE id = :id AND state = ${AttachmentState.QUEUED}""")
    suspend fun chunkDownloaded(id: Long, n: Int): Int
    @Query("DELETE FROM attachments WHERE message_local_id = :m") suspend fun deleteForMessage(m: Long)
    @Query("SELECT file FROM attachments WHERE file IS NOT NULL") suspend fun files(): List<String>
}
