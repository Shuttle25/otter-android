package app.ottermsg.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import app.ottermsg.core.data.network.EndpointRow
import app.ottermsg.core.data.network.NodeRow
import app.ottermsg.core.data.push.PushMode
import app.ottermsg.core.network.ConnectionState
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.ZoneOffset

/** Roborazzi captures of the Network status screen at 360 dp, font 1.3, light and dark; PNGs stay under build/. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h1400dp-xxhdpi")
class NetworkStatusScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val noon = 1_700_049_600_000L
    private val now = noon - 3_600_000
    private val ui = NetworkStatusUi(
        connection = ConnectionState.Waiting(noon + 5_000, "unreachable"),
        sinceMs = null, network = "mobile", operator = "Оператор",
        nodes = listOf(NodeRow("fi", listOf(EndpointRow("k1", "u", "wss:443", false, now - 60_000, null, 80L, 0, 0)), version = "0.11.0")),
        pushMode = PushMode.FAST, googleWake = true, lastWakeMs = now - 300_000, nowMs = now,
        networkCode = "92144 18366 54483",
    )

    private fun capture(mode: ThemeMode) {
        RuntimeEnvironment.setFontScale(1.3f)
        compose.setContent {
            OtterTheme(mode) {
                NetworkStatusContent(ui, batteryRestricted = true, onBack = {}, onBattery = {}, onAppDetails = {}, onNetLog = {}, zone = ZoneOffset.UTC)
            }
        }
        val dir = System.getenv("OTTER_SHOT_DIR") ?: "after"
        val theme = if (mode == ThemeMode.DARK) "dark" else "light"
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$dir/network_status_360_1.3_$theme.png")
    }

    @Test fun light() = capture(ThemeMode.LIGHT)
    @Test fun dark() = capture(ThemeMode.DARK)
}
