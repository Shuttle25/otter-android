package app.ottermsg.feature.conversation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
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
import app.ottermsg.core.data.media.FileNames
import app.ottermsg.core.data.media.FileState
import app.ottermsg.core.data.media.FileUi
import app.ottermsg.core.ui.components.DeliveryStatus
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
private fun DpRect.cy() = (top + bottom) / 2
private fun DpRect.cx() = (left + right) / 2
private fun near(a: Dp, b: Dp, tol: Dp = 1.dp) = assertTrue("$a vs $b", (a - b).value.absoluteValue <= tol.value)

private fun SemanticsNodeInteraction.layout(): TextLayoutResult {
    val out = mutableListOf<TextLayoutResult>()
    fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(out)
    return out.first()
}

/** D160 items 1–7: composer axis, notice, file bubble slot, undecryptable chip, message info. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class AlignmentConversationTest {
    @get:Rule val compose = createComposeRule()

    private fun composerOneAxis(image: String) {
        compose.setContent { OtterTheme(ThemeMode.LIGHT) { MessageComposer("", false, {}, {}) } }
        val field = compose.bounds("composer_field")
        assertTrue("one-line field ${field.bottom - field.top}", field.bottom - field.top <= 48.5.dp || image.endsWith("fs13"))
        listOf("composer_attach", "composer_camera", "composer_send").forEach { near(compose.bounds(it).cy(), field.cy()) }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$image.png")
    }

    @Test fun composer_oneAxis() = composerOneAxis("m14_composer_1line")

    @Config(qualifiers = "ru-w360dp-h780dp-xxhdpi", fontScale = 1.3f)
    @Test fun composer_oneAxis_largeFont() = composerOneAxis("m14_composer_fs13")

    @Test fun composer_longDraft_buttonsAtBottom() {
        val long = "Мама, мы выезжаем в субботу утром, будем к обеду. Купить что-нибудь по дороге? Хлеб, молоко, яблоки."
        compose.setContent { OtterTheme(ThemeMode.LIGHT) { MessageComposer(long, false, {}, {}) } }
        val field = compose.bounds("composer_field")
        assertTrue("several lines: ${field.bottom - field.top}", field.bottom - field.top > 80.dp)
        val bottoms = listOf("composer_attach", "composer_camera", "composer_send").map { compose.bounds(it).bottom }
        bottoms.forEach { near(it, bottoms[0]); assertTrue("$it vs ${field.bottom}", field.bottom - it <= 4.dp && it <= field.bottom + 0.5.dp) }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_composer_4lines.png")
    }

    @Test fun notice_wrappedTextCentred() {
        compose.setContent {
            OtterTheme(ThemeMode.LIGHT) { Box(Modifier.width(220.dp)) { NotMemberNotice() } }
        }
        val node = compose.onNodeWithText("Вы больше не участник этой группы")
        node.assertExists()
        val layout = node.layout()
        assertTrue("wraps: ${layout.lineCount}", layout.lineCount >= 2)
        assertEquals(TextAlign.Center, layout.layoutInput.style.textAlign)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_notice_2lines.png")
    }

    private fun file(state: FileState, name: String = "Отчёт за ноябрь.pdf") =
        FileUi(name, 2_516_582, FileNames.kind(name), FileNames.risky(name), state, if (state == FileState.MOVING) 0.4f else 0f,
            false, false, null, false)

    private fun msg(id: Long) = MessageUi(id, false, "", 0, DeliveryStatus.DELIVERED, false, "Мама", file = id)

    @Test fun fileBubble_oneLeadingSlot() {
        val states = listOf(FileState.REMOTE, FileState.MOVING, FileState.READY, FileState.FAILED)
        compose.setContent {
            OtterTheme(ThemeMode.LIGHT) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        states.forEachIndexed { i, s -> FileBubble(msg(i + 1L), file(s)) }
                    }
                }
            }
        }
        val names = compose.onAllNodesWithTag("file_name", useUnmergedTree = true).fetchSemanticsNodes()
        val tiles = compose.onAllNodesWithTag("file_tile", useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(4, names.size); assertEquals(4, tiles.size)
        val lefts = names.indices.map { compose.onAllNodesWithTag("file_name", useUnmergedTree = true)[it].getBoundsInRoot().left }
        lefts.forEach { near(it, lefts[0], 0.5.dp) }
        val failedTile = compose.onAllNodesWithTag("file_tile", useUnmergedTree = true)[3].getBoundsInRoot()
        val failedName = compose.onAllNodesWithTag("file_name", useUnmergedTree = true)[3].getBoundsInRoot()
        near(failedTile.top, failedName.top, 2.dp)
        tiles.indices.forEach {
            val t = compose.onAllNodesWithTag("file_tile", useUnmergedTree = true)[it].getBoundsInRoot()
            near(t.right - t.left, 48.dp, 0.5.dp)
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_file_states.png")
    }

    @Test fun undecryptable_centredChip() {
        val m = MessageUi(2, outgoing = false, text = "", sentMs = 0, status = DeliveryStatus.DELIVERED, system = true, authorName = "Мама")
        compose.setContent {
            OtterTheme(ThemeMode.LIGHT) {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxWidth()) { MessageBubble(m, firstInGroup = true) }
            }
        }
        val root = compose.onRoot().getBoundsInRoot()
        near(compose.bounds("undecryptable_chip").cx(), root.cx())
        // TalkBack label unchanged
        compose.onNode(SemanticsMatcher("system text") { n ->
            n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty().contains("Не удалось прочитать сообщение")
        }).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_undecryptable.png")
    }

    @Config(qualifiers = "ru-w360dp-h780dp-xxhdpi", fontScale = 1.3f)
    @Test fun messageInfo_longNameLargeFont() {
        val longName = "Александра Константиновна Преображенская-Тихомирова из Санкт-Петербурга"
        val ui = MessageInfoUi(loaded = true, text = "привет", total = 2, delivered = 2, read = 1, rows = listOf(
            RecipientRow(longName, RecipientState.READ, 1_000_000, true),
            RecipientRow("Борис", RecipientState.DELIVERED, 1_000_000, true),
        ))
        compose.setContent { OtterTheme(ThemeMode.LIGHT) { MessageInfoScreen(ui) {} } }
        val name = compose.onNodeWithText(longName, useUnmergedTree = true)
        val nameLayout = name.layout()
        assertTrue("name lines ${nameLayout.lineCount}", nameLayout.lineCount <= 2)
        val w = name.getBoundsInRoot().let { it.right - it.left }
        assertTrue("name width $w", w >= 120.dp)
        val state = compose.onNodeWithText("Прочитано, ", substring = true, useUnmergedTree = true)
        assertEquals(1, state.layout().lineCount)
        assertEquals(1, compose.onNodeWithText("Доставлено, ", substring = true, useUnmergedTree = true).layout().lineCount)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_msginfo_fs13.png")
    }
}
