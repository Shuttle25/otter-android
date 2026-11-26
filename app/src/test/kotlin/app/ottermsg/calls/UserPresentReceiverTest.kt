package app.ottermsg.calls

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * ACTION_USER_PRESENT is sent by SystemUI (its own uid, not the system uid), so a RECEIVER_NOT_EXPORTED receiver never
 * gets it on Android 14: the call screen kept «Разблокируйте телефон» after the unlock and the camera stayed paused
 * (M10 emulator run, row 9). The broadcast is protected (only the platform can send it), so exporting is safe.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UserPresentReceiverTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test fun userPresentReceiverIsExportedSoSystemUiCanReachIt() {
        val receiver = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = Unit }
        CallActivity.registerUserPresent(app, receiver)
        val reg = shadowOf(app).registeredReceivers.single { it.broadcastReceiver === receiver }
        assertTrue(reg.intentFilter.hasAction(Intent.ACTION_USER_PRESENT))
        assertEquals(1, reg.intentFilter.countActions())
        assertEquals(ContextCompat.RECEIVER_EXPORTED, reg.flags and (ContextCompat.RECEIVER_EXPORTED or ContextCompat.RECEIVER_NOT_EXPORTED))
    }
}
