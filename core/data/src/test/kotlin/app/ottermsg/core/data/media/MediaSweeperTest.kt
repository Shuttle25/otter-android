package app.ottermsg.core.data.media

import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.data.FakeNode
import app.ottermsg.core.data.TestClock
import app.ottermsg.core.data.TestGraph
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.model.AttachmentState
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.random.Random

/** D147: files a killed process left behind (strip, pick and camera copies, temps, unreferenced media) go at the next start. */
@RunWith(RobolectricTestRunner::class)
class MediaSweeperTest {
    private val clock = TestClock()
    private val g = TestGraph(FakeNode(clock::now), clock)
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @After fun tearDown() = g.close()

    private fun file(f: File, ageMs: Long): File = f.also {
        it.parentFile!!.mkdirs()
        it.writeBytes(Random.nextBytes(10))
        it.setLastModified(clock.now() - ageMs)
    }

    @Test fun oldOrphansGoReferencedAndFreshFilesStay() = runBlocking {
        val hour = MediaSweeper.AGE_MS
        val m = g.db.messageDao().insert(MessageEntity(messageId = Random.nextBytes(16), conversationId = 1, senderId = ByteArray(32),
            outgoing = false, sentMs = 1, receivedMs = 1, body = "", status = MessageStatus.DELIVERED, kind = MessageKind.FILE))
        val kept = g.files.newName()
        val downloading = g.files.newName()
        for ((i, n) in listOf(kept, downloading).withIndex())
            g.db.attachmentDao().insert(AttachmentEntity(messageLocalId = m, partIndex = i, blobKey = Random.nextBytes(32),
                key = ByteArray(32), digest = ByteArray(32), size = 10, mime = "application/pdf", width = 0, height = 0, thumb = null,
                file = n, state = AttachmentState.QUEUED))

        val referenced = file(g.files.file(kept), 2 * hour)
        val part = file(g.files.part(downloading), 2 * hour)
        val orphan = file(g.files.file(g.files.newName()), 2 * hour)
        val orphanPart = file(g.files.part(g.files.newName()), 2 * hour)
        val sealing = file(g.files.file(g.files.newName()), 60_000) // a send in progress: its rows don't exist yet
        val stripCopy = file(File(g.files.tempDir("strip"), g.files.newName()), 2 * hour)
        val freshCopy = file(File(g.files.tempDir("strip"), g.files.newName()), 60_000)
        val pickTemp = file(File(g.files.tempDir("pick"), "abc.img1234.strip"), 2 * hour)
        val picked = file(File(g.files.tempDir("pick"), "abc.img"), 2 * hour)
        val freshPicked = file(File(g.files.tempDir("pick"), "def.img"), 60_000)
        val shot = file(File(g.files.tempDir("camera"), "ghi.jpg"), 2 * hour)
        val freshShot = file(File(g.files.tempDir("camera"), "jkl.jpg"), 60_000)
        val filesTemp = file(File(ctx.filesDir, "x/IMG.jpg5678.strip"), 2 * hour)

        MediaSweeper(g.db, g.files, clock).sweep()

        listOf(orphan, orphanPart, stripCopy, pickTemp, picked, shot, filesTemp).forEach { assertFalse("${it.name} left", it.exists()) }
        listOf(referenced, part, sealing, freshCopy, freshPicked, freshShot).forEach { assertTrue("${it.name} deleted", it.exists()) }
        assertEquals(setOf(referenced.name, part.name, sealing.name), g.files.mediaDir.listFiles()!!.map { it.name }.toSet())
    }
}
