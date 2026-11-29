package app.ottermsg.core.database

import app.ottermsg.core.database.entity.SettingEntity
import app.ottermsg.core.database.entity.SignalKvEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

/** DSK1: the shared Room code runs on desktop JVM with the bundled SQLite driver. */
class JvmDatabaseTest {
    private val db = JvmDatabases.inMemory()
    @After fun close() = db.close()

    @Test fun writesReadsAndObserves() = runBlocking {
        val dao = db.settingsDao()
        dao.put(SettingEntity("k", "v".encodeToByteArray()))
        assertEquals("v", dao.get("k")?.decodeToString())
        assertEquals("v", dao.observe("k").first()?.decodeToString())
    }

    @Test fun putAllInsideTxDoesNotDeadlock() = runBlocking {
        withTimeout(5000) {
            db.tx { db.signalKvDao().putAll(listOf(
                SignalKvEntity(5, "a", byteArrayOf(1)), SignalKvEntity(5, "b", byteArrayOf(2)), SignalKvEntity(5, "a", byteArrayOf(9)))) }
        }
        assertEquals(9, db.signalKvDao().get(5, "a")!![0].toInt())
        assertEquals(2, db.signalKvDao().get(5, "b")!![0].toInt())
    }

    @Test fun txRollsBackOnFailure() = runBlocking {
        try {
            db.tx { db.settingsDao().put(SettingEntity("x", "1".encodeToByteArray())); error("boom") }
            fail("tx must rethrow")
        } catch (e: IllegalStateException) { assertEquals("boom", e.message) }
        assertNull(db.settingsDao().get("x"))
    }
}
