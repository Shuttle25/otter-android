package app.ottermsg.core.data.settings

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.database.OtterDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class VideoSaverSettingTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), OtterDatabase::class.java).build()
    @After fun close() = db.close()

    @Test fun defaultsOffAndPersists() = runBlocking {
        val s = Settings(db.settingsDao())
        assertFalse(s.videoSaver())
        assertFalse(s.observeVideoSaver().first())
        s.setVideoSaver(true)
        assertTrue(s.videoSaver())
        assertTrue(s.observeVideoSaver().first())
    }
}
