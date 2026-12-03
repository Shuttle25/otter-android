package app.ottermsg.core.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.ottermsg.core.ui.R
import app.ottermsg.core.ui.theme.OtterTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** M18 Task 8 (F14): an empty list shows a 40 dp icon above its text; every feature call has an icon or an illustration. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru-w360dp-h640dp-xxhdpi")
class EmptyStateIconTest {
    @get:Rule val compose = createComposeRule()

    @Test fun iconIsDrawnAt40dpAboveTheText() {
        compose.setContent { OtterTheme { OtterEmptyState(null, "Фото пока нет", icon = Icons.Outlined.PhotoLibrary) } }
        compose.onNodeWithTag("empty_icon").assertWidthIsEqualTo(40.dp).assertHeightIsEqualTo(40.dp)
        val icon = compose.onNodeWithTag("empty_icon").fetchSemanticsNode().boundsInRoot
        val text = compose.onNodeWithText("Фото пока нет").fetchSemanticsNode().boundsInRoot
        assertTrue(icon.bottom <= text.top)
    }

    @Test fun noIconWhenNoneGiven() {
        compose.setContent { OtterTheme { OtterEmptyState(null, "Пусто") } }
        compose.onNodeWithTag("empty_icon").assertDoesNotExist()
    }

    @Test fun noIconWhenAnIllustrationIsShown() {
        compose.setContent { OtterTheme { OtterEmptyState(null, "Пусто", illustration = R.drawable.otter_empty_chat, icon = Icons.Outlined.PhotoLibrary) } }
        compose.onNodeWithTag("empty_icon").assertDoesNotExist()
    }

    /** Guard: scans feature/ sources; a call with neither `illustration` nor `icon` is a plain grey text. */
    @Test fun everyFeatureEmptyStateHasAnIconOrAnIllustration() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "feature") }.first { it.isDirectory }
        val bad = mutableListOf<String>()
        var calls = 0
        root.walkTopDown().filter { it.isFile && it.extension == "kt" && "/src/main/" in it.path }.forEach { f ->
            val src = f.readText()
            Regex("""\bOtterEmptyState\(""").findAll(src).forEach { m ->
                calls++
                var depth = 1; var i = m.range.last + 1
                while (i < src.length && depth > 0) { if (src[i] == '(') depth++ else if (src[i] == ')') depth--; i++ }
                val args = src.substring(m.range.last + 1, i)
                if (!Regex("""\b(illustration|icon)\s*=""").containsMatchIn(args)) {
                    bad += "${f.relativeTo(root)}:${src.substring(0, m.range.first).count { it == '\n' } + 1}"
                }
            }
        }
        assertTrue("scan found no calls", calls >= 4)
        assertTrue("OtterEmptyState without icon or illustration: $bad", bad.isEmpty())
    }
}
