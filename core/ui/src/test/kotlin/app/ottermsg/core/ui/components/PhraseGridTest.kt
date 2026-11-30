package app.ottermsg.core.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.absoluteValue

private fun ComposeContentTestRule.bounds(tag: String) = onNodeWithTag(tag, useUnmergedTree = true).getBoundsInRoot()
private fun near(a: Dp, b: Dp, tol: Dp = 1.dp) = assertTrue("$a vs $b", (a - b).value.absoluteValue <= tol.value)

/** D160 items 21–22, rule 7: two columns (1–12 left, 13–24 right), numbers in a fixed right-aligned column. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class PhraseGridTest {
    @get:Rule val compose = createComposeRule()

    private val words = List(24) { "слово$it" }

    private fun show(fontScale: Float = 1f) = compose.setContent {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale)) {
            OtterTheme(ThemeMode.LIGHT) { PhraseGrid(words, Modifier.padding(16.dp)) }
        }
    }

    @Test fun wordsStartOnOneLineAndColumnsAreColumnMajor() {
        show()
        // rows 9 and 10: a one-digit and a two-digit number, the word starts at the same x
        near(compose.bounds("phrase_word_8").left, compose.bounds("phrase_word_9").left, 0.5.dp)
        near(compose.bounds("phrase_word_0").left, compose.bounds("phrase_word_11").left, 0.5.dp)
        val root = compose.onRoot().getBoundsInRoot()
        val centre = (root.left + root.right) / 2
        assertTrue("word 12 left", compose.bounds("phrase_word_11").right < centre)
        assertTrue("word 13 right", compose.bounds("phrase_word_12").left > centre)
        near(compose.bounds("phrase_word_12").top, compose.bounds("phrase_word_0").top, 0.5.dp)
        near(compose.bounds("phrase_word_12").left, compose.bounds("phrase_word_23").left, 0.5.dp)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_phrase_grid.png")
    }

    @Test fun talkBackReadsOneNodePerNumberedWord() {
        show()
        compose.onNodeWithText("1. слово0").assertExists()
        compose.onNodeWithText("24. слово23").assertExists()
        compose.onNodeWithText("1.").assertDoesNotExist()
    }

    @Test fun largeFontKeepsTheWordLine() {
        show(1.3f)
        near(compose.bounds("phrase_word_8").left, compose.bounds("phrase_word_9").left, 0.5.dp)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_phrase_grid_fs13.png")
    }
}
