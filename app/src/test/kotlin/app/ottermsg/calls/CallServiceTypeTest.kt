package app.ottermsg.calls

import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
import org.junit.Assert.assertEquals
import org.junit.Test

class CallServiceTypeTest {
    @Test fun cameraTypeOnlyWhileOnAndGranted() {
        fun t(sdk: Int, answered: Boolean, mic: Boolean, cameraOn: Boolean, camera: Boolean) =
            CallService.foregroundType(sdk, answered, mic, cameraOn, camera)
        assertEquals(FOREGROUND_SERVICE_TYPE_PHONE_CALL, t(34, false, true, false, true))                 // ringing
        assertEquals(FOREGROUND_SERVICE_TYPE_PHONE_CALL or FOREGROUND_SERVICE_TYPE_MICROPHONE, t(34, true, true, false, true))
        assertEquals(FOREGROUND_SERVICE_TYPE_PHONE_CALL or FOREGROUND_SERVICE_TYPE_MICROPHONE or FOREGROUND_SERVICE_TYPE_CAMERA,
            t(34, true, true, true, true))
        assertEquals("camera on but not granted", FOREGROUND_SERVICE_TYPE_PHONE_CALL or FOREGROUND_SERVICE_TYPE_MICROPHONE, t(34, true, true, true, false))
        assertEquals("no typed FGS before API 29", 0, t(28, true, true, true, true))
        assertEquals("camera/microphone types from API 30", FOREGROUND_SERVICE_TYPE_PHONE_CALL, t(29, true, true, true, true))
    }
}
