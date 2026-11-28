package app.ottermsg.core.data.media

import app.ottermsg.core.crypto.BlobCipher
import app.ottermsg.proto.v1.FileShare

/** D147 receiver rules: anything else becomes «Не удалось прочитать файл» and nothing is downloaded. */
class FileShareCheck(private val slice: Long = FileLimits.SLICE, private val maxFile: Long = FileLimits.MAX_FILE) {
    sealed interface Result {
        data class Valid(val share: FileShare) : Result
        data class Invalid(val reason: String) : Result
    }

    fun check(f: FileShare): Result {
        // size is an unsigned 64-bit field read as Long: negative or huge values fail this range check
        if (f.size !in 1..maxFile) return Result.Invalid("size ${f.size}")
        val expectedParts = (f.size / slice + if (f.size % slice != 0L) 1 else 0).toInt()
        if (f.partsCount != expectedParts || f.partsCount !in 1..FileLimits.MAX_PARTS) return Result.Invalid("parts ${f.partsCount}")
        f.partsList.forEachIndexed { i, p ->
            val plain = minOf(slice, f.size - i * slice)
            if (p.blobKey.size() != 32 || p.key.size() != 32 || p.digest.size() != 32) return Result.Invalid("part $i keys")
            if (p.size <= 0 || p.size > FileLimits.MAX_PART_CIPHERTEXT || p.size != BlobCipher.ciphertextSize(plain)) {
                return Result.Invalid("part $i size")
            }
        }
        val name = FileNames.sanitize(f.name)
        // the sender's mime is never trusted; absurd dimensions (uint32 read as Int) become 0
        val b = f.toBuilder().setName(name).setMime(FileNames.mimeFor(name)).setCaption(f.caption.take(4096))
            .setWidth(f.width.takeIf { it in 0..MAX_SIDE } ?: 0).setHeight(f.height.takeIf { it in 0..MAX_SIDE } ?: 0)
        if (f.thumbnail.size() > 4096) b.clearThumbnail()
        return Result.Valid(b.build())
    }

    companion object { const val MAX_SIDE = 20_000 }
}
