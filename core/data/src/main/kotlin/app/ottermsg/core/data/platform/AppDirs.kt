package app.ottermsg.core.data.platform

import java.io.File

/** DSK1: where the engine keeps files. Phone: Context dirs; desktop: per-user app data folders. */
interface AppDirs {
    /** Private app data (Context.filesDir on the phone). */
    val files: File
    /** Disposable cache (Context.cacheDir). */
    val cache: File
    /** Never in OS backups (Context.noBackupFilesDir). */
    val noBackup: File
}
