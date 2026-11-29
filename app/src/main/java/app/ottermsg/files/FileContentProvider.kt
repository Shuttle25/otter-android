package app.ottermsg.files

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import app.ottermsg.core.data.media.FileNames
import app.ottermsg.core.data.media.mimeFor
import app.ottermsg.core.data.media.FileReaders
import app.ottermsg.core.data.media.MediaFiles
import app.ottermsg.core.data.media.MultiPartReader
import app.ottermsg.core.database.OtterDatabase
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.runBlocking
import java.io.FileNotFoundException

/**
 * D147: the plaintext of a stored file for another app, decrypted on demand through a proxy descriptor; nothing is
 * written to disk. `content://<pkg>.filecontent/<localId>/<name>`, read only, reachable only through a per-intent grant.
 */
class FileContentProvider : ContentProvider() {
    @EntryPoint @InstallIn(SingletonComponent::class)
    interface Deps { fun db(): OtterDatabase; fun files(): MediaFiles }

    /** Test seam (Robolectric tests run on a plain Application without Hilt). */
    internal var deps: Deps? = null
    private fun deps(): Deps = deps ?: EntryPointAccessors.fromApplication(context!!, Deps::class.java)
    /** One thread for all open descriptors: reads are serialized (fine for one viewer at a time), never on the main thread. */
    private val thread by lazy { HandlerThread("otter-files").apply { start() } }

    override fun onCreate() = true

    override fun getType(uri: Uri): String? = localId(uri)?.let { FileNames.mimeFor(FileNames.sanitize(uri.lastPathSegment!!)) }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("read only")
        val id = localId(uri) ?: throw FileNotFoundException("bad uri")
        val d = deps()
        val reader = runBlocking { FileReaders.open(d.db(), d.files(), id) } ?: throw FileNotFoundException("not available")
        return try {
            context!!.getSystemService(StorageManager::class.java)
                .openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, PlainCallback(reader), Handler(thread.looper))
        } catch (e: Exception) {
            reader.close()
            throw FileNotFoundException("proxy: ${e.message}")
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor {
        val cols = (projection ?: COLUMNS).filter { it in COLUMNS }.toTypedArray()
        val id = localId(uri) ?: return MatrixCursor(cols)
        val share = runBlocking { FileReaders.share(deps().db().messageDao().get(id)) } ?: return MatrixCursor(cols)
        return MatrixCursor(cols).apply {
            addRow(cols.map { if (it == OpenableColumns.DISPLAY_NAME) share.name else share.size }.toTypedArray())
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0

    companion object {
        private val COLUMNS = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)

        /** Exactly `/<positive id>/<name>`; anything else is refused. */
        fun localId(uri: Uri): Long? = uri.pathSegments.takeIf { it.size == 2 && it[1].isNotEmpty() }?.get(0)
            ?.takeIf { s -> s.all { it in '0'..'9' } }?.toLongOrNull()?.takeIf { it > 0 }

        /**
         * Every grant on this provider (sub-paths included). Called only by the app lock ([LockGrants]), never on leaving
         * a chat, which would cut off the viewer; descriptors already open keep reading.
         */
        fun revokeAll(context: Context) {
            context.revokeUriPermission(Uri.parse("content://${FileReaders.authority(context.packageName)}"),
                Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}

/** Decrypts the requested range for the proxy descriptor; a damaged part reads as EIO. */
class PlainCallback(private val reader: MultiPartReader) : ProxyFileDescriptorCallback() {
    override fun onGetSize(): Long = reader.size
    override fun onRead(offset: Long, size: Int, data: ByteArray): Int =
        try { reader.read(offset, data, size).coerceAtLeast(0) } catch (e: Exception) { throw ErrnoException("read", OsConstants.EIO) }
    override fun onRelease() = reader.close()
}
