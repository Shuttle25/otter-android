package app.ottermsg.feature.calls

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi", fontScale = 1.3f)
class CallCaptionsSemanticsTest {
    @get:Rule val compose = createComposeRule()
    private val ui = CallUi(name = "Мама", status = CallStatus.Timer(5), inCall = true,
        video = VideoUi(cameraButton = CameraButton.OFF, canSwitch = true))
    private val cells = (0..5).map { "call_cell_$it" }

    private lateinit var style: androidx.compose.ui.text.TextStyle
    private lateinit var measurer: androidx.compose.ui.text.TextMeasurer

    private fun show() {
        compose.setContent {
            OtterTheme(ThemeMode.DARK) {
                style = androidx.compose.material3.MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp)
                measurer = androidx.compose.ui.text.rememberTextMeasurer()
                CallScreen(ui, onAccept = {}, onDecline = {}, onHangUp = {}, onMute = {}, onSpeaker = {})
            }
        }
        compose.waitForIdle()
    }

    /** TalkBack reads each control once: the caption has no semantics of its own, the button keeps its full description. */
    @Test fun eachControlHasOneAccessibleLabel() {
        show()
        for (d in listOf("Выключить микрофон", "Завершить звонок", "Громкая связь", "Экономить трафик"))
            compose.onAllNodesWithContentDescription(d, useUnmergedTree = true).assertCountEquals(1)
        // the camera caption equals the camera description: exactly one node may carry it in the unmerged tree
        compose.onAllNodesWithContentDescription("Камера", useUnmergedTree = true).assertCountEquals(1)
        for (t in listOf("Микрофон", "Завершить", "Динамик", "Камера", "Экономия"))
            compose.onAllNodesWithText(t, useUnmergedTree = true).assertCountEquals(0)
        for (c in CALL_CAPTION_TAGS) {
            val n = compose.onNodeWithTag(c, useUnmergedTree = true).fetchSemanticsNode()
            assertFalse("caption $c exposes text", n.config.contains(SemanticsProperties.Text))
        }
    }

    @Test fun noCaptionIsClippedOrOverlapsItsNeighbour() {
        show()
        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val rects = CALL_CAPTION_TAGS.map { compose.onNodeWithTag(it, useUnmergedTree = true).getBoundsInRoot() }
        assertEquals(6, rects.size)
        rects.forEach { assertTrue("inside the screen: $it", it.left >= root.left && it.right <= root.right && it.bottom <= root.bottom) }
        for (i in rects.indices) for (j in i + 1 until rects.size) {
            val a = rects[i]; val b = rects[j]
            val overlap = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom
            assertFalse("captions $i and $j overlap: $a $b", overlap)
        }
        // each caption sits inside its own grid cell and is not truncated
        val pairs = listOf("call_caption_camera" to "call_cell_0", "call_caption_saver" to "call_cell_2", "call_caption_switch" to "call_cell_1",
            "call_caption_mute" to "call_cell_3", "call_caption_hangup" to "call_cell_4", "call_caption_speaker" to "call_cell_5")
        for ((cap, cell) in pairs) {
            val c = compose.onNodeWithTag(cap, useUnmergedTree = true).getBoundsInRoot()
            val k = compose.onNodeWithTag(cell, useUnmergedTree = true).getBoundsInRoot()
            assertTrue("$cap inside $cell: $c $k", c.left >= k.left && c.right <= k.right)
        }
        assertNotTruncated(CALL_CAPTION_TAGS.zip(listOf("Камера", "Экономия", "Микрофон", "Завершить", "Динамик", "Повернуть")), rects)
    }

    private fun assertNotTruncated(captions: List<Pair<String, String>>, rects: List<androidx.compose.ui.unit.DpRect>) {
        val density = androidx.compose.ui.unit.Density(3f, 1.3f)
        captions.forEachIndexed { i, (tag, text) ->
            val w = with(density) { rects[i].width.toPx() }.let { kotlin.math.ceil(it).toInt() }
            val r = measurer.measure(text, style, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                density = density, constraints = androidx.compose.ui.unit.Constraints(maxWidth = w))
            assertFalse("$tag truncated", r.hasVisualOverflow)
        }
    }

    @Test fun switchButtonSharesTopsWithItsRow() {
        compose.setContent { OtterTheme(ThemeMode.DARK) { CallScreen(
            ui.copy(video = VideoUi(cameraButton = CameraButton.ON, canSwitch = true)),
            onAccept = {}, onDecline = {}, onHangUp = {}, onMute = {}, onSpeaker = {}) } }
        compose.waitForIdle()
        fun top(d: String) = compose.onAllNodesWithContentDescription(d, useUnmergedTree = true)[0].getBoundsInRoot().top
        assertEquals(top("Камера"), top("Сменить камеру"))
        assertEquals(top("Камера"), top("Экономить трафик"))
        assertEquals(top("Выключить микрофон"), top("Громкая связь"))
        compose.onNodeWithTag(CAPTION_SWITCH, useUnmergedTree = true).assertExists()
        assertEquals(compose.onNodeWithTag(CAPTION_CAMERA, useUnmergedTree = true).getBoundsInRoot().top,
            compose.onNodeWithTag(CAPTION_SWITCH, useUnmergedTree = true).getBoundsInRoot().top)
    }
}
