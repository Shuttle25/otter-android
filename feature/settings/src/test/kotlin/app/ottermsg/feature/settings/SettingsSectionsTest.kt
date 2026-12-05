package app.ottermsg.feature.settings

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.ottermsg.core.network.ConnectionState
import app.ottermsg.core.ui.theme.OtterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settings is grouped under five section headers (D170, F2) and the network row is titled «Сеть» (F3). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru-w360dp-h2400dp")
class SettingsSectionsTest {
    @get:Rule val compose = createComposeRule()

    private fun y(text: String) = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y
    private fun title(n: SemanticsNode) = n.config.getOrNull(SemanticsProperties.Text)!!.joinToString("") { it.text }

    @Test fun sectionsInOrder() {
        compose.setContent { OtterTheme { SettingsScreen(SettingsUi(connection = onlineState(), fsiBlocked = true), versionText = "Otter 1 (abc)") } }
        val headings = compose.onAllNodes(isHeading(), useUnmergedTree = true).fetchSemanticsNodes().sortedBy { it.positionInRoot.y }.map(::title)
        assertEquals(listOf("Настройки", "Общие", "Приватность", "Данные", "Звонки", "Сеть"), headings)
        val layout = listOf(
            "Общие" to listOf("Пригласить в семью", "Уведомления", "Оформление", "Фото и память"),
            "Приватность" to listOf("Блокировка приложения", "Запрет скриншотов", "Показывать меня в каталоге сети"),
            "Данные" to listOf("Резервная копия", "Фраза восстановления"),
            "Звонки" to listOf("Звонки только через сервер", "Экономить трафик в видеозвонках", "Разрешить звонки на заблокированном экране"),
            "Сеть" to listOf("Сеть", "Otter 1 (abc)"),
        )
        // each header sits above its rows, rows in order; the whole sequence is strictly top to bottom
        val flat = layout.flatMap { (h, rows) -> listOf(h) + rows }
        // «Сеть» is both a header and a row title: the first match is the header, the second the row
        fun yAt(t: String, i: Int) = compose.onAllNodesWithText(t, useUnmergedTree = true)[i].fetchSemanticsNode().positionInRoot.y
        val ys = layout.flatMap { (h, rows) ->
            listOf(if (h == "Сеть") yAt(h, 0) else y(h)) + rows.map { r -> if (r == "Сеть") yAt(r, 1) else y(r) }
        }
        assertTrue("$flat in order: $ys", ys.zipWithNext().all { (a, b) -> a < b })
    }

    @Test fun profileRowIsAboveTheFirstHeader() {
        compose.setContent { OtterTheme { SettingsScreen(SettingsUi(ProfileHeader("Алиса", "alice", ByteArray(16)))) } }
        assertTrue(y("Алиса") < y("Общие"))
    }

    private fun networkRow(state: ConnectionState, subtitle: String) {
        var opened = 0
        compose.setContent { OtterTheme { SettingsScreen(SettingsUi(connection = state), onNetwork = { opened++ }) } }
        // header + row title
        compose.onAllNodesWithText("Сеть", useUnmergedTree = true).assertCountEquals(2)
        compose.onNodeWithText(subtitle, useUnmergedTree = true).assertExists()
        compose.onNodeWithText(subtitle).performScrollTo().performClick()
        assertEquals(1, opened)
    }

    @Test fun networkRowTitleIsNetwork() = networkRow(onlineState(), "Подключено · n1 · WSS")
    @Test fun networkRowTitleIsNetworkConnecting() = networkRow(ConnectionState.Connecting, "Подключаемся…")
    @Test fun networkRowTitleIsNetworkOffline() = networkRow(ConnectionState.Offline, "Нет подключения")
}
