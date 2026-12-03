package app.ottermsg.feature.media

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.ottermsg.core.data.media.SharedCounts
import app.ottermsg.core.ui.components.MediaPreview
import app.ottermsg.core.ui.theme.OtterTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** M18 F10/F11: the shared-media title is the profile row's text; both profile rows show their count as trailing text. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru")
class TitlesTest {
    @get:Rule val compose = createComposeRule()

    @Test fun mediaTitleMatchesProfileRow() {
        compose.setContent { OtterTheme {
            SharedMediaScreen("Анна", MediaTab.PHOTOS, emptyList(), emptyList(), "", emptyList(), emptyList(), onBack = {})
        } }
        compose.onNodeWithText("Медиа, файлы и ссылки").assertExists()
        compose.onNodeWithText("Анна").assertExists() // the contact-name subtitle stays
        compose.onNodeWithText("Вложения").assertDoesNotExist()
    }

    @Test fun countsAreTrailing() {
        val ui = ContactProfileUi(loaded = true, name = "Анна", username = "anna", seed = ByteArray(16), canCall = false,
            counts = SharedCounts(4, 3, 2, 1))
        compose.setContent { OtterTheme {
            ContactProfileScreen(ui, listOf(MediaPreview(1, null)), onBack = {}, onCall = {}, onToggleMute = {}, onOpenMedia = {})
        } }
        compose.onNodeWithText("Медиа, файлы и ссылки").assertExists() // title without the count
        compose.onNodeWithText("10").assertExists()                   // the count, its own text node
        compose.onNodeWithText("Места").assertExists()
        compose.onNodeWithText("1").assertExists()
    }
}
