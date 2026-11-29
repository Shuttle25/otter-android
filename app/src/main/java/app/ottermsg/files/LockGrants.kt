package app.ottermsg.files

import app.ottermsg.core.data.security.AppLock

/**
 * D147/D121: when apps given a file lose their read grants. Only the app lock revokes them (leaving a chat does not:
 * that would cut off the viewer the file was just handed to); descriptors already open keep reading. Never revoked
 * when the lock engages in the background, because with «Сразу» that is exactly the hand-off to the viewer.
 */
class LockGrants(private val lock: AppLock, private val revoke: () -> Unit) {
    /** Process start, after [AppLock.init]: grants of an earlier process may outlive it. */
    fun afterInit() { if (lock.enabled.value) revoke() }
    fun onStop() = lock.onBackground()
    /** Back on the screen: the lock screen shows, so the grants go. */
    fun onStart() {
        lock.onForeground() // synchronous: no chat frame before the lock
        if (lock.locked.value) revoke()
    }
    /** The lock was just turned on. */
    fun turnedOn() = revoke()
}
