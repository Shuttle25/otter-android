package app.ottermsg.core.data.media

import app.ottermsg.core.crypto.BlobCipher
import app.ottermsg.core.crypto.RecordCodec
import app.ottermsg.core.data.account.LocalAccount
import app.ottermsg.core.data.bs
import app.ottermsg.proto.v1.Attachment
import app.ottermsg.proto.v1.BlobMeta
import app.ottermsg.proto.v1.Record
import app.ottermsg.proto.v1.RecordBody
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.proto.v1.RecordType
import java.io.File

/** Builds the signed BLOB_META of an encrypted file (D44) and the Attachment that points at it (D46). */
object BlobMetaBuilder {
    const val TTL_MS = 30L * 24 * 3600 * 1000

    /** [ttlMs]: photos keep [TTL_MS]; file parts [FileLimits.PART_TTL_MS] (D147). */
    suspend fun build(id: ByteArray, me: LocalAccount, file: File, readers: List<ByteArray>, now: Long, ttlMs: Long = TTL_MS): Record =
        build(id, me, file.length(), BlobCipher.chunkHashes(file), readers, now, ttlMs)

    /** From what [BlobCipher.encrypt] returned: the ciphertext isn't read again. */
    suspend fun build(id: ByteArray, me: LocalAccount, sealed: BlobCipher.Sealed, readers: List<ByteArray>, now: Long,
                      ttlMs: Long = TTL_MS): Record = build(id, me, sealed.size, sealed.chunkSha256, readers, now, ttlMs)

    private suspend fun build(id: ByteArray, me: LocalAccount, size: Long, hashes: List<ByteArray>, readers: List<ByteArray>,
                              now: Long, ttlMs: Long): Record {
        val meta = BlobMeta.newBuilder().setSize(size).setChunkSize(BlobCipher.CHUNK)
            .addAllChunkSha256(hashes.map(::bs)).addAllReaders(readers.map(::bs)).build()
        return me.sign(RecordCodec.body(RecordType.BLOB_META, me.userId, meta.toByteArray(),
            expiresMs = now + ttlMs, id = id, createdMs = now))
    }

    /** Re-signs [old] with the same id (so the blob key, the ciphertext's aad, stays) and a fresh time window. */
    suspend fun resign(old: Record, me: LocalAccount, now: Long, ttlMs: Long = TTL_MS): Record {
        val body = RecordBody.parseFrom(old.body)
        return me.sign(RecordCodec.body(RecordType.BLOB_META, me.userId, body.payload.toByteArray(),
            expiresMs = now + ttlMs, id = body.id.toByteArray(), createdMs = now))
    }

    fun blobKey(author: ByteArray, id: ByteArray) = author + id

    fun attachment(a: AttachmentEntity): Attachment = Attachment.newBuilder().setBlobKey(bs(a.blobKey)).setKey(bs(a.key))
        .setDigest(bs(a.digest)).setSize(a.size).setMime(a.mime).setWidth(a.width).setHeight(a.height)
        .apply { a.thumb?.let { setThumbnail(bs(it)) } }.build()
}
