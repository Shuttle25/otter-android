package app.ottermsg.files

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.model.AttachmentState
import app.ottermsg.core.database.model.TransferStall
import app.ottermsg.notify.Channels
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.io.File

/** D148: the transfer service holds the `transfer` lease only while FILE parts move. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "ru") // plain Application: OtterApp would open the real graph
class FileTransferServiceTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(app, OtterDatabase::class.java).allowMainThreadQueries().build()
    private val link = FakeTransferLink()
    private val store = FakeFileStore(db)
    private val nm = app.getSystemService(NotificationManager::class.java)

    @Before fun setUp() {
        Channels.create(app)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @After fun tearDown() { db.close(); FileTransferService.running.value = false; FileTransferService.parked.value = false }

    /** Types passed to startForeground (null: the no-type call); dataSync refused when [refuseDataSync]. */
    private val fgTypes = mutableListOf<Int?>()

    private fun service(intent: Intent? = null, refuse: Boolean = false, refuseDataSync: Boolean = false,
                        offlineStopMs: Long? = null): ServiceController<FileTransferService> {
        val c = Robolectric.buildService(FileTransferService::class.java, intent)
        if (offlineStopMs != null) c.get().offlineStopMs = offlineStopMs
        if (refuseDataSync) c.get().startForegroundCall = { _, t ->
            fgTypes += t
            if (t == ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) throw IllegalStateException("ForegroundServiceStartNotAllowedException")
        }
        c.get().deps = object : FileTransferService.Deps {
            override fun db() = this@FileTransferServiceTest.db
            override fun fileStore() = store
            override fun transferLink() = link
        }
        if (refuse) shadowOf(c.get()).setThrowInStartForeground(IllegalStateException("ForegroundServiceStartNotAllowedException"))
        return c.create().startCommand(0, 1)
    }

    private val mainLooper get() = shadowOf(android.os.Looper.getMainLooper())

    private fun shown(): Notification? = shadowOf(nm).getNotification(FileTransferService.ID)
    private fun title() = shown()?.extras?.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString()

    @Test fun uploadHoldsLeaseUntilLastPartEnds() {
        val id = TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING, AttachmentState.UPLOADING)
        val c = service()
        val s = shadowOf(c.get())
        assertEquals(FileTransferService.ID, s.lastForegroundNotificationId)
        assertTrue(link.held)
        assertEquals(1, link.acquires)
        TransferRows.until(what = "upload title") { title() == "Отправка файла · 35 %" }
        val n = shown()!!
        assertEquals(Channels.TRANSFERS, n.channelId)
        assertEquals("отчёт.pdf", n.extras.getCharSequence(NotificationCompat.EXTRA_TEXT).toString())
        assertEquals(1, n.actions.size)
        assertEquals("Отменить", n.actions[0].title.toString())

        TransferRows.setState(db, id, AttachmentState.UPLOADED)
        TransferRows.until(what = "released and stopped") { !link.held && s.isStoppedBySelf }
        assertTrue(s.isForegroundStopped)
        c.destroy()
        assertFalse("no keep-alive after the service is gone", link.held)
    }

    @Test fun downloadShowsDownloadTitle() {
        TransferRows.file(db, outgoing = false, AttachmentState.QUEUED)
        service()
        TransferRows.until(what = "download title") { title() == "Загрузка файла · 35 %" }
        assertTrue(link.held)
    }

    @Test fun anyEndStateEndsTheLease() {
        for (end in listOf(AttachmentState.FAILED, AttachmentState.UPLOAD_FAILED, AttachmentState.REMOTE, AttachmentState.GONE)) {
            val id = TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
            val c = service()
            assertTrue(link.held)
            TransferRows.setState(db, id, end)
            TransferRows.until(what = "released after state $end") { !link.held && shadowOf(c.get()).isStoppedBySelf }
            c.destroy()
        }
    }

    @Test fun deletedMessageEndsTheLease() {
        val id = TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        val c = service()
        kotlinx.coroutines.runBlocking { db.attachmentDao().deleteForMessage(id); db.messageDao().delete(id) }
        TransferRows.until(what = "released") { !link.held && shadowOf(c.get()).isStoppedBySelf }
    }

    @Test fun nothingMovingStopsAtOnce() {
        TransferRows.file(db, outgoing = true, AttachmentState.UPLOADED)
        val c = service()
        TransferRows.until(what = "released and stopped") { !link.held && shadowOf(c.get()).isStoppedBySelf }
    }

    @Test fun cancelCallsFileStoreForThatFile() {
        val id = TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        val c = service()
        TransferRows.until(what = "shown") { shown()?.actions?.isNotEmpty() == true }
        val cancel = shadowOf(shown()!!.actions[0].actionIntent).savedIntent
        assertEquals(FileTransferService::class.java.name, cancel.component!!.className)
        c.withIntent(cancel).startCommand(0, 2)
        TransferRows.until(what = "cancelled") { store.cancelled == listOf(id) }
    }

    @Test fun refusedForegroundTakesNoLease() {
        TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        val c = service(refuse = true)
        TransferRows.until(what = "stopped") { shadowOf(c.get()).isStoppedBySelf }
        assertEquals(0, link.acquires)
        assertFalse(link.held)
    }

    @Test fun timeoutStopsCleanly() {
        TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        val c = service()
        assertTrue(link.held)
        c.get().onTimeout(1, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        assertFalse(link.held)
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
        c.destroy()
        assertFalse(link.held)
    }

    @Test fun stalledPartReleasesTheLease() {
        val id = TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        val c = service()
        assertTrue(link.held)
        assertTrue(FileTransferService.running.value)
        TransferRows.setAttempts(db, id, TransferStall.ATTEMPTS) // offline / node unreachable: deep in backoff
        TransferRows.until(what = "released and stopped") { !link.held && shadowOf(c.get()).isStoppedBySelf }
        assertFalse(FileTransferService.running.value)
    }

    @Test fun offlineDefaultIsOneMinute() = assertEquals(60_000L, FileTransferService.OFFLINE_STOP_MS)

    /** Owner rule: offline never stalls the parts (no attempts), so the lease must end on its own. */
    @Test fun connectionDownForTheWholeWindowReleasesAndStops() {
        TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        link.connected.value = false
        val c = service(offlineStopMs = 300)
        assertTrue(link.held)
        TransferRows.until(what = "watching the connection") { true }
        mainLooper.idleFor(java.time.Duration.ofMillis(200))
        assertTrue("not yet", link.held)
        mainLooper.idleFor(java.time.Duration.ofMillis(200))
        TransferRows.until(what = "released and stopped") { !link.held && shadowOf(c.get()).isStoppedBySelf }
        assertFalse(FileTransferService.running.value)
        assertTrue("watcher must not restart it at once", FileTransferService.parked.value)
    }

    @Test fun shortDropKeepsTheLease() {
        TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        val c = service(offlineStopMs = 400)
        link.connected.value = false
        TransferRows.until(what = "dropped") { true }
        mainLooper.idleFor(java.time.Duration.ofMillis(300))
        link.connected.value = true
        TransferRows.until(what = "back") { true }
        mainLooper.idleFor(java.time.Duration.ofMillis(1000))
        assertTrue(link.held)
        assertFalse(shadowOf(c.get()).isStoppedBySelf)
        assertFalse(FileTransferService.parked.value)
    }

    @Test fun nothingIsPostedAfterStop() {
        val id = TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        val c = service()
        TransferRows.until(what = "shown") { title() == "Отправка файла · 35 %" }
        TransferRows.setState(db, id, AttachmentState.UPLOADED)
        TransferRows.until(what = "stopped") { shadowOf(c.get()).isStoppedBySelf }
        nm.cancelAll()
        TransferRows.file(db, outgoing = false, AttachmentState.QUEUED) // the dying service still sees this
        val end = System.currentTimeMillis() + 300
        while (System.currentTimeMillis() < end) { shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5) }
        assertEquals(null, shown())
        assertFalse(link.held)
    }

    @Test fun oneArgumentTimeoutStopsCleanly() {
        TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        val c = service()
        assertTrue(link.held)
        @Suppress("DEPRECATION") c.get().onTimeout(1)
        assertFalse(link.held)
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
        assertFalse(FileTransferService.running.value)
    }

    @Test fun shortServiceFallbackTakesNoLease() {
        TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        val c = service(refuseDataSync = true)
        assertEquals(listOf<Int?>(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE), fgTypes)
        TransferRows.until(what = "stopped") { shadowOf(c.get()).isStoppedBySelf }
        assertEquals(0, link.acquires)
        assertFalse(FileTransferService.running.value)
    }

    @Config(sdk = [33])
    @Test fun beforeAndroid14TheNoTypeCallSatisfiesTheStart() {
        TransferRows.file(db, outgoing = true, AttachmentState.UPLOADING)
        val c = service(refuseDataSync = true)
        assertEquals(listOf<Int?>(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, null), fgTypes)
        TransferRows.until(what = "stopped") { shadowOf(c.get()).isStoppedBySelf }
        assertEquals(0, link.acquires)
    }

    @Test fun channelIsQuiet() {
        val ch = nm.getNotificationChannel(Channels.TRANSFERS)
        assertEquals("Передача файлов", ch.name.toString())
        assertEquals(NotificationManager.IMPORTANCE_LOW, ch.importance)
    }

    @Test fun manifestDeclaresDataSyncService() {
        val m = File("src/main/AndroidManifest.xml").readText()
        assertTrue(m.contains("android.permission.FOREGROUND_SERVICE_DATA_SYNC"))
        assertTrue(Regex("""\.files\.FileTransferService"\s+android:exported="false"\s+android:foregroundServiceType="dataSync\|shortService"""").containsMatchIn(m))
    }
}
