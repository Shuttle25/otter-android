package app.ottermsg.feature.chats

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import app.ottermsg.core.ui.components.SEARCH_ICON_TAG
import app.ottermsg.core.ui.theme.OtterTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** M18 F10/F12: the invite screen is titled like the row that opens it; New chat uses the shared search field. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru")
class TitlesTest {
    @get:Rule val compose = createComposeRule()

    @Test fun inviteTitleMatchesSettingsRow() {
        compose.setContent { OtterTheme { InviteScreen(InviteUiState.Loading, onBack = {}, onRetry = {}) } }
        compose.onNodeWithText("Пригласить в семью").assertExists()
        compose.onNodeWithText("Приглашение").assertDoesNotExist()
    }

    @Test fun newChatUsesTheSharedSearchField() {
        compose.setContent { OtterTheme {
            NewChatScreen(emptyList(), "", {}, onFind = {}, searching = false, failed = null, onPick = {}, onBack = {},
                onInvite = {}, onNewGroup = {})
        } }
        compose.onNodeWithTag(SEARCH_ICON_TAG, useUnmergedTree = true).assertExists()
    }
}
