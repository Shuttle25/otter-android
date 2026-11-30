package app.ottermsg.feature.calls

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.absoluteValue

private fun DpRect.cx() = (left + right) / 2
private fun near(a: Dp, b: Dp, tol: Dp = 1.dp) = assertTrue("$a vs $b", (a - b).value.absoluteValue <= tol.value)

/** D160 item 10: the video buttons and the call buttons share one 3-column grid. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class AlignmentCallTest {
    @get:Rule val compose = createComposeRule()
    private val inCall = CallUi(name = "Мама", seed = ByteArray(16) { 2 }, status = CallStatus.Timer(65), inCall = true)

    private fun show(ui: CallUi) = compose.setContent {
        OtterTheme(ThemeMode.LIGHT) {
            CallScreen(ui, onAccept = {}, onDecline = {}, onHangUp = {}, onMute = {}, onSpeaker = {},
                remoteVideo = { m -> Box(m.background(Color(0xFF37474F))) }, localVideo = { m -> Box(m.background(Color(0xFF78909C))) })
        }
    }

    private fun cx(label: String) = compose.onNodeWithContentDescription(label).getBoundsInRoot().cx()

    @Test fun call_audio_columnsShared() {
        show(inCall.copy(video = VideoUi(cameraButton = CameraButton.OFF)))
        near(cx("Камера"), cx("Выключить микрофон"))
        near(cx("Экономить трафик"), cx("Громкая связь"))
        compose.onNodeWithTag("call_cell_1").assertExists() // the empty switch cell keeps its column
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_call_audio.png")
    }

    @Test fun call_videoSwitch_columnsShared() {
        show(inCall.copy(video = VideoUi(cameraButton = CameraButton.ON, canSwitch = true, showRemote = true, showLocal = true)))
        near(cx("Камера"), cx("Выключить микрофон"))
        near(cx("Сменить камеру"), cx("Завершить звонок"))
        near(cx("Экономить трафик"), cx("Громкая связь"))
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_call_video_switch.png")
    }
}
