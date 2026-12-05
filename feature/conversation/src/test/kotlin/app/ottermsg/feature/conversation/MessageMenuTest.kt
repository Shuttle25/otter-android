package app.ottermsg.feature.conversation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.espresso.Espresso
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.toSize
import app.ottermsg.core.ui.components.MenuItemIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import app.ottermsg.core.ui.components.AnchoredMenu
import app.ottermsg.core.ui.components.DeliveryStatus
import app.ottermsg.core.ui.components.MenuAction
import app.ottermsg.core.ui.theme.OtterTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** F5 test chat: six one-line messages, all on screen at 360 x 640 dp; ids 1 (top) … 6 (bottom, by the composer). */
internal fun menuChat(): ConversationUi {
    val out = setOf(3L, 4L, 6L)
    val items = (1L..6L).map { id ->
        val o = id in out
        ConversationItem.Bubble(MessageUi(id, outgoing = o, text = "сообщение $id", sentMs = id * 60_000, status = DeliveryStatus.READ,
            system = false, authorName = if (o) "" else "Анна", pinnable = true), firstInGroup = true, lastInGroup = true)
    }
    return ConversationUi(loaded = true, title = "Анна", items = items)
}
internal const val TOP = 1L
internal const val MIDDLE = 3L
internal const val BOTTOM = 6L

/** The bubble whose TalkBack label holds «сообщение [id]». */
internal fun ComposeContentTestRule.bubble(id: Long): SemanticsNodeInteraction = onNode(SemanticsMatcher("bubble $id") { n ->
    n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty().contains("сообщение $id,")
})

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru")
class MessageMenuTest {
    @get:Rule val compose = createComposeRule()

    @Test fun longPressShowsMenuAndBackDismisses() {
        val m = MessageUi(1, outgoing = true, text = "Привет", sentMs = 0, status = DeliveryStatus.SENT, system = false, authorName = "")
        compose.setContent {
            OtterTheme {
                var open by remember { mutableStateOf(false) }
                MessageBubble(m, firstInGroup = true, onLongPress = { open = true }, menu = {
                    AnchoredMenu(open, alignEnd = true,
                        actions = listOf(MenuAction("Копировать") {}, MenuAction("Удалить у меня") {}),
                        onDismiss = { open = false })
                })
            }
        }
        compose.onNodeWithText("Копировать").assertDoesNotExist()
        compose.onNode(SemanticsMatcher("bubble") { n ->
            n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty().contains("Привет")
        }).performTouchInput { longClick() }
        compose.onNodeWithText("Копировать").assertExists()
        compose.onNodeWithText("Удалить у меня").assertExists()
        Espresso.pressBack()
        compose.waitForIdle()
        compose.onNodeWithText("Копировать").assertDoesNotExist()
    }

    // ---- F5 (D170): the menu at the bubble, the row highlight, icons ----

    private val selected = SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)

    /** Window-independent rectangle (screen px): the popup lives in its own window. */
    private fun SemanticsNodeInteraction.onScreen(): Rect {
        val n = fetchSemanticsNode()
        return Rect(n.layoutInfo.coordinates.positionOnScreen(), n.size.toSize())
    }

    private fun openChat() = compose.setContent { OtterTheme { ConversationScreen(menuChat(), "", false, {}, {}, {}, {}, {}) } }

    private fun longPress(id: Long) { compose.bubble(id).performTouchInput { longClick() }; compose.waitForIdle() }

    private fun assertSelectedRows(n: Int) = assertEquals(n, compose.onAllNodes(selected).fetchSemanticsNodes().size)

    /** A tap outside the popup: DOWN + UP on the popup's window at (-10, -10), as a real outside touch arrives. */
    private fun tapOutsideMenu() {
        val views = Class.forName("android.view.WindowManagerGlobal").let { c ->
            val g = c.getMethod("getInstance").invoke(null)
            c.getDeclaredField("mViews").apply { isAccessible = true }.get(g) as List<*>
        }
        val popup = views.filterIsInstance<View>().last { it.javaClass.name.contains("PopupLayout") }
        val t = SystemClock.uptimeMillis()
        compose.runOnUiThread {
            listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach { a ->
                MotionEvent.obtain(t, t, a, -10f, -10f, 0).also { popup.dispatchTouchEvent(it); it.recycle() }
            }
        }
        compose.waitForIdle()
    }

    @Config(qualifiers = "ru-w360dp-h640dp-xxhdpi")
    @Test fun longPressHighlightsAndOpensMenuAtBubble() {
        openChat()
        val gap = 8f * compose.density.density + 1f
        assertSelectedRows(0)
        // the top bubble has room below: the menu's top sits just under the bubble's bottom
        longPress(TOP)
        assertSelectedRows(1)
        compose.onNode(selected).assertExists()
        val top = compose.bubble(TOP).onScreen()
        var menu = compose.onNode(hasTestTag("anchored_menu")).onScreen()
        assertTrue("menu top ${menu.top} vs bubble bottom ${top.bottom}", menu.top >= top.bottom && menu.top - top.bottom <= gap)
        Espresso.pressBack(); compose.waitForIdle()
        // the bottom bubble sits on the composer: no room below, so the menu ends just above the bubble's top
        longPress(BOTTOM)
        assertSelectedRows(1)
        val bottom = compose.bubble(BOTTOM).onScreen()
        menu = compose.onNode(hasTestTag("anchored_menu")).onScreen()
        assertTrue("menu bottom ${menu.bottom} vs bubble top ${bottom.top}", menu.bottom <= bottom.top && bottom.top - menu.bottom <= gap)
    }

    @Config(qualifiers = "ru-w360dp-h640dp-xxhdpi")
    @Test fun highlightClearsOnDismiss() {
        openChat()
        longPress(MIDDLE); assertSelectedRows(1)
        Espresso.pressBack(); compose.waitForIdle()
        assertSelectedRows(0); compose.onNodeWithText("Копировать").assertDoesNotExist()

        longPress(MIDDLE); assertSelectedRows(1)
        tapOutsideMenu()
        assertSelectedRows(0); compose.onNodeWithText("Копировать").assertDoesNotExist()

        longPress(MIDDLE); assertSelectedRows(1)
        compose.onNodeWithText("Копировать").performClick(); compose.waitForIdle()
        assertSelectedRows(0); compose.onNodeWithText("Копировать").assertDoesNotExist()
    }

    /** M18 final review M1: a row that leaves composition clears menuFor; it does not come back highlighted. */
    @Config(qualifiers = "ru-w360dp-h640dp-xxhdpi")
    @Test fun menuClearsWhenItsRowLeavesTheList() {
        val full = menuChat()
        var ui by mutableStateOf(full)
        compose.setContent { OtterTheme { ConversationScreen(ui, "", false, {}, {}, {}, {}, {}) } }
        longPress(MIDDLE); assertSelectedRows(1)
        compose.onNodeWithText("Копировать").assertExists()
        ui = full.copy(items = full.items.filterNot { (it as ConversationItem.Bubble).message.localId == MIDDLE })
        compose.waitForIdle()
        ui = full
        compose.waitForIdle()
        assertSelectedRows(0)
        compose.onNodeWithText("Копировать").assertDoesNotExist()
    }

    @Test fun everyItemHasIcon() {
        // a 1:1 chat: Копировать / Закрепить / Удалить у меня; a group's own message adds «Сведения»
        val chat = menuChat()
        val ui = chat.copy(isGroup = true, memberCount = 2)
        compose.setContent { OtterTheme { ConversationScreen(ui, "", false, {}, {}, {}, {}, {}) } }
        longPress(MIDDLE) // outgoing
        val expected = mapOf("Копировать" to "Outlined.ContentCopy", "Закрепить" to "Outlined.PushPin",
            "Сведения" to "Outlined.Info", "Удалить у меня" to "Outlined.Delete")
        val items = compose.onAllNodesWithTag("anchored_menu_item").fetchSemanticsNodes()
        assertEquals(expected.size, items.size)
        val icons = compose.onAllNodesWithTag("anchored_menu_icon", useUnmergedTree = true).fetchSemanticsNodes()
            .map { it.config[MenuItemIcon] }
        assertEquals(expected.values.toList(), icons)
        expected.keys.forEach { compose.onNodeWithText(it).assertExists() }
    }
}
