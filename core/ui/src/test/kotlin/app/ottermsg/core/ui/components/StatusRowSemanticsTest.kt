package app.ottermsg.core.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.ottermsg.core.ui.theme.OtterTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** M18 Task 6 (Review Focus 5): a status row is read, not pressed: TalkBack must not say "button". */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru-w360dp-h640dp-xxhdpi")
class StatusRowSemanticsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun statusRowHasNoClickAndNoButtonRole() {
        compose.setContent { OtterTheme { OtterStatusRow("Быстрые уведомления", "Работают", Icons.Outlined.NotificationsActive) } }
        val n = compose.onNodeWithText("Быстрые уведомления", useUnmergedTree = false).fetchSemanticsNode()
        assertFalse(n.config.contains(SemanticsActions.OnClick))
        assertFalse(n.config.contains(SemanticsProperties.Role))
        compose.onNodeWithText("Работают").assertExists()
    }

    @Test fun titleAndStatusAreOneNodeAndRowIsAtLeast56dp() {
        compose.setContent { OtterTheme { OtterStatusRow("Быстрые уведомления", "Недоступны") } }
        compose.onNodeWithText("Быстрые уведомления").assertHeightIsAtLeast(56.dp)
        val texts = compose.onNodeWithText("Быстрые уведомления").fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }
        assertTrue(texts, texts.contains("Быстрые уведомления") && texts.contains("Недоступны"))
    }
}
