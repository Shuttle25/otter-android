package app.ottermsg.core.database

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.database.entity.AvatarEntity
import app.ottermsg.core.database.entity.AvatarSentEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AvatarDaoTest {
    private lateinit var db: OtterDatabase

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), OtterDatabase::class.java)
            .allowMainThreadQueries().build()
    }
    @After fun tearDown() = db.close()

    private fun id(n: Int) = ByteArray(16) { n.toByte() }

    @Test fun upsertGetReplaceAndDelete() = runTest {
        val d = db.avatarDao()
        assertNull(d.get(id(1)))
        d.upsert(AvatarEntity(id(1), version = 10, jpeg = byteArrayOf(1, 2), updatedMs = 11))
        d.upsert(AvatarEntity(id(1), version = 20, jpeg = byteArrayOf(3), updatedMs = 21))
        val a = d.get(id(1))!!
        assertEquals(20L, a.version); assertArrayEquals(byteArrayOf(3), a.jpeg); assertEquals(21L, a.updatedMs)
        assertEquals(1, d.everything().size)
        d.delete(id(1))
        assertNull(d.get(id(1)))
    }

    @Test fun observeAllSkipsTombstonesButEverythingKeepsThem() = runTest {
        val d = db.avatarDao()
        d.upsert(AvatarEntity(id(1), 10, byteArrayOf(1), 1))
        d.upsert(AvatarEntity(id(2), 10, null, 1))
        assertEquals(listOf(10L), d.observeAll().first().map { it.version })
        assertArrayEquals(id(1), d.observeAll().first().single().userId)
        assertEquals(2, d.everything().size)
        assertNull(d.get(id(2))!!.jpeg)
    }

    @Test fun observeAllEmitsOnEveryChange() = runTest(UnconfinedTestDispatcher()) {
        val d = db.avatarDao()
        val got = mutableListOf<List<AvatarEntity>>()
        val collector = launch { d.observeAll().collect { got += it } }
        waitFor { got.size == 1 }
        d.upsert(AvatarEntity(id(1), 1, byteArrayOf(1), 1)); waitFor { got.lastOrNull()?.size == 1 }
        d.upsert(AvatarEntity(id(2), 1, byteArrayOf(2), 1)); waitFor { got.lastOrNull()?.size == 2 }
        d.upsert(AvatarEntity(id(1), 2, null, 2)); waitFor { got.lastOrNull()?.size == 1 }
        collector.cancel()
        assertEquals(listOf(0, 1, 2, 1), got.map { it.size }.distinctUntilChangedList())
    }

    private fun List<Int>.distinctUntilChangedList(): List<Int> = fold(mutableListOf()) { acc, v -> if (acc.lastOrNull() != v) acc += v; acc }

    private suspend fun waitFor(cond: () -> Boolean) {
        repeat(200) { if (cond()) return; kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { Thread.sleep(10) } }
        throw AssertionError("timed out")
    }

    @Test fun sentVersionMarkAndResetGroupOnlyThatGroup() = runTest {
        val d = db.avatarDao()
        assertNull(d.sentVersion(id(5), false))
        d.markSent(AvatarSentEntity(id(5), isGroup = false, version = 1))
        d.markSent(AvatarSentEntity(id(5), isGroup = false, version = 2))
        d.markSent(AvatarSentEntity(id(5), isGroup = true, version = 3))
        d.markSent(AvatarSentEntity(id(6), isGroup = true, version = 4))
        assertEquals(2L, d.sentVersion(id(5), false))
        assertEquals(3L, d.sentVersion(id(5), true))
        d.resetGroup(id(5))
        assertNull(d.sentVersion(id(5), true))
        assertEquals(2L, d.sentVersion(id(5), false))   // the 1:1 row with the same bytes stays
        assertEquals(4L, d.sentVersion(id(6), true))
    }
}
