package app.ottermsg.files

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.model.AttachmentState
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.TransferStall
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/** D148: the watcher starts the transfer service when FILE parts begin to move; photos never do. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TransferWatcherTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(app, OtterDatabase::class.java).allowMainThreadQueries().build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val starts = AtomicInteger()

    private val link = FakeTransferLink()

    @After fun tearDown() { scope.cancel(); db.close(); FileTransferService.running.value = false; FileTransferService.parked.value = false }

    private fun watch(start: (Context) -> Unit = { starts.incrementAndGet() }): TransferWatcher {
        val w = TransferWatcher(app, db, link).also { it.start = start; it.lifecycle = { null } }
        scope.launch { w.run() }
        return w
    }

    @Test fun movingFilePartStartsTheService() {
        watch(start = { FileTransferService.start(it); starts.incrementAndGet() })
        TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        TransferRows.until(what = "started") { starts.get() == 1 }
        assertEquals(FileTransferService::class.java.name, shadowOf(app).nextStartedService.component!!.className)
    }

    @Test fun queuedDownloadStartsTheService() {
        watch()
        TransferRows.file(db, outgoing = false, AttachmentState.QUEUED)
        TransferRows.until(what = "started") { starts.get() == 1 }
    }

    @Test fun startsAgainOnlyAfterAllEnded() {
        watch()
        val a = TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        TransferRows.until(what = "first start") { starts.get() == 1 }
        val b = TransferRows.file(db, outgoing = false, AttachmentState.QUEUED)
        TransferRows.setState(db, a, AttachmentState.UPLOADED)
        Thread.sleep(600)
        assertEquals("still moving: no second start", 1, starts.get())
        TransferRows.setState(db, b, AttachmentState.DOWNLOADED)
        Thread.sleep(600)
        TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        TransferRows.until(what = "second start") { starts.get() == 2 }
    }

    /** Chunks landing every ~50 ms re-emit the same "moving" value; the debounce must not restart on each and starve. */
    @Test fun startsWhileChunksKeepLanding() {
        watch()
        val id = TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val chunks = Thread {
            var n = 0
            while (!stop.get()) { TransferRows.setDoneChunks(db, id, ++n); Thread.sleep(50) }
        }.apply { start() }
        try {
            Thread.sleep(1_500)
            assertEquals("started once while chunks land", 1, starts.get())
        } finally { stop.set(true); chunks.join() }
    }

    @Test fun photosAloneNeverStartTheService() {
        watch()
        TransferRows.insert(db, MessageKind.PHOTO, true, AttachmentState.UPLOADING)
        TransferRows.insert(db, MessageKind.PHOTO, false, AttachmentState.QUEUED)
        Thread.sleep(300)
        assertEquals(0, starts.get())
        TransferRows.file(db, outgoing = true, AttachmentState.UPLOADED)
        Thread.sleep(600)
        assertEquals(0, starts.get())
    }

    @Test fun refusedStartIsLoggedAndWatchingGoesOn() {
        val tries = AtomicInteger()
        watch(start = { tries.incrementAndGet(); throw IllegalStateException("ForegroundServiceStartNotAllowedException") })
        val a = TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        TransferRows.until(what = "first try") { tries.get() == 1 }
        TransferRows.setState(db, a, AttachmentState.UPLOADED)
        Thread.sleep(600)
        TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        TransferRows.until(what = "second try") { tries.get() == 2 }
    }

    @Test fun stalledPartsDoNotStartTheService() {
        watch()
        val id = TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        TransferRows.until(what = "started") { starts.get() == 1 }
        TransferRows.setAttempts(db, id, TransferStall.ATTEMPTS)
        Thread.sleep(600)
        val other = TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        TransferRows.setAttempts(db, other, TransferStall.ATTEMPTS)
        Thread.sleep(600)
        assertEquals("stalled parts never count as moving", 1, starts.get())
        TransferRows.setAttempts(db, id, 0) // a chunk went through
        TransferRows.until(what = "started again") { starts.get() == 2 }
    }

    @Test fun refusedStartIsRetriedWhenTheAppComesToTheForeground() {
        val tries = AtomicInteger()
        var refuse = true
        val w = watch(start = { tries.incrementAndGet(); if (refuse) throw IllegalStateException("ForegroundServiceStartNotAllowedException") })
        TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        TransferRows.until(what = "refused") { tries.get() == 1 }
        refuse = false
        Thread.sleep(600)
        assertEquals(1, tries.get())
        w.onForeground()
        TransferRows.until(what = "started on foreground") { tries.get() == 2 }
    }

    @Test fun runningServiceIsNotStartedAgainButRestartedIfItStopsWhileMoving() {
        watch()
        TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        TransferRows.until(what = "started") { starts.get() == 1 }
        FileTransferService.running.value = true
        Thread.sleep(300)
        TransferRows.file(db, outgoing = false, AttachmentState.QUEUED)
        Thread.sleep(600)
        assertEquals(1, starts.get())
        FileTransferService.running.value = false // e.g. it saw the list empty just before the new part arrived
        TransferRows.until(what = "restarted") { starts.get() == 2 }
    }

    /** A service that stopped because the connection stayed down isn't restarted while it is still down. */
    @Test fun parkedServiceWaitsForTheForeground() {
        link.connected.value = false
        FileTransferService.parked.value = true
        val w = watch()
        TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        Thread.sleep(600)
        assertEquals(0, starts.get())
        w.onForeground()
        TransferRows.until(what = "started on foreground") { starts.get() == 1 }
        assertEquals(false, FileTransferService.parked.value)
    }

    @Test fun parkedServiceStartsAgainWhenTheConnectionIsBack() {
        link.connected.value = false
        FileTransferService.parked.value = true
        watch()
        TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        Thread.sleep(600)
        assertEquals(0, starts.get())
        link.connected.value = true // e.g. a push woke the engine
        TransferRows.until(what = "started when online") { starts.get() == 1 }
    }

    /** The offline timer may park the service just after Online cleared it: parked while Online is cleared again. */
    @Test fun parkedWhileOnlineIsClearedAndTheServiceStarts() {
        watch()
        TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        TransferRows.until(what = "started") { starts.get() == 1 }
        FileTransferService.running.value = true
        Thread.sleep(300)
        FileTransferService.parked.value = true // the race: set after the watcher saw Online
        FileTransferService.running.value = false
        TransferRows.until(what = "parked cleared") { !FileTransferService.parked.value }
        TransferRows.until(what = "started again") { starts.get() == 2 }
    }
}
