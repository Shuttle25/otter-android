package app.ottermsg.core.data.media

/** What auto-save needs from the gallery (phone: MediaStore via GallerySaver; desktop: none). */
interface GallerySink {
    fun needsPermission(): Boolean
    suspend fun save(localId: Long): Boolean
}
