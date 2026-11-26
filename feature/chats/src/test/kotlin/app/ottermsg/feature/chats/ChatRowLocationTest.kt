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
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** M11 (D140): location previews are fixed text, never coordinates. Roborazzi captures stay under build/. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class ChatRowLocationTest {
    @get:Rule val compose = createComposeRule()

    private fun row(id: Long, title: String, live: Boolean, outgoing: Boolean = false, author: String? = null) =
        ChatRow(id, title, ByteArray(16) { id.toByte() }, preview = null, previewIsSystem = false, outgoing = outgoing,
            status = if (outgoing) 3 else null, time = "14:30", unread = if (outgoing) 0 else 1, isGroup = author != null,
            authorName = author, location = if (live) LocationPreview.LIVE else LocationPreview.PIN)

    @Test fun previewsAndScreenshots() {
        var mode by mutableStateOf(ThemeMode.LIGHT)
        compose.setContent {
            OtterTheme(mode) {
                Column(Modifier.background(MaterialTheme.colorScheme.background)) {
                    ChatRowItem(row(1, "Мама", live = false), ByteArray(0), Names.Empty) {}
                    ChatRowItem(row(2, "Семья", live = true, author = "Папа"), ByteArray(0), Names.Empty) {}
                    ChatRowItem(row(3, "Анна", live = true, outgoing = true), ByteArray(0), Names.Empty) {}
                }
            }
        }
        compose.onNodeWithText("📍 Местоположение", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Папа: 📍 Трансляция местоположения", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Вы: 📍 Трансляция местоположения", useUnmergedTree = true).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/chat_rows_location_light.png")
        mode = ThemeMode.DARK
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/chat_rows_location_dark.png")
    }
}
