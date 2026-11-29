package app.ottermsg.core.data.media

import app.ottermsg.core.data.platform.AppDirs
import java.io.File
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where media lives (D46): encrypted originals in filesDir/media (never cleared by "Очистить кэш", D24); picker and
 * camera copies in cacheDir (cleared).
 */
@Singleton
open class MediaFiles @Inject constructor(private val dirs: AppDirs) {
    val resolver: android.content.ContentResolver get() = (dirs as app.ottermsg.core.data.platform.AndroidAppDirs).resolver // DSK1 Task 5 removes this

    open val mediaDir: File get() = File(dirs.files, "media").also { it.mkdirs() }

    fun newName(): String = ByteArray(12).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) } + ".otb"
    fun file(name: String) = File(mediaDir, name)
    /** Download in progress; renamed to [file] after the digest check. */
    fun part(name: String) = File(mediaDir, "$name.part")
    /** Scratch directory under cacheDir: "pick" (gallery copies), "camera" (FileProvider). */
    fun tempDir(kind: String): File = File(dirs.cache, kind).also { it.mkdirs() }

    /** D147: under the app's own cacheDir or filesDir, so Otter may change it in place (never a user's original). */
    fun owns(f: File): Boolean {
        val p = runCatching { f.canonicalPath }.getOrNull() ?: return false
        return listOf(dirs.cache, dirs.files).any { p.startsWith(it.canonicalPath + File.separator) }
    }

    /** The app's cacheDir and filesDir: where [ExifStripper] temps of Otter-owned files can be left. */
    val ownedRoots: List<File> get() = listOf(dirs.cache, dirs.files)

    fun cacheBytes(): Long = size(dirs.cache)
    fun mediaBytes(): Long = size(mediaDir)

    /** Empties cacheDir; never touches filesDir/media. */
    fun clearCache() { dirs.cache.listFiles()?.forEach { it.deleteRecursively() } }

    private fun size(f: File): Long = if (f.isFile) f.length() else f.listFiles()?.sumOf { size(it) } ?: 0
}
