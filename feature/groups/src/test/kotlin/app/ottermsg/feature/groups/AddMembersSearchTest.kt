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

/** M18 final review M2: Add members' search is the shared search field (with the magnifier). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru")
class AddMembersSearchTest {
    @get:Rule val compose = createComposeRule()

    @Test fun addMembersUsesTheSharedSearchField() {
        compose.setContent { OtterTheme { AddMembersScreen(AddMembersUi(), onBack = {}, onQuery = {}, onToggle = {}, onAdd = {}) } }
        compose.onNodeWithTag(SEARCH_ICON_TAG, useUnmergedTree = true).assertExists()
    }
}
