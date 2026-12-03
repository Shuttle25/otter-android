package app.ottermsg.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import app.ottermsg.core.data.network.EndpointRow
import app.ottermsg.core.data.network.NodeRow
import app.ottermsg.core.data.push.PushMode
import app.ottermsg.core.data.security.PinResult
import app.ottermsg.core.data.settings.Settings
import app.ottermsg.core.network.ConnectionState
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
import java.time.ZoneOffset
import kotlin.math.absoluteValue

/** Unclipped bounds (rows scrolled out of the 780 dp window still count; getBoundsInRoot would clip them). */
private fun SemanticsNode.dpBounds(d: Float) =
    DpRect((positionInRoot.x / d).dp, (positionInRoot.y / d).dp, ((positionInRoot.x + size.width) / d).dp, ((positionInRoot.y + size.height) / d).dp)
private fun ComposeContentTestRule.bounds(tag: String) = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().let { it.dpBounds(it.layoutInfo.density.density) }
private fun ComposeContentTestRule.allBounds(tag: String) =
    onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().map { it.dpBounds(it.layoutInfo.density.density) }
private fun near(a: Dp, b: Dp, tol: Dp = 1.dp) = assertTrue("$a vs $b", (a - b).value.absoluteValue <= tol.value)
private val DpRect.width get() = right - left

/** Screen width of the qualifiers below. */
private val SCREEN = 360.dp

/**
 * D160 items 16–20: settings screens have one text start line, and every trailing chevron or switch ends on the
 * 16 dp gutter.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class AlignmentSettingsTest {
    @get:Rule val compose = createComposeRule()

    /** All row titles start on one line; returns it. */
    private fun oneTextLine(expectedRows: Int): Dp {
        val rows = compose.allBounds("row_text")
        assertEquals("rows with a title", expectedRows, rows.size)
        rows.forEach { near(it.left, rows[0].left, 0.5.dp) }
        return rows[0].left
    }

    /**
     * Every trailing control ends on the 16 dp gutter. A chevron's slot is the 24 dp Material icon box, whose glyph
     * ends 8 dp before the box's right edge (path `…l6 6-6 6…` ends at x = 16 of 24); a switch is drawn edge to edge.
     */
    private fun trailingOnGutter(expected: Int) {
        val trailing = compose.allBounds("row_trailing")
        assertEquals("chevrons + switches", expected, trailing.size)
        trailing.forEach {
            val visibleRight = if ((it.width - 24.dp).value.absoluteValue < 0.5f) it.right - 8.dp else it.right
            near(visibleRight, SCREEN - 16.dp)
        }
    }

    private val ui = SettingsUi(profile = ProfileHeader("Анна Петрова", "anna", ByteArray(16) { 3 }),
        connection = ConnectionState.Connecting, appLockOn = true, fsiBlocked = true)

    private fun settings() {
        compose.setContent { OtterTheme(ThemeMode.LIGHT) { SettingsScreen(ui, versionText = "Otter 0.16.0 (abc1234)") } }
        // profile: 16 gutter + 48 avatar + 12 gap
        near(compose.bounds("profile_text").left, 76.dp, 0.5.dp)
        // invite, notifications, appearance, photos, app lock, no screenshots, catalog, backup, phrase, network,
        // relay only, video saver, full-screen fix
        near(oneTextLine(13), 56.dp, 0.5.dp)
        // 9 chevron rows + the profile chevron + 4 switches (no screenshots, catalog, relay only, video saver)
        trailingOnGutter(14)
    }

    @Test fun settingsMain() {
        settings()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_settings.png")
    }

    @Config(qualifiers = "ru-w360dp-h780dp-xxhdpi", fontScale = 1.3f)
    @Test fun settingsMainLargeFont() {
        settings()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_settings_fs13.png")
    }

    @Test fun appLockTrailing() {
        compose.setContent { OtterTheme(ThemeMode.LIGHT) { Column {
            AppLockSetupContent(AppLockUi(enabled = true, biometric = true, biometricAvailable = true), onEnable = { _, _ -> },
                onBiometric = {}, onTimeout = {}, check = { PinResult.Ok }, onChangePin = { _, _ -> }, onDisable = {})
        } } }
        // fingerprint switch + «Сменить PIN» + «Выключить»
        trailingOnGutter(3)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_applock.png")
    }

    private fun notifications() {
        compose.setContent { OtterTheme(ThemeMode.LIGHT) {
            NotificationsScreen(NotificationsUi(PushMode.SAVER, enabled = true, googleWake = false), systemOn = false,
                onBack = {}, onEnabled = {}, onSystem = {})
        } }
        // fast status, saver mode, blocked, show, Google wake, wake-off warning, system settings: after a 24 dp icon + 16 dp gap
        near(oneTextLine(7), 56.dp, 0.5.dp)
        trailingOnGutter(3)
    }

    @Test fun notificationsOneTextLine() {
        notifications()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_notifications.png")
    }

    @Config(qualifiers = "ru-w360dp-h780dp-xxhdpi", fontScale = 1.3f)
    @Test fun notificationsLargeFont() {
        notifications()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_notifications_fs13.png")
    }

    @Test fun photoStorageOneTextLine() {
        compose.setContent { OtterTheme(ThemeMode.LIGHT) {
            PhotoStorageScreen(Settings.AUTO_WIFI, save = false, sizes = 5_000L to 123_000L, onBack = {}, onAuto = {},
                onSave = {}, onClear = {})
        } }
        // three radio rows start after the radio button; the gallery switch, the cache and the stored rows start on the
        // gutter, like the section headers (F7)
        val rows = compose.allBounds("row_text")
        assertEquals(6, rows.size)
        rows.take(3).forEach { near(it.left, 56.dp, 0.5.dp) }
        rows.drop(3).forEach { near(it.left, 16.dp, 0.5.dp) }
        trailingOnGutter(1)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_photostorage.png")
    }

    @Test fun networkNodesOnTheIconTextLine() {
        val now = 1_700_046_000_000L
        fun ep(name: String, success: Long? = null) = EndpointRow("k$name", "u", name, false, success, null, success?.let { 80L }, 0, 0)
        val u = NetworkStatusUi(connection = ConnectionState.Connecting, sinceMs = null, network = "wifi", operator = "",
            nodes = listOf(NodeRow("fi", listOf(ep("wss:443", now - 60_000)), version = "0.11.0"), NodeRow("ru", listOf(ep("wss:27443")))),
            pushMode = PushMode.FAST, googleWake = true, lastWakeMs = now - 300_000, nowMs = now, networkCode = "92144 18366 54483")
        compose.setContent { OtterTheme(ThemeMode.LIGHT) {
            NetworkStatusContent(u, batteryRestricted = false, onBack = {}, onBattery = {}, onAppDetails = {}, onNetLog = {},
                zone = ZoneOffset.UTC)
        } }
        // code, now, phone network, 2 nodes, notifications, battery, autostart, net log
        near(oneTextLine(9), 56.dp, 0.5.dp)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_network.png")
    }

    @Test fun recoveryPhraseUsesTheGrid() { // D160 item 21: fixed right-aligned number column, words on one line
        compose.setContent { OtterTheme(ThemeMode.LIGHT) { Column { // the route puts it in a Column
            RecoveryPhraseContent(List(24) { "слово$it" }, canAuthenticate = true, pinPad = false, check = { PinResult.Ok },
                onPinOk = {}, onAuthenticate = {})
        } } }
        near(compose.bounds("phrase_word_8").left, compose.bounds("phrase_word_9").left, 0.5.dp)
        assertTrue(compose.bounds("phrase_word_12").left > compose.bounds("phrase_word_11").right)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_phrase.png")
    }
}
