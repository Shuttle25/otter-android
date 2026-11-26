package app.ottermsg.core.database

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.database.entity.LiveLocationEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LiveLocationDaoTest {
    private lateinit var db: OtterDatabase

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), OtterDatabase::class.java)
            .allowMainThreadQueries().build()
    }
    @After fun tearDown() = db.close()

    private fun id(n: Int) = ByteArray(16) { n.toByte() }
    // a public landmark (a city square)
    private fun e(n: Int, cid: Long, outgoing: Boolean, until: Long, stopped: Boolean = false, fixMs: Long = 10) =
        LiveLocationEntity(messageId = id(n), conversationId = cid, senderId = id(100 + n), outgoing = outgoing,
            latE7 = 557_539_000, lonE7 = 376_208_000, accuracyM = 15, fixMs = fixMs, liveUntilMs = until, stopped = stopped, updatedMs = 11)

    @Test fun upsertGetAndMarkStopped() = runTest {
        val d = db.liveLocationDao()
        assertNull(d.get(id(1)))
        d.upsert(e(1, 7, outgoing = true, until = 1_000))
        assertEquals(557_539_000, d.get(id(1))!!.latE7)
        d.upsert(e(1, 7, outgoing = true, until = 1_000, fixMs = 20)) // same share: replaced
        assertEquals(20L, d.get(id(1))!!.fixMs)
        assertEquals(0, d.get(id(1))!!.headingDeg)
        assertEquals(20L, d.observe(id(1)).first()!!.fixMs)
        d.markStopped(id(1))
        assertTrue(d.get(id(1))!!.stopped)
        assertNull(d.observe(id(2)).first())
    }

    @Test fun observeActiveFiltersByConversationStopAndTime() = runTest {
        val d = db.liveLocationDao()
        d.upsert(e(1, 7, outgoing = false, until = 1_000))
        d.upsert(e(2, 7, outgoing = false, until = 500))                    // ended at 500
        d.upsert(e(3, 7, outgoing = false, until = Long.MAX_VALUE, stopped = true))
        d.upsert(e(4, 8, outgoing = false, until = 1_000))                  // other chat
        d.upsert(e(5, 7, outgoing = true, until = Long.MAX_VALUE))          // until stopped
        assertEquals(setOf(1, 5), d.observeActive(7, 600).first().map { it.messageId[0].toInt() }.toSet())
        assertEquals(setOf(1, 2, 5), d.observeActive(7, 499).first().map { it.messageId[0].toInt() }.toSet())
    }

    @Test fun ownActiveIsOutgoingNotStopped() = runTest {
        val d = db.liveLocationDao()
        d.upsert(e(1, 7, outgoing = true, until = 1_000))
        d.upsert(e(2, 8, outgoing = true, until = Long.MAX_VALUE))
        d.upsert(e(3, 7, outgoing = true, until = 1_000, stopped = true))
        d.upsert(e(4, 7, outgoing = false, until = 1_000))
        // not filtered by time: an expired own share still needs its stop sent after a restart (D142)
        assertEquals(setOf(1, 2), d.ownActive().map { it.messageId[0].toInt() }.toSet())
    }
}
