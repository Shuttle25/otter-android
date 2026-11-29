package app.ottermsg.core.data.media

import app.ottermsg.core.crypto.BlobCipher
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.model.AttachmentState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max

/**
 * D156: photo state, download and decrypted bytes, shared by the phone and desktop (moved verbatim from MediaRepository
 * and PhotoLoader, which delegate to it). Decoding stays on each platform: the phone's PhotoLoader (Bitmap), the
 * desktop's ImageIO code, both bounded by [PhotoReaders.sampleFor]. The phone builds its instance inside
 * MediaRepository (constructor and tests unchanged); the @Inject constructor is for the desktop's Dagger graph.
 */
@Singleton
class PhotoTransfers @Inject constructor(
    private val db: OtterDatabase, private val media: MediaTransfers, private val files: MediaFiles,
) {
    private val dao = db.attachmentDao()

    fun observe(conversationId: Long): Flow<Map<Long, AttachmentEntity>> =
        dao.observeConversation(conversationId).map { list -> list.associateBy { it.messageLocalId } }

    fun observeOne(localId: Long): Flow<AttachmentEntity?> = dao.observeMessage(localId)

    /** REMOTE/FAILED → download now. */
    suspend fun download(localId: Long) {
        val a = dao.forMessage(localId) ?: return
        if (a.state == AttachmentState.REMOTE || a.state == AttachmentState.FAILED) {
            dao.update(a.copy(state = AttachmentState.QUEUED, attempts = 0, nextAttemptMs = 0))
            media.kick()
        }
    }

    /** The decrypted photo (JPEG as sent), or null while it is not here. Kept in memory only; the caller decodes it. */
    suspend fun photoBytes(localId: Long): ByteArray? = PhotoReaders.bytes(db, files, localId)

    /**
     * The decrypted photo as a stream (the one PhotoLoader decodes from), or null while it is not here. Nothing is
     * held in memory or written out; the caller closes it. A photo can be up to 100 MP: decode from this, not [photoBytes].
     */
    suspend fun openPhoto(localId: Long): InputStream? = PhotoReaders.open(db, files, localId)
}

/** D156: the platform-independent part of PhotoLoader: decrypting a photo blob and the C21 decode bounds. */
object PhotoReaders {
    const val MAX_SOURCE_PIXELS = 100_000_000L
    const val MAX_DECODED_EDGE = 4096
    const val THUMB_MAX_PX = 256

    /** Decoded JPEG bytes of the photo (gallery save). */
    suspend fun bytes(db: OtterDatabase, files: MediaFiles, localId: Long): ByteArray? = withContext(Dispatchers.IO) {
        val a = db.attachmentDao().forMessage(localId) ?: return@withContext null
        val f = files.file(a.file ?: return@withContext null)
        if (!f.exists() || (a.state != AttachmentState.DOWNLOADED && a.state != AttachmentState.UPLOADED &&
                a.state != AttachmentState.UPLOADING && !AttachmentState.uploadFailed(a.state))) return@withContext null
        runCatching { BlobCipher.decrypt(f, a.key, a.blobKey).use { it.readBytes() } }.getOrNull()
    }

    /** A decrypting stream over the photo of message [localId] while its file is here, else null. The caller closes it. */
    suspend fun open(db: OtterDatabase, files: MediaFiles, localId: Long): InputStream? = withContext(Dispatchers.IO) {
        val a = db.attachmentDao().forMessage(localId) ?: return@withContext null
        val f = files.file(a.file ?: return@withContext null)
        if (!f.exists() || (a.state != AttachmentState.DOWNLOADED && a.state != AttachmentState.UPLOADED &&
                a.state != AttachmentState.UPLOADING && !AttachmentState.uploadFailed(a.state))) return@withContext null
        runCatching { BlobCipher.decrypt(f, a.key, a.blobKey) }.getOrNull()
    }

    /** inSampleSize for a [w]×[h] source shown at about [maxPx] (≤ 2× larger, never above 4096); null = refuse (C21). */
    fun sampleFor(w: Int, h: Int, maxPx: Int): Int? {
        if (w <= 0 || h <= 0 || w.toLong() * h > MAX_SOURCE_PIXELS) return null
        val edge = max(w, h)
        var s = 1
        while (edge / (s * 2) >= minOf(maxPx, MAX_DECODED_EDGE)) s *= 2
        while (edge / s > MAX_DECODED_EDGE) s *= 2
        return s
    }
}
