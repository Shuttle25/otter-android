package app.ottermsg.feature.calls

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import android.graphics.BitmapFactory
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** M18 final review I1: over remote video the captions are white (light theme too); otherwise onSurfaceVariant. Checked on rendered pixels. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class CallCaptionColorTest {
    @get:Rule val compose = createComposeRule()

    private fun captionPixels(showRemote: Boolean): List<Color> {
        // captureToImage does not work under Robolectric here: render the caption node to a PNG and read the pixels back
        val ui = CallUi(name = "Мама", status = CallStatus.Timer(5), inCall = true,
            video = VideoUi(cameraButton = CameraButton.OFF, showRemote = showRemote))
        compose.setContent {
            OtterTheme(ThemeMode.LIGHT) {
                CallScreen(ui, onAccept = {}, onDecline = {}, onHangUp = {}, onMute = {}, onSpeaker = {},
                    remoteVideo = { m -> Box(m.background(Color(0xFF1E3A5F))) })
            }
        }
        compose.waitForIdle()
        val f = "build/outputs/roborazzi/caption_color_${if (showRemote) "video" else "plain"}.png"
        compose.onNodeWithTag(CAPTION_MUTE, useUnmergedTree = true).captureRoboImage(f)
        val img = BitmapFactory.decodeFile(File(f).path)
        return (0 until img.width).flatMap { x -> (0 until img.height).map { y -> Color(img.getPixel(x, y)) } }
    }

    private fun lum(c: Color) = (c.red + c.green + c.blue) / 3f

    @Test fun captionIsWhiteOverRemoteVideo() {
        val px = captionPixels(showRemote = true)
        assertTrue("white glyph pixels expected", px.any { lum(it) > .95f })
    }

    @Test fun captionIsOnSurfaceVariantWithoutVideo() {
        val px = captionPixels(showRemote = false)
        // light theme, no video: the text is dark on a light background, never white
        assertTrue("dark glyph pixels expected", px.any { lum(it) < .5f })
    }
}
