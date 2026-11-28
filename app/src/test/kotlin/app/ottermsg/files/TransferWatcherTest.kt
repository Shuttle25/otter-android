package app.ottermsg.files

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.model.AttachmentState
import app.ottermsg.core.database.model.MessageKind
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

    @After fun tearDown() { scope.cancel(); db.close() }

    private fun watch(start: (Context) -> Unit = { starts.incrementAndGet() }) {
        val w = TransferWatcher(app, db).also { it.start = start }
        scope.launch { w.run() }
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
        Thread.sleep(200)
        assertEquals("still moving: no second start", 1, starts.get())
        TransferRows.setState(db, b, AttachmentState.DOWNLOADED)
        Thread.sleep(200)
        TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        TransferRows.until(what = "second start") { starts.get() == 2 }
    }

    @Test fun photosAloneNeverStartTheService() {
        watch()
        TransferRows.insert(db, MessageKind.PHOTO, true, AttachmentState.UPLOADING)
        TransferRows.insert(db, MessageKind.PHOTO, false, AttachmentState.QUEUED)
        Thread.sleep(300)
        assertEquals(0, starts.get())
        TransferRows.file(db, outgoing = true, AttachmentState.UPLOADED)
        Thread.sleep(200)
        assertEquals(0, starts.get())
    }

    @Test fun refusedStartIsLoggedAndWatchingGoesOn() {
        val tries = AtomicInteger()
        watch(start = { tries.incrementAndGet(); throw IllegalStateException("ForegroundServiceStartNotAllowedException") })
        val a = TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        TransferRows.until(what = "first try") { tries.get() == 1 }
        TransferRows.setState(db, a, AttachmentState.UPLOADED)
        Thread.sleep(200)
        TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        TransferRows.until(what = "second try") { tries.get() == 2 }
    }
}
