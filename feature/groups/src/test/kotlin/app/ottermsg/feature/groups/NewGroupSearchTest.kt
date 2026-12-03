package app.ottermsg.feature.groups

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import app.ottermsg.core.ui.components.SEARCH_ICON_TAG
import app.ottermsg.core.ui.theme.OtterTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** M18 F12: New group's member search is the shared search field (with the magnifier). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru")
class NewGroupSearchTest {
    @get:Rule val compose = createComposeRule()

    @Test fun newGroupUsesTheSharedSearchField() {
        compose.setContent { OtterTheme {
            NewGroupScreen(NewGroupUi(), onBack = {}, onName = {}, onFamily = {}, onQuery = {}, onToggle = {}, onCreate = {})
        } }
        compose.onNodeWithTag(SEARCH_ICON_TAG, useUnmergedTree = true).assertExists()
    }
}
