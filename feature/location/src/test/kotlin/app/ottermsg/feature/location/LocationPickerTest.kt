package app.ottermsg.feature.location

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import app.ottermsg.core.data.location.Fix
import app.ottermsg.core.data.location.LocationCodec
import app.ottermsg.core.database.entity.LiveLocationEntity
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Picker and live map (D140, D144) under Robolectric; MapLibre's native view is replaced by [MapPlaceholder]. Roborazzi
 * captures (light, dark) land in build/outputs/roborazzi, never in git. Positions: a public landmark (a city square).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class LocationPickerTest {
    @get:Rule val compose = createComposeRule()

    private val square = Fix(latE7 = 557_558_000, lonE7 = 376_173_000, accuracyM = 12, fixMs = 1L)
    private val zone: ZoneId = ZoneOffset.UTC
    private val at1405 = LocalDateTime.of(2026, 11, 26, 14, 5).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun show(mode: () -> ThemeMode = { ThemeMode.LIGHT }, content: @Composable () -> Unit) = compose.setContent {
        OtterTheme(mode()) {
            CompositionLocalProvider(LocalMapRenderer provides { spec, m -> MapPlaceholder(spec, m) }) { content() }
        }
    }

    private fun picker(state: PickerUi, live: (Int) -> Unit = {}, current: () -> Unit = {}, point: () -> Unit = {},
                       settings: () -> Unit = {}, retry: () -> Unit = {}, allow: () -> Unit = {}) =
        @Composable { LocationPickerScreen(state, onBack = {}, onAllow = allow, onOpenSettings = settings, onRetry = retry,
            onCenter = {}, onSendCurrent = current, onSendPoint = point, onStartLive = live) }

    @Test fun pickerShowsFivePeriodsAndPassesUntilStopped() {
        val started = mutableListOf<Int>()
        show(content = picker(PickerUi(permission = true, position = square), live = { started += it }))
        for (t in listOf("15 минут", "30 минут", "1 час", "8 часов", "Пока не остановлю"))
            compose.onNodeWithText(t).assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText("Делиться в реальном времени").assertIsDisplayed()
        compose.onNodeWithText("Пока не остановлю").performClick()
        compose.onNodeWithText("15 минут").performClick()
        assertEquals(listOf(LocationCodec.UNTIL_STOPPED, 900), started)
    }

    @Test fun pickerShowsAttributionCoordinatesAndSends() {
        var sent = 0
        show(content = picker(PickerUi(permission = true, position = square), current = { sent++ }))
        compose.onNodeWithText(MAP_ATTRIBUTION).assertIsDisplayed()
        compose.onNodeWithText("55.75580, 37.61730 · ±12 м").assertIsDisplayed()
        compose.onNodeWithText("Отправить моё местоположение").performClick()
        compose.onNodeWithText("Отправить эту точку").assertIsNotEnabled() // the map has not reported its centre yet
        assertEquals(1, sent)
    }

    @Test fun movedPinSendsThatPoint() {
        var sent = 0
        show(content = picker(PickerUi(permission = true, position = square, point = GeoPoint(55.7539, 37.6208)), point = { sent++ }))
        compose.onNodeWithText("55.75390, 37.62080").assertIsDisplayed()
        compose.onNodeWithText("Отправить эту точку").assertIsEnabled().performClick()
        assertEquals(1, sent)
    }

    @Test fun withoutPermissionAsksAndNothingIsSendable() {
        show(content = picker(PickerUi(permission = false)))
        compose.onNodeWithText("Разрешите доступ к местоположению, чтобы отправить его").assertIsDisplayed()
        compose.onNodeWithText("Отправить моё местоположение").assertIsNotEnabled()
        compose.onNodeWithText("Пока не остановлю").assertIsNotEnabled()
        compose.onNodeWithText(MAP_ATTRIBUTION).assertIsDisplayed()
    }

    @Test fun deniedForGoodOffersAppSettings() {
        var settings = 0; var allow = 0
        show(content = picker(PickerUi(permission = false, deniedForGood = true), settings = { settings++ }, allow = { allow++ }))
        compose.onNodeWithText("Разрешите доступ к местоположению, чтобы отправить его").assertIsDisplayed()
        compose.onNodeWithText("Разрешить").assertDoesNotExist() // Android would not show its dialog again
        compose.onNodeWithText("Открыть настройки").assertIsDisplayed().performClick()
        assertEquals(1 to 0, settings to allow)
    }

    @Test fun firstRefusalStillAsksAgain() {
        var allow = 0
        show(content = picker(PickerUi(permission = false), allow = { allow++ }))
        compose.onNodeWithText("Открыть настройки").assertDoesNotExist()
        compose.onNodeWithText("Разрешить").performClick()
        assertEquals(1, allow)
    }

    @Test fun noPositionSaysTurnLocationOnAndRetries() {
        var retry = 0
        show(content = picker(PickerUi(permission = true, noFix = true), retry = { retry++ }))
        compose.onNodeWithText("Не удалось определить местоположение — включите геолокацию").assertIsDisplayed()
        compose.onNodeWithText("Отправить моё местоположение").assertIsNotEnabled()
        compose.onNodeWithText("Повторить").performClick()
        assertEquals(1, retry)
    }

    @Test fun unknownSenderIsLabelledMember() {
        val now = at1405
        val s = LiveShareMapping.ui(share(false, now, now + 900_000, 3), "", now, zone)
        show { LiveMapScreen(listOf(s), onBack = {}, onStop = {}, onOpenInMaps = {}) }
        compose.onNodeWithText("Участник").assertIsDisplayed()
    }

    private fun share(own: Boolean, updatedMs: Long, until: Long, id: Byte, lat: Int = square.latE7) = LiveLocationEntity(
        messageId = byteArrayOf(id), conversationId = 1, senderId = byteArrayOf(9), outgoing = own, latE7 = lat,
        lonE7 = square.lonE7, accuracyM = 20, fixMs = updatedMs, liveUntilMs = until, updatedMs = updatedMs)

    @Test fun openEndedShareSilent16MinutesSaysNoUpdates() {
        val now = at1405 + 16 * 60_000
        val stale = LiveShareMapping.ui(share(false, at1405, Long.MAX_VALUE, 1), "Сосед", now, zone)
        assertEquals("14:05", stale.staleSince)
        // 15 minutes is not yet stale; a timed share never says it
        assertNull(LiveShareMapping.ui(share(false, at1405, Long.MAX_VALUE, 1), "Сосед", at1405 + 15 * 60_000, zone).staleSince)
        assertNull(LiveShareMapping.ui(share(false, at1405, now + 3_600_000, 1), "Сосед", now, zone).staleSince)
        var stopped: ByteArray? = null
        var opened: GeoPoint? = null
        val own = LiveShareMapping.ui(share(true, now, now + 900_000, 2, lat = 557_540_000), "", now, zone)
        show { LiveMapScreen(listOf(stale, own), onBack = {}, onStop = { stopped = it }, onOpenInMaps = { opened = it }) }
        compose.onNodeWithText("Нет обновлений с 14:05").assertIsDisplayed()
        compose.onNodeWithText("Сосед").assertIsDisplayed()
        compose.onNodeWithText("Вы").assertIsDisplayed()
        compose.onNodeWithText(MAP_ATTRIBUTION).assertIsDisplayed()
        compose.onNodeWithText("55.75580, 37.61730 · ±20 м").assertIsDisplayed()
        compose.onNodeWithText("Остановить").performClick() // only our share has it
        assertEquals(listOf<Byte>(2), stopped?.toList())
        compose.onAllNodes(androidx.compose.ui.test.hasText("Открыть в картах"))[0].performClick()
        assertEquals(GeoPoint.e7(square.latE7, square.lonE7), opened)
    }

    /** A bubble tap opens the map on that message: an active share, or a pin / ended share as its own row. */
    @Test fun liveMapFocusesTheTappedBubble() {
        val now = at1405
        val other = LiveShareMapping.ui(share(false, now, now + 900_000, 1), "Сосед", now, zone)
        val own = LiveShareMapping.ui(share(true, now, now + 900_000, 2, lat = 557_540_000), "", now, zone)
        var focus by mutableStateOf<FocusUi?>(FocusUi("02", GeoPoint.e7(557_000_000, square.lonE7), 5))
        var opened: GeoPoint? = null
        show { LiveMapScreen(listOf(other, own), onBack = {}, onStop = {}, onOpenInMaps = { opened = it }, focus = focus) }
        // the share is live: the camera on its current position, no extra pin
        compose.onNodeWithText("55.75400, 37.61730 · 2").assertExists()
        compose.onNodeWithText("Точка на карте").assertDoesNotExist()
        focus = FocusUi("0a", GeoPoint.e7(557_000_000, square.lonE7), 5) // a pin
        compose.waitForIdle()
        compose.onNodeWithText("55.70000, 37.61730 · 3").assertExists()
        compose.onNodeWithText("Точка на карте").assertIsDisplayed()
        compose.onNodeWithText("55.70000, 37.61730 · ±5 м").assertIsDisplayed()
        compose.onAllNodes(androidx.compose.ui.test.hasText("Открыть в картах"))[0].performClick()
        assertEquals(GeoPoint.e7(557_000_000, square.lonE7), opened)
    }

    /** An ended (or running) share is focused on its last position, as the bubble shows it; a pin on its point. */
    @Test fun focusUsesTheShareLastPosition() {
        val id = ByteArray(16) { 7 }
        val start = app.ottermsg.proto.v1.Location.newBuilder().setLatE7(square.latE7).setLonE7(square.lonE7).setAccuracyM(12)
            .setLivePeriodS(900).build().toByteArray()
        val m = app.ottermsg.core.database.entity.MessageEntity(localId = 1, messageId = id, conversationId = 1,
            senderId = byteArrayOf(9), outgoing = false, sentMs = at1405, receivedMs = at1405, body = "", status = 0,
            kind = app.ottermsg.core.database.model.MessageKind.LOCATION, systemData = start)
        val row = share(false, at1405 + 600_000, at1405 + 900_000, 7, lat = 557_540_000).copy(messageId = id, stopped = true)
        val hex = "07".repeat(16)
        assertEquals(FocusUi(hex, GeoPoint.e7(557_540_000, square.lonE7), 20), LocationMapping.focus(m, row, 1))
        assertEquals(FocusUi(hex, GeoPoint.e7(square.latE7, square.lonE7), 12), LocationMapping.focus(m, null, 1))
        assertNull(LocationMapping.focus(m, row, 2)) // another conversation
        assertNull(LocationMapping.focus(m.copy(kind = app.ottermsg.core.database.model.MessageKind.TEXT), row, 1))
    }

    @Test fun geoUriForOtherMapApps() {
        assertEquals(Uri.parse("geo:55.755800,37.617300?q=55.755800,37.617300"), geoUri(GeoPoint.e7(square.latE7, square.lonE7)))
    }

    private fun capture(name: String, content: @Composable () -> Unit) {
        var mode by mutableStateOf(ThemeMode.LIGHT)
        show(mode = { mode }, content = content)
        for (m in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
            mode = m
            compose.waitForIdle()
            compose.onRoot().captureRoboImage("build/outputs/roborazzi/location_${name}_${m.name.lowercase()}.png")
        }
    }

    @Test fun screenshotPicker() = capture("picker", picker(PickerUi(permission = true, position = square)))

    @Test fun screenshotPickerNoPermission() = capture("picker_no_permission", picker(PickerUi(permission = false)))

    @Test fun screenshotPickerDeniedForGood() = capture("picker_denied_for_good", picker(PickerUi(permission = false, deniedForGood = true)))

    @Test fun screenshotPickerNoFix() = capture("picker_no_fix", picker(PickerUi(permission = true, noFix = true)))

    @Test fun screenshotLiveMap() {
        val now = at1405 + 16 * 60_000
        val shares = listOf(LiveShareMapping.ui(share(false, at1405, Long.MAX_VALUE, 1), "Сосед", now, zone),
            LiveShareMapping.ui(share(true, now, now + 900_000, 2, lat = 557_540_000), "", now, zone))
        capture("live_map") { LiveMapScreen(shares, onBack = {}, onStop = {}, onOpenInMaps = {}) }
    }
}
