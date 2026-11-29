package app.ottermsg.core.data.sync

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/** DSK1: the phone's process lifecycle drives the shared [ForegroundSync]. */
class ForegroundSyncObserver(private val sync: ForegroundSync) : DefaultLifecycleObserver {
    override fun onStart(owner: LifecycleOwner) = sync.foreground()
    override fun onStop(owner: LifecycleOwner) = sync.background()
}
