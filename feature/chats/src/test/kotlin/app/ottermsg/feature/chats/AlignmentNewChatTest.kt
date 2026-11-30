package app.ottermsg.feature.chats

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import app.ottermsg.core.database.entity.ContactEntity
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.absoluteValue

private fun ComposeContentTestRule.bounds(tag: String) = onNodeWithTag(tag, useUnmergedTree = true).getBoundsInRoot()
private fun DpRect.cx() = (left + right) / 2
private fun DpRect.cy() = (top + bottom) / 2
private fun near(a: Dp, b: Dp, tol: Dp = 1.dp) = assertTrue("$a vs $b", (a - b).value.absoluteValue <= tol.value)

private fun SemanticsNodeInteraction.layout(): TextLayoutResult {
    val out = mutableListOf<TextLayoutResult>()
    fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(out)
    return out.first()
}

/** D160 items 13–15: action rows start text where contact names start, centred empty state, one-line search label. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class AlignmentNewChatTest {
    @get:Rule val compose = createComposeRule()

    private fun contact(seed: Int, name: String, username: String) = ContactEntity(ByteArray(16) { seed.toByte() }, username, name,
        ByteArray(32), ByteArray(33), verified = false, identityChanged = false, revoked = false, entryVersion = 1, listed = true)

    private fun show(contacts: List<ContactEntity>?) = compose.setContent {
        OtterTheme(ThemeMode.LIGHT) {
            NewChatScreen(contacts, "", {}, onFind = {}, searching = false, failed = null, onPick = {}, onBack = {}, onInvite = {}, onNewGroup = {})
        }
    }

    @Test fun newChat_oneTextLine() {
        show(listOf(contact(1, "Анна", "anna"), contact(2, "Борис", ""), contact(3, "Вера", "vera")))
        val rows = compose.onAllNodesWithTag("row_text", useUnmergedTree = true)
        val n = rows.fetchSemanticsNodes().size
        assertEquals("2 actions + 3 contacts", 5, n)
        (0 until n).forEach { near(rows[it].getBoundsInRoot().left, 76.dp, 0.5.dp) }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_newchat.png")
    }

    @Test fun newChat_emptyCatalogCentred() {
        show(emptyList())
        val text = compose.onNodeWithText("В семье пока никого нет", substring = true, useUnmergedTree = true)
        assertEquals(TextAlign.Center, text.layout().layoutInput.style.textAlign)
        val root = compose.onRoot().getBoundsInRoot()
        val b = text.getBoundsInRoot()
        near(b.cx(), root.cx())
        // centred in the space below the action rows, not stuck under them
        assertTrue("empty text centre ${b.cy()}", b.cy() > root.bottom * 0.4f)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_newchat_empty.png")
    }

    @Config(qualifiers = "ru-w360dp-h780dp-xxhdpi", fontScale = 1.3f)
    @Test fun newChat_searchLabelOneLineLargeFont() {
        show(listOf(contact(1, "Анна", "anna")))
        assertEquals(1, compose.onNodeWithTag("newchat_search_label", useUnmergedTree = true).layout().lineCount)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_newchat_fs13.png")
    }
}
