package app.ottermsg.core.data.media

import app.ottermsg.core.data.sync.SyncEngine
import javax.inject.Inject

/** D148: the transfer service's hold on the node connection (only while file parts move). */
interface TransferLink { fun acquire(); fun release() }

/** Lazy like [app.ottermsg.core.data.calls.SyncCallLink]: no cycle through the engine; release is idempotent (a set). */
class EngineTransferLink @Inject constructor(private val engine: dagger.Lazy<SyncEngine>) : TransferLink {
    override fun acquire() = engine.get().acquire(TAG)
    override fun release() = engine.get().release(TAG)
    companion object { const val TAG = "transfer" }
}
