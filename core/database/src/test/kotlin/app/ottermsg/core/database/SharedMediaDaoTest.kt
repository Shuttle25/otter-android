package app.ottermsg.core.database

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** D149: the shared media queries list one chat's items of the right kinds, newest first; deleted rows are gone. */
@RunWith(RobolectricTestRunner::class)
class SharedMediaDaoTest {
    private lateinit var db: OtterDatabase

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), OtterDatabase::class.java)
            .allowMainThreadQueries().build()
    }
    @After fun tearDown() = db.close()

    private suspend fun msg(n: Int, cid: Long, kind: Int, body: String = "", sentMs: Long = n.toLong()): Long =
        db.messageDao().insert(MessageEntity(messageId = ByteArray(16) { n.toByte() }, conversationId = cid, senderId = ByteArray(16) { 1 },
            outgoing = false, sentMs = sentMs, receivedMs = sentMs, body = body, status = MessageStatus.DELIVERED, kind = kind))

    private suspend fun seed(): Map<String, Long> {
        val ids = mutableMapOf<String, Long>()
        ids["text"] = msg(1, 7, MessageKind.TEXT, "см. https://example.org/a?b=1 и @boris_m")
        ids["plain"] = msg(2, 7, MessageKind.TEXT, "привет")
        ids["photo"] = msg(3, 7, MessageKind.PHOTO, "фото @vera_k")
        ids["file"] = msg(4, 7, MessageKind.FILE, "")
        ids["place"] = msg(5, 7, MessageKind.LOCATION, "https://geo.example/1")
        ids["call"] = msg(6, 7, MessageKind.CALL)
        ids["system"] = msg(7, 7, MessageKind.SYSTEM_GROUP, "@x_y_z")
        ids["deletedPhoto"] = msg(8, 7, MessageKind.PHOTO)
        ids["deletedText"] = msg(9, 7, MessageKind.TEXT, "http://gone.example")
        ids["samePhoto"] = msg(10, 7, MessageKind.PHOTO, sentMs = 4) // same time as "file": newer local id first
        ids["otherPhoto"] = msg(11, 8, MessageKind.PHOTO)
        ids["otherFile"] = msg(12, 8, MessageKind.FILE, "https://other.example")
        ids["otherPlace"] = msg(13, 8, MessageKind.LOCATION)
        db.messageDao().delete(ids.getValue("deletedPhoto"))
        db.messageDao().delete(ids.getValue("deletedText"))
        return ids
    }

    @Test fun mediaAndFilesAreThisChatsPhotosAndFilesNewestFirst() = runTest {
        val ids = seed()
        assertEquals(listOf(ids["samePhoto"], ids["file"], ids["photo"]), db.messageDao().observeMediaAndFiles(7).first().map { it.localId })
        assertEquals(listOf(ids["otherFile"], ids["otherPhoto"]), db.messageDao().observeMediaAndFiles(8).first().map { it.localId })
    }

    @Test fun placesAreLocationsOnly() = runTest {
        val ids = seed()
        assertEquals(listOf(ids["place"]), db.messageDao().observePlaces(7).first().map { it.localId })
        assertEquals(listOf(ids["otherPlace"]), db.messageDao().observePlaces(8).first().map { it.localId })
    }

    @Test fun linkCandidatesAreTextPhotoAndFileBodiesWithAUrlOrAt() = runTest {
        val ids = seed()
        assertEquals(listOf(ids["photo"], ids["text"]), db.messageDao().observeLinkCandidates(7).first().map { it.localId })
        assertEquals(listOf(ids["otherFile"]), db.messageDao().observeLinkCandidates(8).first().map { it.localId })
    }

    @Test fun deletingAMessageRemovesItFromTheFlows() = runTest {
        val ids = seed()
        db.messageDao().delete(ids.getValue("photo"))
        db.messageDao().delete(ids.getValue("place"))
        assertEquals(listOf(ids["samePhoto"], ids["file"]), db.messageDao().observeMediaAndFiles(7).first().map { it.localId })
        assertEquals(emptyList<Long>(), db.messageDao().observePlaces(7).first().map { it.localId })
        assertEquals(listOf(ids["text"]), db.messageDao().observeLinkCandidates(7).first().map { it.localId })
    }
}
