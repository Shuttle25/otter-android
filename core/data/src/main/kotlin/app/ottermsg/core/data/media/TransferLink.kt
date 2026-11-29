package app.ottermsg.core.data.media

import app.ottermsg.core.data.sync.SyncEngine
import app.ottermsg.core.network.ConnectionState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/**
 * D148: the transfer service's hold on the node connection (only while file parts move), and whether that connection
 * is up (offline, parts never stall, so the service lets go on its own).
 */
interface TransferLink { fun acquire(); fun release(); fun online(): Flow<Boolean> }

/** Lazy like [app.ottermsg.core.data.calls.SyncCallLink]: no cycle through the engine; release is idempotent (a set). */
class EngineTransferLink @Inject constructor(private val engine: dagger.Lazy<SyncEngine>) : TransferLink {
    override fun acquire() = engine.get().acquire(TAG)
    override fun release() = engine.get().release(TAG)
    override fun online(): Flow<Boolean> = engine.get().connection.map { it is ConnectionState.Online }.distinctUntilChanged()
    companion object { const val TAG = "transfer" }
}
