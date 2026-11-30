package app.ottermsg.feature.onboarding

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import app.ottermsg.feature.onboarding.screens.PhraseScreen
import app.ottermsg.feature.onboarding.screens.PrimaryButton
import app.ottermsg.feature.onboarding.screens.RegisteringScreen
import app.ottermsg.feature.onboarding.screens.RestoreWordsScreen
import app.ottermsg.feature.onboarding.screens.RestoringScreen
import app.ottermsg.feature.onboarding.screens.SecondaryButton
import app.ottermsg.feature.onboarding.screens.WelcomeScreen
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.absoluteValue

private fun ComposeContentTestRule.bounds(tag: String) = onNodeWithTag(tag, useUnmergedTree = true).getBoundsInRoot()
private fun DpRect.cy() = (top + bottom) / 2
private fun DpRect.cx() = (left + right) / 2
private fun near(a: Dp, b: Dp, tol: Dp = 1.dp) = assertTrue("$a vs $b", (a - b).value.absoluteValue <= tol.value)

/**
 * D160 items 22–25 (onboarding part): phrase in the shared grid, centred labels in full-width buttons (also wrapped at
 * font 1.3 / 360 dp), Welcome block centred, progress blocks centred in the screen, restore numbers as prefixes.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class AlignmentOnboardingTest {
    @get:Rule val compose = createComposeRule()

    private fun str(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun show(fontScale: Float = 1f, content: @Composable () -> Unit) = compose.setContent {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale)) { OtterTheme(ThemeMode.LIGHT) { content() } }
    }

    /** Every line of the text is drawn centred in the text's own box (± 1 dp). */
    private fun assertLinesCentred(text: String) {
        val node = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        val r = results.single()
        val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
        // a single line shrinks its box to the text (then the box itself must be centred); a wrapped text is laid out
        // at the full width, where each line must sit in the middle
        val mid = r.multiParagraph.width / 2f
        for (line in 0 until r.lineCount) {
            val c = (r.getLineLeft(line) + r.getLineRight(line)) / 2f
            assertTrue("line $line of «$text»: $c vs $mid px", (c - mid).absoluteValue / density <= 1f)
        }
    }

    @Test fun onboardingPhraseUsesTheGrid() {
        val words = List(24) { "w$it" }
        show { PhraseScreen(words, onDone = {}, onBack = {}) }
        near(compose.bounds("phrase_word_8").left, compose.bounds("phrase_word_9").left, 0.5.dp)
        val centre = compose.onRoot().getBoundsInRoot().cx()
        assertTrue(compose.bounds("phrase_word_12").left > centre)
        assertTrue(compose.bounds("phrase_word_11").right < centre)
        compose.onNodeWithText("1. w0").assertExists()       // TalkBack: one node per numbered word, as before
        compose.onNodeWithText("13. w12").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_onb_phrase.png")
    }

    @Test fun wrappedButtonLabelsAreCentred() {
        val long = "Восстановить аккаунт из резервной копии на сервере и продолжить"
        val short = "Назад к выбору способа восстановления аккаунта, если что-то не так"
        show(1.3f) {
            androidx.compose.foundation.layout.Column {
                PrimaryButton(long, {})
                SecondaryButton(short, {})
            }
        }
        for (t in listOf(long, short)) {
            assertTrue("«$t» must wrap at font 1.3", compose.onNodeWithText(t, useUnmergedTree = true).getBoundsInRoot().let { it.bottom - it.top } > 30.dp)
            assertLinesCentred(t)
            // the merged node is the button itself
            near(compose.onNodeWithText(t, useUnmergedTree = true).getBoundsInRoot().cx(), compose.onNodeWithText(t).getBoundsInRoot().cx())
        }
    }

    @Test fun welcomeBlockIsCentred() {
        show(1.3f) { WelcomeScreen(onJoin = {}, onRestore = {}) }
        val centre = compose.onRoot().getBoundsInRoot().cx()
        for (id in listOf(R.string.onb_welcome_title, R.string.onb_welcome_text, R.string.onb_welcome_privacy)) {
            near(compose.onNodeWithText(str(id), useUnmergedTree = true).getBoundsInRoot().cx(), centre)
            assertLinesCentred(str(id))
        }
        for (id in listOf(R.string.onb_welcome_join, R.string.onb_welcome_restore)) assertLinesCentred(str(id))
        // the block sits in the middle of the area above the buttons (when it fits)
        val area = compose.bounds("onb_content")
        val top = compose.bounds("welcome_picture").top - area.top
        val bottom = area.bottom - compose.onNodeWithText(str(R.string.onb_welcome_privacy), useUnmergedTree = true).getBoundsInRoot().bottom
        if (top > 0.dp && bottom > 0.dp) near(top, bottom)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_welcome_fs13.png")
    }

    @Test fun registeringProgressIsCentred() {
        show { RegisteringScreen(OnboardingUiState(step = OnboardingStep.REGISTERING, registering = true), onRetry = {}, onBack = {}) }
        val area = compose.bounds("onb_content")
        val block = compose.bounds("onb_progress")
        near(block.cx(), area.cx())
        near(block.cy(), area.cy())
        assertLinesCentred(str(R.string.onb_registering))
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_registering.png")
    }

    @Test fun restoringProgressIsCentred() {
        show { RestoringScreen() }
        val area = compose.bounds("onb_content")
        val block = compose.bounds("onb_progress")
        near(block.cx(), area.cx())
        near(block.cy(), area.cy())
    }

    @Test fun restoreWordNumbersArePrefixesInsideEveryField() {
        val words = List(24) { if (it % 3 == 0) "abandon" else "" }
        show { RestoreWordsScreen(OnboardingUiState(restoreWords = words), onWord = { _, _ -> }, onSubmit = {}, onBack = {}) }
        for (i in 0 until 24) {
            val field = compose.bounds("restore_word_$i")
            val n = compose.onNodeWithText("${i + 1}.", useUnmergedTree = true).getBoundsInRoot()
            assertTrue("number ${i + 1} inside its field: $n in $field",
                n.left >= field.left && n.right <= field.right && n.top >= field.top && n.bottom <= field.bottom)
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_restore_words.png")
    }
}
