package app.ottermsg.feature.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.ottermsg.core.database.model.ConversationSummary
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.ZoneId
import java.util.Locale

/** M12 (D146): muted chats in the list: mark, grey badge, long-press menu. Roborazzi captures stay under build/. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class ChatRowMuteTest {
    @get:Rule val compose = createComposeRule()

    private fun row(id: Long, title: String, unread: Int, muted: Boolean) =
        ChatRow(id, title, ByteArray(16) { id.toByte() }, preview = "Привет, как дела?", previewIsSystem = false,
            outgoing = false, status = null, time = "12:00", unread = unread, muted = muted)

    private fun hasDescriptionSubstring(s: String) = SemanticsMatcher("contentDescription contains $s") {
        it.config.getOrNull(SemanticsProperties.ContentDescription)?.any { d -> d.contains(s) } == true
    }

    @Test fun mappingCarriesMute() {
        val s = ConversationSummary(id = 1, title = "Анна", peerUserId = ByteArray(16) { 1 }, unread = 2, lastActivityMs = 1,
            lastBody = "hi", lastStatus = null, lastOutgoing = false, lastKind = 0, muted = true)
        assertTrue(chatRows(listOf(s), 2, ZoneId.of("UTC"), Locale("ru")).single().muted)
        assertFalse(chatRows(listOf(s.copy(muted = false)), 2, ZoneId.of("UTC"), Locale("ru")).single().muted)
    }

    @Test fun mutedRowAndLongPressMenu() {
        val toggled = mutableListOf<Pair<Long, Boolean>>()
        var opened = 0
        compose.setContent {
            OtterTheme { ChatRowItem(row(5, "Анна", 3, muted = true), ByteArray(0), Names.Empty, onClick = { opened++ },
                onToggleMute = { id, m -> toggled += id to m }) }
        }
        compose.onNode(hasDescriptionSubstring("без звука")).assertExists()
        compose.onNodeWithText("Анна").performTouchInput { longClick() }
        compose.onNodeWithText("Включить уведомления").performClick()
        assertEquals(listOf(5L to false), toggled)
        compose.onNodeWithText("Анна").performClick()
        assertEquals(1, opened)
    }

    @Test fun unmutedRowOffersMute() {
        val toggled = mutableListOf<Pair<Long, Boolean>>()
        compose.setContent {
            OtterTheme { ChatRowItem(row(6, "Анна", 0, muted = false), ByteArray(0), Names.Empty, onClick = {},
                onToggleMute = { id, m -> toggled += id to m }) }
        }
        compose.onNode(hasDescriptionSubstring("без звука")).assertDoesNotExist()
        compose.onNodeWithText("Анна").performTouchInput { longClick() }
        compose.onNodeWithText("Без звука").performClick()
        assertEquals(listOf(6L to true), toggled)
    }

    @Test fun longClickIsAnnouncedWithItsAction() {
        compose.setContent {
            OtterTheme {
                Column {
                    ChatRowItem(row(8, "Анна", 0, muted = false), ByteArray(0), Names.Empty, onClick = {})
                    ChatRowItem(row(9, "Борис", 0, muted = true), ByteArray(0), Names.Empty, onClick = {})
                }
            }
        }
        fun label(l: String) = SemanticsMatcher("long-click label $l") { it.config.getOrNull(SemanticsActions.OnLongClick)?.label == l }
        compose.onNode(hasDescriptionSubstring("Анна")).assert(label("Без звука"))
        compose.onNode(hasDescriptionSubstring("Борис")).assert(label("Включить уведомления"))
    }

    @Test fun newsRowHasLongPressMenu() {
        val toggled = mutableListOf<Pair<Long, Boolean>>()
        compose.setContent {
            OtterTheme { ChatRowItem(row(7, "x", 0, muted = false).copy(news = true), ByteArray(0), Names.Empty, onClick = {},
                onToggleMute = { id, m -> toggled += id to m }) }
        }
        compose.onNodeWithText("Новости Выдры").performTouchInput { longClick() }
        compose.onNodeWithText("Без звука").performClick()
        assertEquals(listOf(7L to true), toggled)
    }

    @Test fun screenshots() {
        var mode by mutableStateOf(ThemeMode.LIGHT)
        compose.setContent {
            OtterTheme(mode) {
                // the Scaffold of the real screen sets the content colour
                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
                Column(Modifier.background(MaterialTheme.colorScheme.background)) {
                    ChatRowItem(row(1, "Анна", 0, muted = false), ByteArray(0), Names.Empty) {}
                    ChatRowItem(row(2, "Борис", 3, muted = false), ByteArray(0), Names.Empty) {}
                    ChatRowItem(row(3, "Семья и друзья: очень длинное название чата для проверки обрезки", 0, muted = true), ByteArray(0), Names.Empty) {}
                    ChatRowItem(row(4, "Вера", 3, muted = true), ByteArray(0), Names.Empty) {}
                }
                }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/chat_rows_mute_light.png")
        mode = ThemeMode.DARK
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/chat_rows_mute_dark.png")
    }
}
