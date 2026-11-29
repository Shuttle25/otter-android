package app.ottermsg.files

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.ottermsg.core.database.OtterDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.logging.Level
import java.util.logging.Logger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * D148: starts [FileTransferService] whenever FILE parts move (photos and stalled parts never count) and no service
 * holds the lease: when they begin to move, when a service stopped while they still move, and when the app comes to
 * the foreground after Android refused a background start. The service stops itself. A service parked because the
 * connection stayed down ([FileTransferService.parked]) is started again only on the next app foreground or once the
 * connection is Online again (e.g. a push woke the engine); parked is never left set while Online. The wanted-start
 * value is deduplicated before the debounce: progress writes re-emit the same value and must not starve it.
 */
@Singleton
class TransferWatcher @Inject constructor(@ApplicationContext private val context: Context, private val db: OtterDatabase,
                                          private val link: app.ottermsg.core.data.media.TransferLink) {
    /** Test seams. */
    internal var start: (Context) -> Unit = FileTransferService::start
    internal var lifecycle: () -> Lifecycle? = { ProcessLifecycleOwner.get().lifecycle }

    /** Bumped on every app foreground: a start refused before may now go through. */
    private val foregrounds = MutableStateFlow(0)

    fun onForeground() { FileTransferService.parked.value = false; foregrounds.value++ }

    @OptIn(FlowPreview::class)
    suspend fun run() = coroutineScope {
        launch(Dispatchers.Main) {
            lifecycle()?.addObserver(object : DefaultLifecycleObserver { override fun onStart(owner: LifecycleOwner) = onForeground() })
        }
        // also when the offline timer parks the service just after Online was seen (parked while Online)
        launch { combine(link.online(), FileTransferService.parked) { on, p -> on && p }.filter { it }.collect { FileTransferService.parked.value = false } }
        // every chunk rewrites the row and Room re-emits: only changes may reach the debounce, or chunks landing
        // faster than DEBOUNCE_MS restart its timer forever and the service never starts
        val moving = db.attachmentDao().observeActiveFileTransfers().map { it.isNotEmpty() }.distinctUntilChanged()
        // a start is wanted (keyed by the foreground count) only while parts move without a running or parked service
        combine(moving, FileTransferService.running, foregrounds, FileTransferService.parked) { m, r, f, p -> if (m && !r && !p) f else null }
            .distinctUntilChanged().debounce(DEBOUNCE_MS).distinctUntilChanged().filterNotNull().collect { tryStart() }
    }

    private fun tryStart() {
        try { start(context) }
        catch (e: IllegalStateException) { log.log(Level.WARNING, "transfer service not started", e) } // ForegroundServiceStartNotAllowedException is one
        catch (e: SecurityException) { log.log(Level.WARNING, "transfer service not started", e) }
    }

    private companion object {
        const val DEBOUNCE_MS = 250L
        val log: Logger = Logger.getLogger("TransferWatcher")
    }
}
