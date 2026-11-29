package app.ottermsg.core.data.platform

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject

class AndroidAppDirs @Inject constructor(@ApplicationContext private val context: Context) : AppDirs {
    override val files: File get() = context.filesDir
    override val cache: File get() = context.cacheDir
    override val noBackup: File get() = context.noBackupFilesDir
    /** Until Task 5 moves file picking out of the engine. */ // DSK1 Task 5 removes this
    val resolver: android.content.ContentResolver get() = context.contentResolver
}
