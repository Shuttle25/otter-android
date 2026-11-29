package app.ottermsg.core.data.media

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * D147 «Сохранить в Загрузки»: streams a file's plaintext into public Downloads (the only place it lands on storage, at
 * the user's request); MediaStore on Android 10+, the Download directory on 8–9.
 */
@Singleton
class DownloadsSaver @Inject constructor(@ApplicationContext private val context: Context) {
    /** API 26–28 need WRITE_EXTERNAL_STORAGE for the public Download directory. */
    fun needsPermission(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
        context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED

    /**
     * Blocking; [name] is already sanitized. A taken name becomes «name (2).ext». On Android 10+ scoped storage lets
     * the app see only its own Downloads entries, so a clash with another app's file is renamed by MediaStore itself.
     */
    fun save(name: String, mime: String, reader: MultiPartReader): Boolean {
        if (needsPermission()) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) saveMediaStore(name, mime, reader) else saveLegacy(name, mime, reader)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun saveMediaStore(name: String, mime: String, reader: MultiPartReader): Boolean {
        val r = context.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        var uri: Uri? = null
        return runCatching {
            val unique = uniqueName(name) { n ->
                r.query(collection, arrayOf(MediaStore.MediaColumns._ID),
                    "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(n, DIR), null)
                    ?.use { it.count > 0 } ?: false
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, unique)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, DIR)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            uri = r.insert(collection, values) ?: return false
            r.openOutputStream(uri!!)?.use { copy(reader, it) } ?: error("no output stream")
            r.update(uri!!, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            true
        }.getOrElse {
            uri?.let { u -> runCatching { r.delete(u, null, null) } }
            false
        }
    }

    private fun saveLegacy(name: String, mime: String, reader: MultiPartReader): Boolean {
        @Suppress("DEPRECATION")
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        var f: File? = null
        return runCatching {
            dir.mkdirs()
            f = File(dir, uniqueName(name) { File(dir, it).exists() })
            f!!.outputStream().use { copy(reader, it) }
            MediaScannerConnection.scanFile(context, arrayOf(f!!.path), arrayOf(mime), null)
            true
        }.getOrElse {
            f?.delete()
            false
        }
    }

    private fun copy(reader: MultiPartReader, out: OutputStream) {
        val buf = ByteArray(STEP)
        var pos = 0L
        while (true) {
            val n = reader.read(pos, buf)
            if (n < 0) break
            out.write(buf, 0, n)
            pos += n
        }
        check(pos == reader.size) { "short copy" }
    }

    companion object {
        private const val STEP = 1 shl 20
        /** RELATIVE_PATH as MediaStore stores it (trailing slash). */
        private val DIR = Environment.DIRECTORY_DOWNLOADS + "/"

        /** «name.ext», then «name (2).ext», «name (3).ext»…; a leading dot is part of the name. */
        fun uniqueName(name: String, taken: (String) -> Boolean): String {
            if (!taken(name)) return name
            val dot = name.lastIndexOf('.')
            val (base, ext) = if (dot > 0) name.substring(0, dot) to name.substring(dot) else name to ""
            for (i in 2..9999) {
                val n = "$base ($i)$ext"
                if (!taken(n)) return n
            }
            return "$base (${System.currentTimeMillis()})$ext"
        }
    }
}
