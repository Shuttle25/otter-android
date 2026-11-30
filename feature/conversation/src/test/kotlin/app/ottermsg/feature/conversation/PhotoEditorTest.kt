package app.ottermsg.feature.conversation

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.ottermsg.core.data.media.NRect
import app.ottermsg.core.data.media.PhotoEdit
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** D159: the photo editor and the «Изменить» pill of the preview. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class PhotoEditorTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var jpegPath: String

    @Before fun setUp() {
        val f = tmp.newFile("q.jpg")
        f.outputStream().use { quadrantBitmap().compress(Bitmap.CompressFormat.JPEG, 95, it) }
        jpegPath = f.path
    }

    private fun quadrantBitmap() = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).apply {
        val c = android.graphics.Canvas(this); val p = android.graphics.Paint()
        p.color = android.graphics.Color.RED; c.drawRect(0f, 0f, 200f, 150f, p)
        p.color = android.graphics.Color.GREEN; c.drawRect(200f, 0f, 400f, 150f, p)
        p.color = android.graphics.Color.BLUE; c.drawRect(0f, 150f, 200f, 300f, p)
        p.color = android.graphics.Color.YELLOW; c.drawRect(200f, 150f, 400f, 300f, p)
    }

    @Test fun chips_rotate_flip_done() {
        var done: PhotoEdit? = null
        compose.setContent { OtterTheme(ThemeMode.LIGHT) {
            PhotoEditorScreen(quadrantBitmap(), fullWidth = 4000, fullHeight = 3000, initial = PhotoEdit(),
                onCancel = {}, onDone = { done = it })
        } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_editor_default.png")
        compose.onNodeWithText("Сбросить").assertIsNotEnabled()
        compose.onNodeWithText("1:1").performClick()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_editor_square.png")
        compose.onNodeWithText("Повернуть").performClick()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_editor_rotated.png")
        compose.onNodeWithText("Отразить").performClick()
        compose.onNodeWithText("Сбросить").assertIsEnabled()
        compose.onNodeWithText("Готово").performClick()
        val e = done!!
        assertEquals(1, e.rotation); assertTrue(e.flipH)
        assertEquals(1f, e.crop.width * 3000 / (e.crop.height * 4000), 0.01f)     // square in pixels after the turn
    }

    @Test fun rotate_swaps43_and_drops169() {
        var done: PhotoEdit? = null
        compose.setContent { OtterTheme(ThemeMode.LIGHT) {
            PhotoEditorScreen(quadrantBitmap(), 4000, 3000, PhotoEdit(), onCancel = {}, onDone = { done = it })
        } }
        compose.onNodeWithText("4:3").performClick(); compose.onNodeWithText("Повернуть").performClick()
        compose.onNodeWithText("3:4").assertIsSelected()
        compose.onNodeWithText("16:9").performScrollTo().performClick(); compose.onNodeWithText("Повернуть").performClick()
        compose.onNodeWithText("Свободно").performScrollTo().assertIsSelected()
    }

    @Test fun dragHandle_cropsFromTheCorner() {
        var done: PhotoEdit? = null
        compose.setContent { OtterTheme(ThemeMode.LIGHT) {
            PhotoEditorScreen(quadrantBitmap(), 4000, 3000, PhotoEdit(), onCancel = {}, onDone = { done = it })
        } }
        val frame = compose.onNodeWithTag(PHOTO_EDITOR_FRAME_TAG).getBoundsInRoot()
        val canvas = compose.onNodeWithTag(PHOTO_EDITOR_CANVAS_TAG).getBoundsInRoot()
        compose.onNodeWithTag(PHOTO_EDITOR_CANVAS_TAG).performTouchInput {
            val start = Offset((frame.left - canvas.left + 2.dp).toPx(), (frame.top - canvas.top + 2.dp).toPx())   // inside the top-left handle zone
            down(start); moveTo(start + Offset(100f, 100f)); up()
        }
        compose.onNodeWithText("Готово").performClick()
        assertTrue(done!!.crop.left > 0.01f && done!!.crop.top > 0.01f && done!!.crop.right == 1f)
    }

    /** D162: the profile photo mode — frame locked to 1:1, drawn round, no ratio chips; turns and «Сбросить» keep it square. */
    @Test fun roundSquareMode() {
        var done: PhotoEdit? = null
        compose.setContent { OtterTheme(ThemeMode.LIGHT) {
            PhotoEditorScreen(quadrantBitmap(), fullWidth = 4000, fullHeight = 3000, initial = PhotoEdit(),
                onCancel = {}, onDone = { done = it }, fixedRatio = 1f, round = true)
        } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m16_editor_round.png")
        compose.onNodeWithText("1:1").assertDoesNotExist()
        compose.onNodeWithText("Свободно").assertDoesNotExist()
        compose.onNodeWithText("Сбросить").assertIsNotEnabled()
        val f = compose.onNodeWithTag(PHOTO_EDITOR_FRAME_TAG).getBoundsInRoot()
        assertEquals((f.right - f.left).value, (f.bottom - f.top).value, 1f)
        compose.onNodeWithText("Готово").performClick()
        assertEquals(1f, done!!.crop.width * 4000 / (done!!.crop.height * 3000), 0.01f)
        assertEquals(0.125f, done!!.crop.left, 0.001f)                                   // largest centred square
        // a corner drag keeps it square
        val canvas = compose.onNodeWithTag(PHOTO_EDITOR_CANVAS_TAG).getBoundsInRoot()
        compose.onNodeWithTag(PHOTO_EDITOR_CANVAS_TAG).performTouchInput {
            val start = Offset((f.left - canvas.left + 2.dp).toPx(), (f.top - canvas.top + 2.dp).toPx())
            down(start); moveTo(start + Offset(120f, 40f)); up()
        }
        compose.onNodeWithText("Сбросить").assertIsEnabled()
        compose.onNodeWithText("Повернуть").performClick()
        compose.onNodeWithText("Готово").performClick()
        val e = done!!
        assertEquals(1, e.rotation)
        assertEquals(1f, e.crop.width * 3000 / (e.crop.height * 4000), 0.01f)            // still square after the turn
        assertTrue(e.crop.height < 0.74f)                                                 // the drag shrank it (3000 px of 4000, now upright)
        compose.onNodeWithText("Сбросить").performClick()
        compose.onNodeWithText("Готово").performClick()
        assertEquals(PhotoEdit(crop = NRect(0.125f, 0f, 0.875f, 1f)), done)
    }

    @Test fun previewShowsEditedPicture() {
        // PhotoPreview with a real temp JPEG path and edit = right half → «Изменено» visible
        compose.setContent { OtterTheme(ThemeMode.LIGHT) {
            PhotoPreview(path = jpegPath, draft = "", sending = false, onCancel = {}, onSend = {},
                edit = PhotoEdit(crop = NRect(0.5f, 0f, 1f, 1f)), onEdit = {})
        } }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Изменено").fetchSemanticsNodes().isNotEmpty() }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_preview_edited.png")
    }

    @Test fun previewPillOpensTheEditor() {
        var edit: PhotoEdit? = null
        compose.setContent { OtterTheme(ThemeMode.LIGHT) {
            PhotoPreview(path = jpegPath, draft = "", sending = false, onCancel = {}, onSend = {}, edit = edit, onEdit = { edit = it })
        } }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Изменить").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Изменить фото").performClick()
        compose.onNodeWithText("Повернуть").performClick()
        compose.onNodeWithText("Готово").performClick()
        assertEquals(1, edit!!.rotation)
    }
}
