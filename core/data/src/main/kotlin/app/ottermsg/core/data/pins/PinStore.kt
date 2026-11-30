package app.ottermsg.core.data.pins

import app.ottermsg.core.database.entity.PinEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** What the chat screens need of pinned messages (D161); seam for ViewModel tests. Implemented by [PinRepository]. */
interface PinStore {
    /** The visible pins of chat [cid], newest first, at most 10. */
    fun observe(cid: Long): Flow<List<PinEntity>> = flowOf(emptyList())
    /** Pins message [localId] on this phone, or for everyone when [shared]. */
    suspend fun pin(localId: Long, shared: Boolean): Boolean = false
    /** Unpins message [localId]; a shared pin with [everyone] = false is only hidden on this phone. */
    suspend fun unpin(localId: Long, everyone: Boolean): Boolean = false

    companion object {
        val NONE = object : PinStore {}
    }
}
