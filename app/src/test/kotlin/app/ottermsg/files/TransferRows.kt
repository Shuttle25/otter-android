package app.ottermsg.files

import android.os.Looper
import app.ottermsg.core.data.media.FileStore
import app.ottermsg.core.data.media.FileUi
import app.ottermsg.core.data.media.FileKind
import app.ottermsg.core.data.media.FileState
import app.ottermsg.core.data.media.TransferLink
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.fail
import org.robolectric.Shadows.shadowOf
import kotlin.random.Random

/** Rows for the transfer service and watcher tests. */
internal object TransferRows {
    /** A message of [kind] with one attachment per state in [states]; returns its local id. */
    fun insert(db: OtterDatabase, kind: Int, outgoing: Boolean, vararg states: Int): Long = runBlocking {
        val m = db.messageDao().insert(MessageEntity(messageId = Random.nextBytes(16), conversationId = 1, senderId = ByteArray(32),
            outgoing = outgoing, sentMs = 1, receivedMs = 1, body = "", status = MessageStatus.PENDING, kind = kind))
        states.forEachIndexed { i, s ->
            db.attachmentDao().insert(AttachmentEntity(messageLocalId = m, partIndex = i, blobKey = Random.nextBytes(32),
                key = Random.nextBytes(32), digest = ByteArray(32), size = 1000, mime = "application/pdf", width = 0, height = 0,
                thumb = null, file = null, state = s))
        }
        m
    }

    fun setState(db: OtterDatabase, localId: Long, state: Int) = runBlocking {
        db.attachmentDao().parts(localId).forEach { db.attachmentDao().update(it.copy(state = state)) }
    }

    fun setAttempts(db: OtterDatabase, localId: Long, attempts: Int) = runBlocking {
        db.attachmentDao().parts(localId).forEach { db.attachmentDao().update(it.copy(attempts = attempts)) }
    }

    fun setDoneChunks(db: OtterDatabase, localId: Long, done: Int) = runBlocking {
        db.attachmentDao().parts(localId).forEach { db.attachmentDao().update(it.copy(doneChunks = done)) }
    }

    fun file(db: OtterDatabase, outgoing: Boolean, vararg states: Int) = insert(db, MessageKind.FILE, outgoing, *states)

    /** Runs the main looper until [cond] holds, at most [ms]. */
    fun until(ms: Long = 2_000, what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            Thread.sleep(5)
        }
        fail("not within $ms ms: $what")
    }
}

/** Records the lease like SyncEngine does (a set: acquire twice, release once frees it). */
internal class FakeTransferLink : TransferLink {
    var held = false; var acquires = 0; var releases = 0
    val connected = kotlinx.coroutines.flow.MutableStateFlow(true)
    override fun online(): Flow<Boolean> = connected
    override fun acquire() { acquires++; held = true }
    override fun release() { releases++; held = false }
}

/** observeFile reads the message direction from [db] and reports 35 % under the name «отчёт.pdf». */
internal class FakeFileStore(private val db: OtterDatabase) : FileStore {
    val cancelled = mutableListOf<Long>()
    override fun observeFile(localId: Long): Flow<FileUi?> = db.messageDao().observeOne(localId).map { m ->
        m?.let { FileUi("отчёт.pdf", 1000, FileKind.DOCUMENT, false, FileState.MOVING, 0.35f, it.outgoing, false, null) }
    }
    override suspend fun downloadFile(localId: Long) = app.ottermsg.core.data.media.DownloadResult.Ok
    override suspend fun cancel(localId: Long) { cancelled += localId }
    override suspend fun contentUri(localId: Long) = null
    override fun downloadsNeedPermission() = false
    override suspend fun saveToDownloads(localId: Long) = false
}
