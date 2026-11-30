package app.ottermsg.core.database

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.database.entity.ConversationEntity
import app.ottermsg.core.database.entity.PinEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PinDaoTest {
    private lateinit var db: OtterDatabase

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), OtterDatabase::class.java)
            .allowMainThreadQueries().build()
    }
    @After fun tearDown() = db.close()

    private fun id(n: Int) = ByteArray(16) { n.toByte() }
    private fun pin(cid: Long, n: Int, ms: Long, hidden: Boolean = false, pending: Boolean = false, active: Boolean = true, shared: Boolean = true) =
        PinEntity(conversationId = cid, messageId = id(n), author = id(100), shared = shared, hidden = hidden, active = active,
            pinnedBy = id(101), pinnedMs = ms, updatedMs = ms, pending = pending)

    private suspend fun chat(id: Long, peer: Int): Long =
        db.conversationDao().insert(ConversationEntity(id = id, peerUserId = byteArrayOf(peer.toByte()), title = "c$id", lastActivityMs = 1))

    @Test fun visibleIsActiveNotHiddenNotPending() = runTest {
        val cid = chat(7, 2)
        val d = db.pinDao()
        d.upsert(pin(cid, 1, 10, hidden = true))
        d.upsert(pin(cid, 2, 20, pending = true))
        d.upsert(pin(cid, 3, 30))
        d.upsert(pin(cid, 4, 40, active = false))
        assertEquals(listOf(3), d.visible(cid).map { it.messageId[0].toInt() })
        assertEquals(listOf(3), d.observeVisible(cid).first().map { it.messageId[0].toInt() })
        assertEquals(4, d.all(cid).size)
        assertEquals(1, d.pendingCount(cid))
        assertEquals(listOf(2), d.pendingFor(id(2)).map { it.messageId[0].toInt() })
        assertTrue(d.pendingFor(id(3)).isEmpty())
    }

    @Test fun visibleOrderIsNewestFirstThenMessageIdBytes() = runTest {
        val cid = chat(7, 2)
        val d = db.pinDao()
        d.upsert(pin(cid, 1, 10))
        d.upsert(pin(cid, 0x81, 30)) // 0x81 > 0x05 bytewise (a signed compare would put it first)
        d.upsert(pin(cid, 5, 30))
        d.upsert(pin(cid, 3, 20))
        assertEquals(listOf(5, 0x81, 3, 1), d.visible(cid).map { it.messageId[0].toInt() and 0xff })
    }

    @Test fun upsertReplacesByConversationAndMessage() = runTest {
        val a = chat(7, 2); val b = chat(8, 3)
        val d = db.pinDao()
        d.upsert(pin(a, 1, 10))
        d.upsert(pin(b, 1, 10, shared = false)) // same message id in another chat: a separate row
        d.upsert(pin(a, 1, 15).copy(active = false, updatedMs = 16))
        val got = d.get(a, id(1))!!
        assertFalse(got.active); assertEquals(16L, got.updatedMs)
        assertEquals(1, d.all(a).size)
        assertFalse(d.get(b, id(1))!!.shared)
        assertNull(d.get(a, id(9)))
        assertEquals(2, d.everything().size)
    }

    @Test fun deletingConversationDeletesItsPins() = runTest {
        val a = chat(7, 2); val b = chat(8, 3)
        val d = db.pinDao()
        d.upsert(pin(a, 1, 10)); d.upsert(pin(a, 2, 11, pending = true)); d.upsert(pin(b, 3, 12))
        db.conversationDao().delete(a)
        assertTrue(d.all(a).isEmpty())
        assertEquals(1, d.all(b).size)
    }

    @Test fun dropOldPendingOnlyDropsOldPending() = runTest {
        val cid = chat(7, 2)
        val d = db.pinDao()
        d.upsert(pin(cid, 1, 10, pending = true))
        d.upsert(pin(cid, 2, 100, pending = true))
        d.upsert(pin(cid, 3, 10))
        assertEquals(1, d.dropOldPending(50))
        assertEquals(setOf(2, 3), d.all(cid).map { it.messageId[0].toInt() }.toSet())
    }
}
