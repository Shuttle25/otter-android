package app.ottermsg.core.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.ottermsg.core.ui.theme.OtterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** M18 Task 5: the shared «feature off» layout. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru-w360dp-h640dp-xxhdpi")
class OtterIntroTest {
    @get:Rule val compose = createComposeRule()

    @Test fun buttonIsFullWidthOnTheGuttersAndAtLeast48dpAtFont13() {
        RuntimeEnvironment.setFontScale(1.3f)
        compose.setContent { OtterTheme { OtterIntro(Icons.Outlined.Lock, "Текст", "Включить", onAction = {}) } }
        val b = compose.onNodeWithText("Включить")
        b.assertHeightIsAtLeast(48.dp)
        b.assertWidthIsEqualTo(360.dp - 32.dp)
        assertEquals(16.dp, b.getUnclippedBoundsInRoot().left)
    }

    @Test fun actionAndSecondaryAreSeparateClicks() {
        var a = 0; var s = 0
        compose.setContent { OtterTheme { OtterIntro(Icons.Outlined.Lock, "Текст", "Включить", { a++ }, secondary = "Позже", onSecondary = { s++ }) } }
        compose.onNodeWithText("Текст").assertExists()
        compose.onNodeWithText("Включить").performClick()
        compose.onNodeWithText("Позже").performClick()
        assertEquals(1, a); assertEquals(1, s)
    }

    @Test fun noSecondaryByDefault() {
        compose.setContent { OtterTheme { OtterIntro(Icons.Outlined.Lock, "Текст", "Включить", {}) } }
        compose.onNodeWithText("Позже").assertDoesNotExist()
    }
}
