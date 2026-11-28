package app.ottermsg.feature.conversation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.ottermsg.core.ui.theme.OtterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** D149: the chat header opens the contact profile (1:1), group info (groups) and nothing in the news chat. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class HeaderTapTest {
    @get:Rule val compose = createComposeRule()

    @Test fun headerTapByChatType() {
        var ui by mutableStateOf(ConversationUi(loaded = true, title = "Анна", canCall = true))
        var profile = 0; var info = 0
        compose.setContent {
            OtterTheme { ConversationScreen(ui, "", false, {}, {}, {}, {}, {}, onOpenGroupInfo = { info++ }, onOpenProfile = { profile++ }) }
        }
        compose.onNodeWithText("Анна").performClick()
        assertEquals(1 to 0, profile to info)
        ui = ConversationUi(loaded = true, title = "Семья", isGroup = true, memberCount = 3)
        compose.onNodeWithText("Семья").performClick()
        assertEquals(1 to 1, profile to info)
        ui = ConversationUi(loaded = true, isNews = true, canWrite = false)
        compose.onNodeWithText("Новости Выдры").assertHasNoClickAction()
        assertEquals(1 to 1, profile to info)
    }
}
