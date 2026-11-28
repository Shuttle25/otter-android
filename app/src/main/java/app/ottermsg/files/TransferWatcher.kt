package app.ottermsg.files

import android.content.Context
import app.ottermsg.core.database.OtterDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.logging.Level
import java.util.logging.Logger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * D148: starts [FileTransferService] when FILE parts begin to move (photos never do); the service stops itself. A start
 * Android refuses (app in the background) leaves the transfers to the leases already held.
 */
@Singleton
class TransferWatcher @Inject constructor(@ApplicationContext private val context: Context, private val db: OtterDatabase) {
    /** Test seam. */
    internal var start: (Context) -> Unit = FileTransferService::start

    suspend fun run() {
        db.attachmentDao().observeActiveFileTransfers().map { it.isNotEmpty() }.distinctUntilChanged().collect { moving ->
            if (!moving) return@collect
            try { start(context) }
            catch (e: IllegalStateException) { log.log(Level.WARNING, "transfer service not started", e) } // ForegroundServiceStartNotAllowedException is one
            catch (e: SecurityException) { log.log(Level.WARNING, "transfer service not started", e) }
        }
    }

    private companion object { val log: Logger = Logger.getLogger("TransferWatcher") }
}
