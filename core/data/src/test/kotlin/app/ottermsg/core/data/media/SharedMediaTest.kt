package app.ottermsg.core.data.media

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.proto.v1.FileShare
import app.ottermsg.proto.v1.Location
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale

/** D149: photos, files, links and places of one chat, with counts, recent previews and month sections. */
@RunWith(RobolectricTestRunner::class)
class SharedMediaTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), OtterDatabase::class.java).build()
    private val media = SharedMedia(db)

    @After fun tearDown() = db.close()

    private var n = 0
    private fun msg(cid: Long, kind: Int, body: String = "", data: ByteArray? = null, outgoing: Boolean = false): Long = runBlocking {
        n++
        db.messageDao().insert(MessageEntity(messageId = ByteArray(16) { n.toByte() }, conversationId = cid, senderId = ByteArray(16) { 1 },
            outgoing = outgoing, sentMs = n * 1000L, receivedMs = n * 1000L, body = body, status = MessageStatus.DELIVERED, kind = kind,
            systemData = data))
    }
    private fun share(original: Boolean, caption: String = "") =
        FileShare.newBuilder().setName("a.pdf").setSize(10).setOriginalPhoto(original).setCaption(caption).build().toByteArray()
    private fun loc(live: Int) = Location.newBuilder().setLatE7(557_539_000).setLonE7(376_208_000).setLivePeriodS(live).build().toByteArray()

    @Test fun photosAreCompressedAndOriginalPhotosFilesTheRest() = runBlocking<Unit> {
        val photo = msg(7, MessageKind.PHOTO)
        val file = msg(7, MessageKind.FILE, data = share(false))
        val original = msg(7, MessageKind.FILE, data = share(true), outgoing = true)
        val invalid = msg(7, MessageKind.FILE) // an unreadable share stays a file
        msg(8, MessageKind.PHOTO); msg(8, MessageKind.FILE, data = share(false))
        val deleted = msg(7, MessageKind.PHOTO); db.messageDao().delete(deleted)

        val photos = media.observePhotos(7).first()
        assertEquals(listOf(original, photo), photos.map { it.localId })
        assertEquals(listOf(MediaItem.Kind.ORIGINAL, MediaItem.Kind.PHOTO), photos.map { it.kind })
        assertTrue(photos[0].outgoing)
        assertEquals(listOf(invalid, file), media.observeFiles(7).first().map { it.localId })
    }

    @Test fun placesCarryCoordinatesAndLive() = runBlocking<Unit> {
        val pin = msg(7, MessageKind.LOCATION, data = loc(0))
        val live = msg(7, MessageKind.LOCATION, data = loc(900))
        msg(8, MessageKind.LOCATION, data = loc(0))
        val places = media.observePlaces(7).first()
        assertEquals(listOf(live, pin), places.map { it.localId })
        assertEquals(listOf(true, false), places.map { it.live })
        assertEquals(557_539_000, places[1].latE7)
        assertEquals(376_208_000, places[1].lonE7)
        // the live map is focused by the message id (Task 13)
        assertEquals(ByteArray(16) { pin.toByte() }.toList(), places[1].messageId.toList())
    }

    @Test fun linksAreEveryUrlAndUsernameOccurrenceNewestFirst() = runBlocking<Unit> {
        val text = msg(7, MessageKind.TEXT, "см. https://example.org/a?b=1 и @boris_m")
        msg(7, MessageKind.TEXT, "javascript:alert(1) file:///etc/passwd content://x/y mail@example.org")
        val trimmed = msg(7, MessageKind.TEXT, "(смотри http://x.y/z).")
        val photo = msg(7, MessageKind.PHOTO, "подпись HTTPS://Example.org/P и https://example.org/a?b=1")
        val file = msg(7, MessageKind.FILE, "@vera_k", data = share(false, "@vera_k"))
        msg(7, MessageKind.LOCATION, "https://geo.example/1", data = loc(0))
        msg(8, MessageKind.TEXT, "https://other.example")
        val deleted = msg(7, MessageKind.TEXT, "https://gone.example"); db.messageDao().delete(deleted)

        val links = media.observeLinks(7).first()
        assertEquals(listOf(file, photo, photo, trimmed, text, text), links.map { it.localId })
        assertEquals(listOf("@vera_k", "HTTPS://Example.org/P", "https://example.org/a?b=1", "http://x.y/z",
            "https://example.org/a?b=1", "@boris_m"), links.map { it.text })
        assertEquals(listOf(null, "https://Example.org/P", "https://example.org/a?b=1", "http://x.y/z", "https://example.org/a?b=1", null),
            links.map { it.url })
        assertEquals(listOf("@vera_k", null, null, null, null, "@boris_m"), links.map { it.username })
        assertEquals("см. https://example.org/a?b=1 и @boris_m", links.last().snippet)
    }

    @Test fun textLinksIgnoreOtherSchemesAndTrimPunctuation() {
        assertEquals(emptyList<String>(), TextLinks.find("javascript:alert(1) file:///a content://b/c ftp://d.e mail@example.org"))
        assertEquals(listOf("http://x.y/z"), TextLinks.find("http://x.y/z)."))
        assertEquals(listOf("https://example.org/a?b=1", "@boris_m"), TextLinks.find("см. https://example.org/a?b=1 и @boris_m"))
        assertEquals(listOf("@anna_b", "https://x.org/q"), TextLinks.find("@anna_b, https://x.org/q!"))
        assertEquals(listOf("https://x.org/@user"), TextLinks.find("https://x.org/@user")) // a path, not a mention
        assertEquals(listOf("https://en.wikipedia.org/wiki/Foo_(bar)"), TextLinks.find("https://en.wikipedia.org/wiki/Foo_(bar)"))
        assertEquals(listOf("https://en.wikipedia.org/wiki/Foo_(bar)"), TextLinks.find("(https://en.wikipedia.org/wiki/Foo_(bar))."))
        assertEquals(listOf("http://x.y/z"), TextLinks.find("(see http://x.y/z)."))
        assertEquals(listOf("https://пример.рф/путь"), TextLinks.find("https://пример.рф/путь,"))
    }

    @Test fun countsAndRecent() = runBlocking<Unit> {
        assertEquals(SharedCounts(0, 0, 0, 0), media.observeCounts(7).first())
        assertEquals(emptyList<SharedItem>(), media.observeRecent(7, 4).first())
        val f1 = msg(7, MessageKind.FILE, data = share(false))
        val p1 = msg(7, MessageKind.PHOTO, "https://a.example @boris_m")
        val f2 = msg(7, MessageKind.FILE, data = share(false))
        msg(7, MessageKind.LOCATION, data = loc(0))
        msg(8, MessageKind.PHOTO)
        assertEquals(SharedCounts(1, 2, 2, 1), media.observeCounts(7).first())
        assertEquals(6, media.observeCounts(7).first().total)
        // photos first, then the newest files fill the row
        assertEquals(listOf(p1, f2, f1), media.observeRecent(7, 4).first().map { it.localId })
        assertTrue(media.observeRecent(7, 4).first()[0] is MediaItem)
        val p2 = msg(7, MessageKind.PHOTO); val p3 = msg(7, MessageKind.FILE, data = share(true)); val p4 = msg(7, MessageKind.PHOTO)
        assertEquals(listOf(p4, p3, p2, p1), media.observeRecent(7, 4).first().map { it.localId })
    }

    @Test fun flowsFollowInsertsAndDeletes() = runBlocking<Unit> {
        val photo = msg(7, MessageKind.PHOTO, "https://a.example")
        val photos = media.observePhotos(7)
        val counts = media.observeCounts(7)
        assertEquals(listOf(photo), photos.first().map { it.localId })
        val file = msg(7, MessageKind.FILE, data = share(false))
        val place = msg(7, MessageKind.LOCATION, data = loc(0))
        assertEquals(SharedCounts(1, 1, 1, 1), counts.first())
        assertEquals(listOf(file), media.observeFiles(7).first().map { it.localId })
        assertEquals(listOf(place), media.observePlaces(7).first().map { it.localId })
        db.messageDao().delete(photo)
        assertEquals(emptyList<Long>(), photos.first().map { it.localId })
        assertEquals(SharedCounts(0, 1, 0, 1), counts.first())
        assertEquals(listOf(file), media.observeRecent(7, 4).first().map { it.localId })
        assertEquals(emptyList<LinkItem>(), media.observeLinks(7).first())
    }

    /** One collector sees every change: an insert and a delete each give a new emission. */
    @Test fun aCollectorSeesInsertAndDelete() = runBlocking<Unit> {
        val seen = java.util.concurrent.LinkedBlockingQueue<SharedCounts>()
        val job = launch(kotlinx.coroutines.Dispatchers.Default) { media.observeCounts(7).collect { seen.put(it) } }
        assertEquals(SharedCounts(0, 0, 0, 0), seen.poll(5, java.util.concurrent.TimeUnit.SECONDS))
        val p = msg(7, MessageKind.PHOTO)
        assertEquals(SharedCounts(1, 0, 0, 0), seen.poll(5, java.util.concurrent.TimeUnit.SECONDS))
        db.messageDao().delete(p)
        assertEquals(SharedCounts(0, 0, 0, 0), seen.poll(5, java.util.concurrent.TimeUnit.SECONDS))
        job.cancel()
    }

    @Test fun byMonthMakesCapitalisedStandaloneSections() {
        fun ms(y: Int, m: Int, d: Int) = LocalDateTime.of(y, m, d, 12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val items = listOf(FileItem(3, ms(2026, 11, 20), ByteArray(0), false), FileItem(2, ms(2026, 11, 1), ByteArray(0), false),
            FileItem(1, ms(2026, 10, 31), ByteArray(0), true))
        val ru = byMonth(items, ZoneOffset.UTC, Locale.forLanguageTag("ru"))
        assertEquals(listOf("Ноябрь 2026", "Октябрь 2026"), ru.map { it.title })
        assertEquals(listOf(listOf(3L, 2L), listOf(1L)), ru.map { s -> s.items.map { it.localId } })
        assertEquals(listOf("November 2026", "October 2026"), byMonth(items, ZoneOffset.UTC, Locale.ENGLISH).map { it.title })
        // the zone decides the month: 31 Oct 23:30 UTC is already November in Tokyo
        val late = LocalDateTime.of(2026, 10, 31, 23, 30).toInstant(ZoneOffset.UTC).toEpochMilli()
        assertEquals(listOf("Ноябрь 2026"), byMonth(listOf(FileItem(1, late, ByteArray(0), false)),
            java.time.ZoneId.of("Asia/Tokyo"), Locale.forLanguageTag("ru")).map { it.title })
    }
}
