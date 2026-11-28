package app.ottermsg.core.data.media

import android.graphics.BitmapFactory
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.model.AttachmentState
import app.ottermsg.proto.v1.Attachment
import app.ottermsg.proto.v1.DataMessage
import app.ottermsg.proto.v1.FileShare

/** Receiving side of photos (D46/D47): what an incoming attachment must look like and how it is stored. */
object IncomingAttachments {
    const val MAX_SIZE = 100L shl 20
    const val MAX_THUMB_SIDE = 256

    /** The photo of [d], or null (anything else in attachments is ignored; the text still shows). */
    fun photoOrNull(d: DataMessage): Attachment? = d.attachmentsList.firstOrNull { a ->
        a.blobKey.size() == 32 && a.key.size() == 32 && a.digest.size() == 32 && a.size in 1..MAX_SIZE &&
            a.mime.startsWith("image/") && a.thumbnail.size() <= 16 * 1024
    }

    /** Stores [a] for message [localId] as REMOTE with a reserved file name. Call inside the receiver's transaction. */
    suspend fun insert(db: OtterDatabase, files: MediaFiles, localId: Long, a: Attachment, auto: Boolean) {
        db.attachmentDao().insert(AttachmentEntity(messageLocalId = localId, blobKey = a.blobKey.toByteArray(), key = a.key.toByteArray(),
            digest = a.digest.toByteArray(), size = a.size, mime = a.mime, width = a.width, height = a.height,
            thumb = a.thumbnail.toByteArray().takeIf { it.isNotEmpty() }, file = files.newName(), state = AttachmentState.REMOTE, auto = auto))
    }

    /**
     * D147: the checked file of [d], or null when [d] has none. Invalid shares come back as Invalid (shown, never fetched);
     * a valid share loses a thumbnail that does not decode.
     */
    fun fileOrNull(d: DataMessage, check: FileShareCheck = FileShareCheck()): FileShareCheck.Result? {
        if (!d.hasFile()) return null
        return thumbChecked(check.check(d.file))
    }

    /** D55: the share of a restored FILE message under the same rules (without parts); bytes that don't parse are Invalid. */
    fun restored(data: ByteArray?, check: FileShareCheck = FileShareCheck()): FileShareCheck.Result {
        val f = data?.let { runCatching { FileShare.parseFrom(it) }.getOrNull() } ?: return FileShareCheck.Result.Invalid("unparsable")
        return thumbChecked(check.checkStored(f))
    }

    private fun thumbChecked(r: FileShareCheck.Result): FileShareCheck.Result {
        if (r !is FileShareCheck.Result.Valid || r.share.thumbnail.isEmpty) return r
        return if (thumbOk(r.share.thumbnail.toByteArray())) r else FileShareCheck.Result.Valid(r.share.toBuilder().clearThumbnail().build())
    }

    /** Spec rule 5: a JPEG of at most [MAX_THUMB_SIDE] px a side (read from its header before decoding) that decodes. */
    private fun thumbOk(t: ByteArray): Boolean = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(t, 0, t.size, bounds)
        if (bounds.outMimeType != "image/jpeg" || bounds.outWidth !in 1..MAX_THUMB_SIDE || bounds.outHeight !in 1..MAX_THUMB_SIDE) return false
        BitmapFactory.decodeByteArray(t, 0, t.size)?.also { it.recycle() } != null
    }.getOrDefault(false)

    /** Stores the parts of [f] for message [localId] as REMOTE; files never auto-download. Call inside the receiver's transaction. */
    suspend fun insertParts(db: OtterDatabase, files: MediaFiles, localId: Long, f: FileShare) {
        val mime = FileNames.mimeFor(f.name)
        f.partsList.forEachIndexed { i, p ->
            db.attachmentDao().insert(AttachmentEntity(messageLocalId = localId, partIndex = i, blobKey = p.blobKey.toByteArray(),
                key = p.key.toByteArray(), digest = p.digest.toByteArray(), size = p.size, mime = mime, width = f.width, height = f.height,
                thumb = if (i == 0) f.thumbnail.toByteArray().takeIf { it.isNotEmpty() } else null,
                file = files.newName(), state = AttachmentState.REMOTE, auto = false))
        }
    }

    /** What the message row keeps: the known fields of the share, without part keys (unknown fields are never stored). */
    fun stored(f: FileShare): ByteArray = FileShare.newBuilder().setName(f.name).setMime(f.mime).setSize(f.size).setThumbnail(f.thumbnail)
        .setWidth(f.width).setHeight(f.height).setCaption(f.caption).setOriginalPhoto(f.originalPhoto).build().toByteArray()

    /** Message body of a received file: its caption («» for an invalid share); null when there is no file. */
    fun fileBody(r: FileShareCheck.Result?): String? = when (r) {
        null -> null
        is FileShareCheck.Result.Valid -> r.share.caption
        is FileShareCheck.Result.Invalid -> ""
    }

    /** Message systemData of a received file: the stored share, null for an invalid share (bubble «Не удалось прочитать файл»). */
    fun fileData(r: FileShareCheck.Result?): ByteArray? = (r as? FileShareCheck.Result.Valid)?.let { stored(it.share) }
}

/** Receivers' handle on incoming photos: stores them with the current auto-download policy and wakes the transfers. */
@javax.inject.Singleton
class IncomingPhotos @javax.inject.Inject constructor(
    private val db: OtterDatabase, private val files: MediaFiles, private val settings: app.ottermsg.core.data.settings.Settings,
    private val media: MediaTransfers, private val fileCheck: FileShareCheck = FileShareCheck(),
) {
    suspend fun store(localId: Long, a: Attachment) =
        IncomingAttachments.insert(db, files, localId, a, auto = settings.photoAutoDownload() != app.ottermsg.core.data.settings.Settings.AUTO_MANUAL)

    /** D147: the checked file of [d] (receivers' rules with this build's slice), or null when it has none. */
    fun fileOf(d: DataMessage): FileShareCheck.Result? = IncomingAttachments.fileOrNull(d, fileCheck)

    suspend fun storeFile(localId: Long, f: FileShare) = IncomingAttachments.insertParts(db, files, localId, f)

    fun kick() = media.kick()
}
