package app.ottermsg.core.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import app.ottermsg.core.ui.theme.OtterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** M18 F12: one search field for New chat and New group: magnifier, single line, clear button only when not empty. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru")
class OtterSearchFieldTest {
    @get:Rule val compose = createComposeRule()

    @Test fun searchFieldHasIconAndClear() {
        var text by mutableStateOf("")
        compose.setContent { OtterTheme { OtterSearchField(text, { text = it }, "Поиск") } }
        compose.onNodeWithTag(SEARCH_ICON_TAG, useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Поиск").assertExists()
        compose.onNodeWithContentDescription("Очистить").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextInput("abc")
        assertEquals("abc", text)
        compose.onNodeWithContentDescription("Очистить").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals("", text)
        compose.onNodeWithContentDescription("Очистить").assertDoesNotExist()
    }
}

/** A settings row announces no role unless the caller asks for one. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru")
class OtterSettingsRowRoleTest {
    @get:Rule val compose = createComposeRule()
    private val hasRole = androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Role)

    @Test fun defaultRowHasNoRole() {
        compose.setContent { OtterTheme { OtterSettingsRow("Строка", onClick = {}) } }
        compose.onNodeWithText("Строка").assert(!hasRole)
    }

    @Test fun roleIsAppliedWhenAsked() {
        compose.setContent { OtterTheme { OtterSettingsRow("Строка", onClick = {}, role = androidx.compose.ui.semantics.Role.Button) } }
        compose.onNodeWithText("Строка").assert(hasRole)
    }
}
