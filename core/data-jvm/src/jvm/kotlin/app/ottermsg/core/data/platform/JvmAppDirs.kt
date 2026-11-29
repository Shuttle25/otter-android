package app.ottermsg.core.data.platform

import java.io.File

/** DSK1: AppDirs under one root (tests; DSK2 passes the per-user data folder). */
class JvmAppDirs(root: File) : AppDirs {
    override val files = File(root, "files").apply { mkdirs() }
    override val cache = File(root, "cache").apply { mkdirs() }
    override val noBackup = File(root, "no_backup").apply { mkdirs() }
}
