package app.ottermsg.core.data

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.testing.TestLifecycleOwner
import app.ottermsg.core.data.sync.ForegroundSync
import app.ottermsg.core.data.sync.ForegroundSyncObserver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** DSK1: the lifecycle adapter forwards ON_START / ON_STOP to the shared ForegroundSync. */
@RunWith(RobolectricTestRunner::class)
class ForegroundSyncObserverTest {
    @Test fun startAndStopAreForwarded() {
        var starts = 0
        val sync = ForegroundSync({ starts++ }, {}, CoroutineScope(Dispatchers.Unconfined))
        val owner = TestLifecycleOwner(Lifecycle.State.CREATED)
        owner.lifecycle.addObserver(ForegroundSyncObserver(sync))
        owner.handleLifecycleEvent(Lifecycle.Event.ON_START)
        assertEquals(1, starts)
        assertEquals(true, sync.isVisibleForTest())
        owner.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        assertEquals(false, sync.isVisibleForTest())
    }
}
