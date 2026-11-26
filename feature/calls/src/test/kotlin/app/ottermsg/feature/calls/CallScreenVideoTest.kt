package app.ottermsg.feature.calls

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.ottermsg.core.ui.theme.OtterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru")
class CallScreenVideoTest {
    @get:Rule val compose = createComposeRule()
    private val inCall = CallUi(name = "Мама", status = CallStatus.Timer(5), inCall = true)
    private var taps = 0
    private var settings = 0
    private var unlocks = 0

    private fun show(ui: CallUi, pip: Boolean = false) = compose.setContent {
        OtterTheme {
            CallScreen(ui, onAccept = {}, onDecline = {}, onHangUp = {}, onMute = {}, onSpeaker = {},
                onCamera = { taps++ }, onOpenSettings = { settings++ }, onUnlock = { unlocks++ }, pip = pip,
                remoteVideo = { m -> Box(m) }, localVideo = { m -> Box(m) })
        }
    }

    @Test fun theCameraButtonCallsBackOnlyOnATap() {
        show(inCall.copy(video = VideoUi(cameraButton = CameraButton.OFF)))
        compose.waitForIdle()
        assertEquals("nothing but a tap may ask for the camera", 0, taps)
        compose.onNodeWithContentDescription("Камера").performClick()
        assertEquals(1, taps)
    }

    @Test fun incomingHasNoCameraButtonAndNoVideo() {
        show(CallUi(name = "Мама", status = CallStatus.Incoming, incoming = true))
        compose.onNodeWithContentDescription("Камера").assertDoesNotExist()
        compose.onNodeWithTag(REMOTE_VIDEO_TAG).assertDoesNotExist()
        compose.onNodeWithTag(LOCAL_VIDEO_TAG).assertDoesNotExist()
    }

    @Test fun remoteVideoLocalTileAndSwitch() {
        show(inCall.copy(video = VideoUi(cameraButton = CameraButton.ON, canSwitch = true, showRemote = true, showLocal = true)))
        compose.onNodeWithTag(REMOTE_VIDEO_TAG).assertExists()
        compose.onNodeWithTag(LOCAL_VIDEO_TAG).assertExists()
        compose.onNodeWithContentDescription("Сменить камеру").assertExists()
        compose.onNodeWithContentDescription("Экономить трафик").assertExists()
    }

    @Test fun anOldPeerDisablesTheCameraButton() {
        show(inCall.copy(video = VideoUi(cameraButton = CameraButton.DISABLED, notice = VideoNotice.OLD_PEER)))
        compose.onNodeWithContentDescription("Камера").assertIsNotEnabled()
        compose.onNodeWithText("У собеседника старая версия").assertExists()
    }

    @Test fun beforeTheAddVideoAnswerTheButtonIsDisabledWithoutANotice() {
        show(inCall.copy(video = VideoUi(cameraButton = CameraButton.DISABLED)))
        compose.onNodeWithContentDescription("Камера").assertIsNotEnabled().performClick()
        assertEquals(0, taps)
        compose.onNodeWithText("У собеседника старая версия").assertDoesNotExist()
    }

    @Test fun noticesAndTheirActions() {
        show(inCall.copy(video = VideoUi(cameraButton = CameraButton.OFF, notice = VideoNotice.NO_CAMERA)))
        compose.onNodeWithText("Нет доступа к камере").assertExists()
        compose.onNodeWithText("Настройки").performClick()
        assertEquals(1, settings)
    }

    @Test fun weakLinkNotice() {
        show(inCall.copy(video = VideoUi(cameraButton = CameraButton.ON, notice = VideoNotice.WEAK_LINK)))
        compose.onNodeWithText("Видео приостановлено: слабая связь").assertExists()
    }

    @Test fun lockedShowsTheUnlockButtonAndNoVideo() {
        show(inCall.copy(video = VideoUi(cameraButton = CameraButton.ON, notice = VideoNotice.LOCKED)))
        compose.onNodeWithText("Разблокируйте телефон, чтобы видеть видео").assertExists()
        compose.onNodeWithTag(REMOTE_VIDEO_TAG).assertDoesNotExist()
        compose.onNodeWithText("Разблокировать").performClick()
        assertEquals(1, unlocks)
    }

    @Test fun pictureInPictureShowsOnlyTheVideo() {
        show(inCall.copy(video = VideoUi(cameraButton = CameraButton.ON, showRemote = true, showLocal = true)), pip = true)
        compose.onNodeWithTag(REMOTE_VIDEO_TAG).assertExists()
        compose.onNodeWithTag(LOCAL_VIDEO_TAG).assertDoesNotExist()
        compose.onNodeWithContentDescription("Завершить звонок").assertDoesNotExist()
    }
}
