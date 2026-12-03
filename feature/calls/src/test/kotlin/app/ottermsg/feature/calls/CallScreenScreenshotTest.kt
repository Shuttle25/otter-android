package app.ottermsg.feature.calls

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Roborazzi captures of the call screen, light and dark (PNGs under build/outputs/roborazzi, never in git). The WebRTC
 * renderers are stood in for by gradients: remote = blue/green, local tile = orange.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class CallScreenScreenshotTest {
    @get:Rule val compose = createComposeRule()
    private val inCall = CallUi(name = "Мама", status = CallStatus.Timer(75), inCall = true)

    private fun capture(ui: CallUi, name: String, pip: Boolean = false) {
        var mode by mutableStateOf(ThemeMode.LIGHT)
        compose.setContent {
            OtterTheme(mode) {
                CallScreen(ui, onAccept = {}, onDecline = {}, onHangUp = {}, onMute = {}, onSpeaker = {}, pip = pip,
                    remoteVideo = { m -> Box(m.background(Brush.verticalGradient(listOf(Color(0xFF1E3A5F), Color(0xFF2E6B4F))))) },
                    localVideo = { m -> Box(m.background(Brush.verticalGradient(listOf(Color(0xFFE0A060), Color(0xFF8A4B2A))))) })
            }
        }
        for (m in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
            mode = m
            compose.waitForIdle()
            compose.onRoot().captureRoboImage("build/outputs/roborazzi/call_${name}_${m.name.lowercase()}.png")
        }
    }

    @Test fun audioCallCameraOff() = capture(inCall.copy(video = VideoUi(cameraButton = CameraButton.OFF)), "audio_camera_off")

    @Test fun peerVideoWithLocalTile() = capture(inCall.copy(speaker = true, video = VideoUi(cameraButton = CameraButton.ON,
        canSwitch = true, showRemote = true, showLocal = true)), "peer_video_local_tile")

    @Test fun cameraOnPeerPaused() = capture(inCall.copy(speaker = true, video = VideoUi(cameraButton = CameraButton.ON,
        canSwitch = true, showLocal = true, notice = VideoNotice.WEAK_LINK)), "camera_on_peer_paused")

    @Test fun peerOnOldApp() = capture(inCall.copy(video = VideoUi(cameraButton = CameraButton.DISABLED, notice = VideoNotice.OLD_PEER)),
        "peer_old_app")

    /** Picture-in-picture (D128): a 9:16 window with only the peer's video. */
    @Config(qualifiers = "+w160dp-h284dp")
    @Test fun pipPeerVideo() = capture(inCall.copy(speaker = true, video = VideoUi(cameraButton = CameraButton.ON,
        showRemote = true, showLocal = true)), "pip_peer_video", pip = true)

    /** PiP while the peer's video is paused: the avatar on black, never the local camera. */
    @Config(qualifiers = "+w160dp-h284dp")
    @Test fun pipPeerPaused() = capture(inCall.copy(speaker = true, video = VideoUi(cameraButton = CameraButton.ON,
        showLocal = true, notice = VideoNotice.WEAK_LINK)), "pip_peer_paused", pip = true)

    /** M18 task 9: captions under the controls, 360 dp, font 1.3, Russian, dark (the call screen is always dark). */
    private fun captureM18(ui: CallUi, name: String, mode: ThemeMode = ThemeMode.DARK) {
        compose.setContent {
            OtterTheme(mode) {
                CallScreen(ui, onAccept = {}, onDecline = {}, onHangUp = {}, onMute = {}, onSpeaker = {},
                    remoteVideo = { m -> Box(m.background(Brush.verticalGradient(listOf(Color(0xFF1E3A5F), Color(0xFF2E6B4F))))) })
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m18_call_$name.png")
    }

    @Config(qualifiers = "ru-w360dp-h780dp-xxhdpi", fontScale = 1.3f)
    @Test fun m18AudioCaptions() = captureM18(inCall.copy(video = VideoUi(cameraButton = CameraButton.OFF)), "audio")

    @Config(qualifiers = "ru-w360dp-h780dp-xxhdpi", fontScale = 1.3f)
    @Test fun m18VideoCaptions() = captureM18(inCall.copy(speaker = true, video = VideoUi(cameraButton = CameraButton.ON,
        canSwitch = true, showRemote = true, showLocal = true)), "video")

    /** M18 final review I1: light theme over video, captions white with a shadow. */
    @Config(qualifiers = "ru-w360dp-h780dp-xxhdpi", fontScale = 1.3f)
    @Test fun m18VideoCaptionsLight() = captureM18(inCall.copy(speaker = true, video = VideoUi(cameraButton = CameraButton.ON,
        canSwitch = true, showRemote = true, showLocal = true)), "video_light", ThemeMode.LIGHT)
}
