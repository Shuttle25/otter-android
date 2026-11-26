package app.ottermsg.location

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.location.Location
import android.location.LocationManager
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.data.location.Fix
import app.ottermsg.notify.Channels
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** D142: the live-location service and its notification; positions become [app.ottermsg.core.data.location.Fix]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "ru") // plain Application: OtterApp would open the real graph
class LiveLocationServiceTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Before fun setUp() {
        Channels.create(app)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test fun serviceHoldsNoSyncLease() {
        val src = File("src/main/java/app/ottermsg/location/LiveLocationService.kt").readText()
        assertFalse("no SyncEngine lease (D142): updates go through the outbox and one wake", src.contains("acquire("))
        assertFalse(src.contains("SyncEngine"))
    }

    @Test fun manifestHasForegroundLocationOnly() {
        val m = File("src/main/AndroidManifest.xml").readText()
        assertTrue(m.contains("android.permission.ACCESS_FINE_LOCATION"))
        assertTrue(m.contains("android.permission.ACCESS_COARSE_LOCATION"))
        assertTrue(m.contains("android.permission.FOREGROUND_SERVICE_LOCATION"))
        assertFalse("never background location", m.contains("ACCESS_BACKGROUND_LOCATION"))
        assertTrue(Regex("""\.location\.LiveLocationService"\s+android:exported="false"\s+android:foregroundServiceType="location\|shortService"""").containsMatchIn(m))
    }

    @Test fun notificationSaysSharingWithStop() {
        val n: Notification = LiveLocationService.notification(app)
        assertEquals(Channels.LOCATION, n.channelId)
        assertEquals("Вы делитесь местоположением", n.extras.getString(NotificationCompat.EXTRA_TITLE))
        assertTrue(n.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals(1, n.actions.size)
        assertEquals("Остановить", n.actions[0].title.toString())
        assertTrue(n.contentIntent != null)
        val stop = shadowOf(n.actions[0].actionIntent).savedIntent
        assertEquals(StopShareReceiver::class.java.name, stop.component!!.className)
    }

    @Test fun locationChannelIsQuiet() {
        val ch = app.getSystemService(NotificationManager::class.java).getNotificationChannel(Channels.LOCATION)
        assertEquals("Местоположение", ch.name.toString())
        assertEquals(NotificationManager.IMPORTANCE_LOW, ch.importance)
    }

    @Test fun locationBecomesFix() {
        val l = Location(LocationManager.GPS_PROVIDER).apply {
            latitude = 55.7558; longitude = 37.6173 // a public landmark
            accuracy = 12.7f; bearing = 359.6f; speed = 1.4f
            elapsedRealtimeNanos = 5_000_000_000L
        }
        val f = PositionSources.toFix(l, nowMs = 1_800_000_010_000, elapsedMs = 7_000)!!
        assertEquals(557_558_000, f.latE7)
        assertEquals(376_173_000, f.lonE7)
        assertEquals(12, f.accuracyM)
        assertEquals(359, f.headingDeg)
        assertEquals(140, f.speedCms)
        assertEquals("fix time on our clock: 2 s ago", 1_800_000_008_000, f.fixMs)

        val bare = Location(LocationManager.NETWORK_PROVIDER).apply { latitude = 1.0; longitude = 2.0; accuracy = 30f; elapsedRealtimeNanos = 7_000_000_000L }
        val g = PositionSources.toFix(bare, nowMs = 1_000, elapsedMs = 7_000)!!
        assertEquals(30, g.accuracyM)
        assertEquals(0, g.headingDeg)
        assertEquals(0, g.speedCms)
        assertEquals(1_000, g.fixMs)
    }

    @Test fun locationWithoutAccuracyIsNoFix() {
        val l = Location(LocationManager.NETWORK_PROVIDER).apply { latitude = 1.0; longitude = 2.0 }
        assertNull("unknown accuracy is not 0 m", PositionSources.toFix(l))
    }

    @Test fun coarseFixAfterRecentPreciseOneIsDropped() {
        val filter = CoarseFixFilter()
        fun fix(acc: Int, t: Long) = Fix(1, 2, acc, fixMs = 1_800_000_000_000 + t)
        assertTrue(filter.accept(fix(10, 0)))      // GPS
        assertFalse(filter.accept(fix(500, 5_000))) // network, 50 x worse
        assertTrue(filter.accept(fix(40, 10_000)))  // 4 x is still fine
        assertTrue(filter.accept(fix(12, 15_000)))
        assertFalse(filter.accept(fix(100, 39_000))) // the 10 m fix is past 30 s, the 12 m one is not
        assertTrue("no precise fix within 30 s: the coarse one goes", filter.accept(fix(500, 50_000)))
        assertTrue(filter.accept(fix(900, 52_000)))
        assertTrue("a zero accuracy never blocks everything", CoarseFixFilter().run { accept(fix(0, 0)); accept(fix(4, 1_000)) })
    }

    @Test fun startWithoutPermissionStopsShares() = runBlocking {
        var stopped = 0
        assertFalse(LiveLocationService.start(app) { stopped++ })
        assertEquals(1, stopped)
        assertNull(shadowOf(app).nextStartedService)
    }

    @Test fun startWithPermissionStartsService() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        var stopped = 0
        assertTrue(LiveLocationService.start(app) { stopped++ })
        assertEquals(0, stopped)
        assertEquals(LiveLocationService::class.java.name, shadowOf(app).nextStartedService.component!!.className)
    }
}
