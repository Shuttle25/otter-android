package app.ottermsg.feature.groups

import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.absoluteValue

private fun ComposeContentTestRule.bounds(tag: String) = onNodeWithTag(tag, useUnmergedTree = true).getBoundsInRoot()
private fun DpRect.cx() = (left + right) / 2
private fun near(a: Dp, b: Dp, tol: Dp = 1.dp) = assertTrue("$a vs $b", (a - b).value.absoluteValue <= tol.value)

/** D160 items 8–9: group name centred alone under the avatar; action rows and member rows start text on one line. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class AlignmentGroupTest {
    @get:Rule val compose = createComposeRule()

    private fun member(seed: Int, name: String, admin: Boolean = false, me: Boolean = false) =
        MemberUi(ByteArray(16) { seed.toByte() }, name, admin, me)

    private val ui = GroupInfoUi(loaded = true, groupId = ByteArray(16) { 7 }, name = "Семья", iAmAdmin = true, members = listOf(
        member(1, "Вы", admin = true, me = true), member(2, "Мама"), member(3, "Борис"),
    ))

    @Test fun groupAdmin_nameCentredAndOneTextLine() {
        compose.setContent { OtterTheme(ThemeMode.LIGHT) { GroupInfoScreen(ui, false, {}, {}, GroupActions()) } }
        // the pencil is shown and does not push the name off the avatar's axis
        compose.onNodeWithContentDescription("Изменить название").assertExists()
        near(compose.bounds("group_name").cx(), compose.bounds("group_avatar").cx())
        val rows = compose.onAllNodesWithTag("row_text", useUnmergedTree = true)
        val n = rows.fetchSemanticsNodes().size
        assertEquals("add members + 3 members + leave", 5, n)
        (0 until n).forEach { near(rows[it].getBoundsInRoot().left, 68.dp, 0.5.dp) }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_group_admin.png")
    }
}
