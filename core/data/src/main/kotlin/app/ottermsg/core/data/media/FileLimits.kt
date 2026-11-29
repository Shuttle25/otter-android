package app.ottermsg.core.data.media

/** D147: limits of a shared file. A file is split into at most [MAX_PARTS] blob parts of [SLICE] plaintext bytes. */
object FileLimits {
    const val MAX_FILE = 1L shl 30                 // 1 073 741 824 plaintext bytes
    /** Protocol constant: receivers check exact part ciphertext sizes; changing it breaks older receivers. */
    const val SLICE = 99L shl 20                   // plaintext per part; ciphertext stays <= 100 MiB
    const val MAX_PARTS = 11                       // ceil(MAX_FILE / SLICE)
    const val MAX_PART_CIPHERTEXT = 100L shl 20    // node limit (D44)
    const val PART_TTL_MS = 7L * 24 * 3600 * 1000
    const val MAX_NAME = 120
    const val FREE_SPACE_MARGIN = 50L shl 20
}
