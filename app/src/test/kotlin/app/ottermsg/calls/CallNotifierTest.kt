package app.ottermsg.calls

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.data.calls.CallId
import app.ottermsg.core.data.calls.CallState
import app.ottermsg.core.data.calls.Peer
import app.ottermsg.core.ui.components.AvatarPhotos
import app.ottermsg.notify.Channels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** D80 on Robolectric: ringing, missed-call and release notifications. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "ru") // plain Application: OtterApp would open the real graph
class CallNotifierTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    /** D162: the caller's profile photo, when a test puts one here. */
    private var callerPhoto: androidx.compose.ui.graphics.ImageBitmap? = null
    private val notifier = CallNotifier(app, object : AvatarPhotos {
        override fun small(userId: ByteArray) = if (userId.contentEquals(mama.id)) callerPhoto else null
    })
    private val shadowNm get() = shadowOf(app.getSystemService(NotificationManager::class.java))
    private val mama = Peer.of(ByteArray(16) { 1 }, "Мама")

    @Before fun setUp() {
        Channels.create(app)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun incoming(): Notification? {
        notifier.incoming(CallState.Incoming(CallId("ab".repeat(16)), mama, "sdp", 0))
        return shadowNm.getNotification(CallNotifier.INCOMING_ID)
    }

    @Test fun incomingRingsFullScreenOnTheCallsChannel() {
        val n = incoming()!!
        assertEquals(Channels.CALLS, n.channelId)
        assertEquals(NotificationCompat.CATEGORY_CALL, n.category)
        assertNotNull(n.fullScreenIntent)
        assertTrue(n.flags and Notification.FLAG_INSISTENT != 0)
        assertTrue(n.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals(2, n.actions.size) // Decline + Accept
        // the call service start was attempted
        assertEquals(CallService::class.java.name, shadowOf(app).nextStartedService?.component?.className)
    }

    @Test fun missedCallHasTheCallBackAction() {
        notifier.missed(mama, 42)
        val n = shadowNm.getNotification(CallNotifier.MISSED_BASE + 42)
        assertNotNull(n)
        assertEquals(Channels.MISSED_CALLS, n.channelId)
        assertEquals(NotificationCompat.CATEGORY_MISSED_CALL, n.category)
        assertEquals("Пропущенный звонок", n.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("Мама", n.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(listOf("Перезвонить"), n.actions.map { it.title.toString() })
        assertNotNull(n.contentIntent)
    }

    @Test fun releasedCancelsTheRinging() {
        assertNotNull(incoming())
        notifier.released()
        assertNull(shadowNm.getNotification(CallNotifier.INCOMING_ID))
    }

    @Test fun channelsExist() {
        val nm = app.getSystemService(NotificationManager::class.java)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, nm.getNotificationChannel(Channels.CALLS).importance)
        assertNotNull(nm.getNotificationChannel(Channels.CALLS).sound)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, nm.getNotificationChannel(Channels.MISSED_CALLS).importance)
    }

    /** D127: no video (or any picture) in the incoming-call notification or on the lock screen. */
    @Test fun callNotificationsCarryNoPicture() {
        for (n in listOf(incoming()!!, notifier.ongoingNotification("Мама"), notifier.startingNotification())) {
            assertNull(n.getLargeIcon())
            assertNull(n.extras.get(Notification.EXTRA_PICTURE))
            assertNull(n.extras.get(Notification.EXTRA_PICTURE_ICON))
            assertNull(n.extras.get(Notification.EXTRA_LARGE_ICON_BIG))
        }
    }

    /** D162: the caller's profile photo is the CallStyle person's icon; without one there is no icon. */
    @Test fun incomingShowsTheCallersPhoto() {
        assertNull(incoming()!!.extras.getParcelable(Notification.EXTRA_CALL_PERSON, android.app.Person::class.java)!!.icon)
        callerPhoto = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
            .asImageBitmap()
        val person = incoming()!!.extras.getParcelable(Notification.EXTRA_CALL_PERSON, android.app.Person::class.java)!!
        assertNotNull(person.icon)
        assertEquals("Мама", person.name.toString())
    }

    /** D146: a muted chat still rings — CallNotifier never looks at conversations (no database in its constructor). */
    @Test fun ringsAndMissesRegardlessOfMute() {
        assertNotNull(incoming())
        notifier.missed(mama, 42)
        assertNotNull(shadowNm.getNotification(CallNotifier.MISSED_BASE + 42))
    }
}
