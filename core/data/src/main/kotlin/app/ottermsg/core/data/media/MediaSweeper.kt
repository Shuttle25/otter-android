package app.ottermsg.core.data.media

import app.ottermsg.core.data.Clock
import app.ottermsg.core.database.OtterDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

/**
 * D147: deletes what a killed process left behind, once per process at start: copies in cacheDir/strip, picked and
 * camera photos in cacheDir/pick and cacheDir/camera, `.strip` temps of [ExifStripper] next to Otter-owned files, and
 * files in filesDir/media no attachment row points at (a seal cut short before its message was stored). Only files untouched for [AGE_MS], so a send in progress keeps its own.
 */
class MediaSweeper @Inject constructor(private val db: OtterDatabase, private val files: MediaFiles, private val clock: Clock) {
    suspend fun sweep() {
        val referenced = db.attachmentDao().files().toHashSet()
        val cutoff = clock.now() - AGE_MS
        withContext(Dispatchers.IO) {
            fun old(f: File) = f.isFile && f.lastModified() < cutoff
            listOf("strip", "pick", "camera").forEach { d -> files.tempDir(d).listFiles()?.filter(::old)?.forEach { it.delete() } }
            files.ownedRoots.forEach { root ->
                root.walkTopDown().filter { it.name.endsWith(".strip") && old(it) }.toList().forEach { it.delete() }
            }
            files.mediaDir.listFiles()?.filter { old(it) && it.name.removeSuffix(".part") !in referenced }?.forEach { it.delete() }
        }
    }

    companion object { const val AGE_MS = 3_600_000L }
}
