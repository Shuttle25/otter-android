package app.ottermsg.feature.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import app.ottermsg.core.database.model.ConversationSummary
import app.ottermsg.core.database.model.MessageKind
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
import java.time.ZoneId
import java.util.Locale

/** D147: a file's preview is «📎 Файл» or «📎 подпись», with the author in groups. Roborazzi captures stay under build/. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class ChatRowFileTest {
    @get:Rule val compose = createComposeRule()

    @Test fun mapping() {
        val anna = ByteArray(16) { 1 }
        fun summary(group: Boolean) = ConversationSummary(id = 1, title = "Семья", peerUserId = if (group) null else anna, unread = 1,
            lastActivityMs = 0, lastBody = "подпись", lastStatus = null, lastOutgoing = false, lastKind = MessageKind.FILE,
            groupId = if (group) ByteArray(16) { 9 } else null, lastSenderId = anna)
        val rows = chatRows(listOf(summary(true), summary(false)), 0, ZoneId.of("UTC"), Locale("ru"),
            Names(mapOf(Names.run { anna.hex() } to "Анна")))
        assertTrue(rows.all { it.file && !it.photo })
        assertEquals("подпись", rows[0].preview)
        assertEquals("Анна", rows[0].authorName)
        assertEquals(null, rows[1].authorName)
    }

    private fun row(id: Long, title: String, caption: String, outgoing: Boolean = false, author: String? = null) =
        ChatRow(id, title, ByteArray(16) { id.toByte() }, preview = caption, previewIsSystem = false, outgoing = outgoing,
            status = if (outgoing) 3 else null, time = "14:30", unread = if (outgoing) 0 else 1, isGroup = author != null,
            authorName = author, file = true)

    @Test fun previewsAndScreenshots() {
        var mode by mutableStateOf(ThemeMode.LIGHT)
        compose.setContent {
            OtterTheme(mode) {
                Column(Modifier.background(MaterialTheme.colorScheme.background)) {
                    ChatRowItem(row(1, "Мама", ""), ByteArray(0), Names.Empty) {}
                    ChatRowItem(row(2, "Семья", "Договор", author = "Папа"), ByteArray(0), Names.Empty) {}
                    ChatRowItem(row(3, "Анна", "", outgoing = true), ByteArray(0), Names.Empty) {}
                }
            }
        }
        compose.onNodeWithText("📎 Файл", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Папа: 📎 Договор", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Вы: 📎 Файл", useUnmergedTree = true).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/chat_rows_file_light.png")
        mode = ThemeMode.DARK
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/chat_rows_file_dark.png")
    }
}
