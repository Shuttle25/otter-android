package app.ottermsg.files

import app.ottermsg.core.data.security.AppLock
import app.ottermsg.core.data.security.FakeLockStore
import app.ottermsg.core.data.security.PinResult
import app.ottermsg.core.data.security.PlainHasher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** D147: only the app lock revokes file grants, and never while Otter is in the background (the viewer's hand-off). */
class LockGrantsTest {
    private val store = FakeLockStore()
    private var revokes = 0
    private fun grants(lock: AppLock) = LockGrants(lock) { revokes++ }

    @Test fun lockOffNeverRevokes() = runBlocking {
        val lock = AppLock(store, { 1_000L }, PlainHasher).also { it.init() }
        val g = grants(lock)
        g.afterInit(); g.onStop(); g.onStart()
        assertEquals(0, revokes)
    }

    @Test fun immediateLockRevokesOnReturnNotOnLeaving() = runBlocking {
        store.setPinHash(PlainHasher.hash("1234".toCharArray()))
        store.setTimeoutMs(0)
        val lock = AppLock(store, { 1_000L }, PlainHasher).also { it.init() }
        val g = grants(lock)
        g.afterInit()
        assertEquals("process start with the lock on", 1, revokes)
        assertEquals(PinResult.Ok, lock.tryPin("1234".toCharArray()))
        g.onStop() // «Открыть в…» hands the file to a viewer: Otter goes to the background
        assertTrue(lock.locked.value)
        assertEquals("no revoke while the viewer opens the file", 1, revokes)
        g.onStart()
        assertEquals("the lock screen shows: grants gone", 2, revokes)
        g.turnedOn()
        assertEquals(3, revokes)
    }
}
