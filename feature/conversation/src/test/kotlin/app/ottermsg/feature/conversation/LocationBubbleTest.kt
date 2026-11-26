package app.ottermsg.feature.conversation

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.ottermsg.core.database.entity.ConversationEntity
import app.ottermsg.core.database.entity.LiveLocationEntity
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.core.ui.components.DeliveryStatus
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import app.ottermsg.feature.location.LiveUi
import app.ottermsg.feature.location.LocalMapRenderer
import app.ottermsg.feature.location.LocalMapSnapshots
import app.ottermsg.feature.location.LocationBubble
import app.ottermsg.feature.location.LocationMapping
import app.ottermsg.feature.location.LocationUi
import app.ottermsg.feature.location.MapPlaceholder
import app.ottermsg.feature.location.MapSnapshots
import app.ottermsg.proto.v1.Location
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
 * Location bubbles (D140, D144): picture or coordinates card, live line, never the fallback text; the sharing strip.
 * Positions: a public landmark (a city square). Roborazzi captures land in build/outputs/roborazzi, never in git.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class LocationBubbleTest {
    @get:Rule val compose = createComposeRule()

    private val fallback = "📍 Местоположение: 55.75580, 37.61730\ngeo:55.75580,37.61730"
    private val zone: ZoneId = ZoneOffset.UTC
    private val now = LocalDateTime.of(2026, 11, 26, 14, 30).toInstant(ZoneOffset.UTC).toEpochMilli()

    /** A plain «map picture» (MapLibre's snapshotter does not run under Robolectric). */
    private val picture = MapSnapshots { _, _, w, h, d ->
        Bitmap.createBitmap((w * d).toInt(), (h * d).toInt(), Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFDCE6D9.toInt()) }
    }
    private val offline = MapSnapshots { _, _, _, _, _ -> null }

    private fun sampleMessage(id: Long = 1, outgoing: Boolean = false, location: LocationUi, status: Int = DeliveryStatus.DELIVERED,
                              text: String = "") =
        MessageUi(id, outgoing, text, sentMs = now, status = status, system = false, authorName = "Мама", location = location)

    private fun loc(live: LiveUi? = null) = LocationUi(latE7 = 557_558_000, lonE7 = 376_173_000, accuracyM = 12, live = live, id = "ab")

    private fun show(snaps: MapSnapshots = picture, mode: () -> ThemeMode = { ThemeMode.LIGHT }, content: @Composable () -> Unit) =
        compose.setContent {
            OtterTheme(mode()) {
                CompositionLocalProvider(LocalMapRenderer provides { s, m -> MapPlaceholder(s, m) }, LocalMapSnapshots provides snaps) {
                    content()
                }
            }
        }

    private fun description(contains: String, present: Boolean = true) = SemanticsMatcher("description ~ $contains") { n ->
        (contains in n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty()) == present
    }

    @Test fun locationBubbleHidesFallbackTextAndShowsLiveLine() {
        // even a MessageUi carrying the body must never show it: the location branch wins
        val m = sampleMessage(location = loc(LiveUi(updatedAgoMin = 2, leftMin = 43)), text = "")
        show { MessageBubble(m, firstInGroup = true) }
        compose.onNodeWithText("geo:", substring = true).assertDoesNotExist()
        compose.onNode(description("Обновлено 2 мин назад · ещё 43 мин")).assertExists()
        compose.onNode(description("55.75580, 37.61730 · ±12 м")).assertExists()
        compose.onNode(description("Трансляция местоположения")).assertExists()
    }

    @Test fun conversationUiNeverCarriesTheFallbackBody() {
        val loc = Location.newBuilder().setLatE7(557_558_000).setLonE7(376_173_000).setAccuracyM(12).setLivePeriodS(3600).build()
        val msg = MessageEntity(localId = 5, messageId = ByteArray(16) { 1 }, conversationId = 7, senderId = ByteArray(16) { 2 },
            outgoing = true, sentMs = now - 600_000, receivedMs = now - 600_000, body = fallback, status = MessageStatus.SENT,
            kind = MessageKind.LOCATION, systemData = loc.toByteArray())
        val row = LiveLocationEntity(messageId = ByteArray(16) { 1 }, conversationId = 7, senderId = ByteArray(16) { 2 }, outgoing = true,
            latE7 = 557_560_000, lonE7 = 376_180_000, accuracyM = 8, fixMs = now - 120_000,
            liveUntilMs = now - 600_000 + 3_600_000, updatedMs = now - 120_000)
        val ui = conversationUi(ConversationEntity(7, ByteArray(16), "Мама", 0), listOf(msg), null, emptyList(), ByteArray(16), zone,
            live = listOf(row), now = now)
        val m = (ui.items.last() as ConversationItem.Bubble).message
        assertEquals("", m.text)
        assertEquals(LocationUi(557_560_000, 376_180_000, 8, LiveUi(updatedAgoMin = 2, leftMin = 50), "01".repeat(16)), m.location)
        assertEquals(1, ui.ownShares.size) // our share is running: the strip shows
        val ended = conversationUi(ConversationEntity(7, ByteArray(16), "Мама", 0), listOf(msg), null, emptyList(), ByteArray(16), zone,
            live = listOf(row.copy(stopped = true)), now = now)
        assertEquals(LiveUi(updatedAgoMin = 2, ended = true), (ended.items.last() as ConversationItem.Bubble).message.location?.live)
        assertTrue(ended.ownShares.isEmpty())
    }

    @Test fun mappingCoversPinStaleAndRestored() {
        val pin = Location.newBuilder().setLatE7(1).setLonE7(2).setAccuracyM(3).build().toByteArray()
        assertEquals(LocationUi(1, 2, 3, null, "aa"), LocationMapping.ui(pin, "aa", null, now, zone))
        val open = Location.newBuilder().setLatE7(1).setLonE7(2).setLivePeriodS(-1).build().toByteArray()
        assertNull(LocationMapping.ui(open, "aa", null, now, zone)?.live) // restored: no row → a plain pin
        val row = LiveLocationEntity(messageId = ByteArray(16), conversationId = 7, senderId = ByteArray(16), outgoing = false,
            latE7 = 5, lonE7 = 6, accuracyM = 7, fixMs = 0, liveUntilMs = Long.MAX_VALUE,
            updatedMs = LocalDateTime.of(2026, 11, 26, 14, 5).toInstant(ZoneOffset.UTC).toEpochMilli())
        assertEquals(LiveUi(updatedAgoMin = 25, staleSince = "14:05"), LocationMapping.ui(open, "aa", row, now, zone)?.live)
        assertEquals(LiveUi(updatedAgoMin = 10), LocationMapping.ui(open, "aa", row.copy(updatedMs = now - 600_000), now, zone)?.live)
        assertNull(LocationMapping.ui(byteArrayOf(-1, -1, -1), "aa", null, now, zone))
    }

    @Test fun liveLines() {
        val lines = mapOf(
            LiveUi(updatedAgoMin = 2) to "Обновлено 2 мин назад",
            LiveUi(updatedAgoMin = 0, leftMin = 479) to "Обновлено только что · ещё 7 ч 59 мин",
            LiveUi(updatedAgoMin = 3, leftMin = 60) to "Обновлено 3 мин назад · ещё 1 ч",
            LiveUi(ended = true) to "Трансляция завершена",
            LiveUi(updatedAgoMin = 25, staleSince = "14:05") to "Нет обновлений с 14:05",
        )
        show {
            Column { lines.keys.forEachIndexed { i, l -> LocationBubble(100L + i, loc(l), 300.dp, Color.Black, Color.DarkGray, meta = {}) } }
        }
        for (t in lines.values) compose.onNodeWithText(t).assertExists()
    }

    @Test fun offlineShowsTheCoordinatesCard() {
        show(offline) { LocationBubble(200, loc(), 300.dp, Color.Black, Color.DarkGray, meta = {}) }
        compose.onNodeWithTag("location_card").assertExists()
        compose.onNodeWithTag("location_picture").assertDoesNotExist()
        compose.onNodeWithText("55.75580, 37.61730 · ±12 м").assertExists() // once: in the card
    }

    @Test fun pictureIsDrawnOncePerMessage() {
        var calls = 0
        val counting = MapSnapshots { c, p, w, h, d -> calls++; picture.snapshot(c, p, w, h, d) }
        var tick by mutableIntStateOf(0)
        show(counting) {
            Column {
                if (tick >= 0) LocationBubble(300, loc(), 300.dp, Color.Black, Color.DarkGray, meta = {})
                if (tick == 1) LocationBubble(300, loc(), 300.dp, Color.Black, Color.DarkGray, meta = {}) // scrolled back in
            }
        }
        compose.onNodeWithTag("location_picture").assertExists()
        compose.onNodeWithText("© OpenMapTiles © OpenStreetMap").assertExists()
        tick = 1
        compose.waitForIdle()
        assertEquals(1, calls)
    }

    /** Offline (cold start from a notification): no card, the picture comes once online. */
    @Test fun offlineWaitsAndDrawsOnceOnline() {
        var online = false
        val waiting = object : MapSnapshots {
            override suspend fun snapshot(ctx: android.content.Context, p: app.ottermsg.feature.location.GeoPoint, widthDp: Int,
                                          heightDp: Int, density: Float) = picture.snapshot(ctx, p, widthDp, heightDp, density)
            override fun online() = online
        }
        compose.mainClock.autoAdvance = false
        show(waiting) { LocationBubble(400, loc(), 300.dp, Color.Black, Color.DarkGray, meta = {}) }
        compose.mainClock.advanceTimeBy(5_000)
        compose.onNodeWithTag("location_card").assertDoesNotExist()
        compose.onNodeWithTag("location_picture").assertDoesNotExist()
        compose.onNodeWithText("55.75580, 37.61730 · ±12 м").assertExists() // the coordinates are there meanwhile
        online = true
        compose.mainClock.advanceTimeBy(3_000)
        compose.onNodeWithTag("location_picture").assertExists()
        compose.onNodeWithTag("location_card").assertDoesNotExist()
    }

    /** A live share moved: the previous picture stays while the new one is drawn (no flash back to the placeholder). */
    @Test fun previousPictureStaysWhileTheNewPositionLoads() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var calls = 0
        val slow = MapSnapshots { c, p, w, h, d -> if (++calls > 1) gate.await(); picture.snapshot(c, p, w, h, d) }
        var where by mutableStateOf(loc(LiveUi(updatedAgoMin = 1)))
        show(slow) { LocationBubble(500, where, 300.dp, Color.Black, Color.DarkGray, meta = {}) }
        compose.onNodeWithTag("location_picture").assertExists()
        where = where.copy(latE7 = 557_600_000)
        compose.waitForIdle()
        assertEquals(2, calls)
        compose.onNodeWithTag("location_picture").assertExists() // still the old one
        compose.onNodeWithText("55.76000, 37.61730 · ±12 м").assertExists()
        gate.complete(Unit)
        compose.waitForIdle()
        compose.onNodeWithTag("location_picture").assertExists()
    }

    /** Unreadable stored data: a small «📍 Местоположение» card, no coordinates, never the body. */
    @Test fun unreadableLocationIsASmallCard() {
        val msg = MessageEntity(localId = 6, messageId = ByteArray(16) { 3 }, conversationId = 7, senderId = ByteArray(16) { 2 },
            outgoing = false, sentMs = now, receivedMs = now, body = fallback, status = MessageStatus.DELIVERED,
            kind = MessageKind.LOCATION, systemData = byteArrayOf(-1, -1, -1))
        val ui = conversationUi(ConversationEntity(7, ByteArray(16), "Мама", 0), listOf(msg), null, emptyList(), ByteArray(16), zone, now = now)
        val m = (ui.items.last() as ConversationItem.Bubble).message
        assertEquals("", m.text)
        assertEquals(false, m.location?.known)
        var tapped = 0
        show { Column {
            LocationBubble(600, m.location!!, 300.dp, Color.Black, Color.DarkGray, meta = {})
            ConversationScreen(ConversationUi(loaded = true, title = "Мама", items = listOf(ConversationItem.Bubble(m, true, true))),
                "", false, {}, {}, {}, {}, {}, location = LocationActions(onOpen = { tapped++ }))
        } }
        compose.onNodeWithTag("location_unknown").assertExists()
        compose.onNodeWithText("Местоположение").assertExists()
        compose.onNodeWithText("0.00000", substring = true).assertDoesNotExist()
        compose.onNodeWithText("geo:", substring = true).assertDoesNotExist()
        compose.onNode(description("Местоположение, ")).performClick() // the bubble: «Местоположение, 15:30»
        assertEquals(0, tapped) // nothing to show on a map
    }

    @Test fun tapOpensTheMapOnThatMessage() {
        val opened = mutableListOf<String>()
        val m = sampleMessage(location = loc())
        val ui = ConversationUi(loaded = true, title = "Мама", items = listOf(ConversationItem.Bubble(m, true, true)))
        show { ConversationScreen(ui, "", false, {}, {}, {}, {}, {}, location = LocationActions(onOpen = { opened += it })) }
        compose.onNode(description("Местоположение")).performClick()
        assertEquals(listOf("ab"), opened)
    }

    @Test fun ownShareShowsTheStripAndStops() {
        var stopped = 0
        val ui = ConversationUi(loaded = true, title = "Мама", ownShares = listOf(ByteArray(16)))
        show { ConversationScreen(ui, "", false, {}, {}, {}, {}, {}, location = LocationActions(onStopSharing = { stopped++ })) }
        compose.onNodeWithText("Вы делитесь местоположением").assertExists()
        compose.onNodeWithText("Остановить").performClick()
        assertEquals(1, stopped)
    }

    @Test fun noStripWithoutAnOwnShare() {
        show { ConversationScreen(ConversationUi(loaded = true, title = "Мама"), "", false, {}, {}, {}, {}, {}) }
        compose.onNodeWithText("Вы делитесь местоположением").assertDoesNotExist()
    }

    /** The live line uses the bubble's meta colour: ≥ 4.5:1 on both bubble colours, light and dark. */
    @Test fun liveLineContrast() {
        val pairs = mutableListOf<Pair<String, Double>>()
        var mode by mutableStateOf(ThemeMode.LIGHT)
        show(mode = { mode }) {
            val extra = OtterTheme.extraColors
            val cs = MaterialTheme.colorScheme
            pairs += "$mode in" to ratio(cs.onSurfaceVariant, cs.surface)
            pairs += "$mode out" to ratio(extra.onOutgoingContainer, extra.outgoingContainer)
        }
        compose.waitForIdle()
        mode = ThemeMode.DARK
        compose.waitForIdle()
        assertTrue(pairs.map { it.first }.toSet().size >= 4)
        for ((what, r) in pairs) assertTrue("$what: $r", r >= 4.5)
    }

    private fun ratio(a: Color, b: Color): Double {
        val (x, y) = listOf(a.luminance().toDouble(), b.luminance().toDouble()).sortedDescending()
        return (x + 0.05) / (y + 0.05)
    }

    /** Pin (picture and coordinates card), live with each live line, the strip; light and dark. */
    @Test fun screenshots() {
        val items = listOf(
            sampleMessage(1, location = loc()),
            sampleMessage(2, outgoing = true, status = DeliveryStatus.READ, location = loc(LiveUi(updatedAgoMin = 2, leftMin = 43))),
            sampleMessage(3, location = loc(LiveUi(updatedAgoMin = 2))),
            sampleMessage(4, location = loc(LiveUi(updatedAgoMin = 25, staleSince = "14:05"))),
            sampleMessage(5, outgoing = true, status = DeliveryStatus.DELIVERED, location = loc(LiveUi(ended = true))),
        )
        var variant by mutableIntStateOf(0) // 0/1 picture light/dark, 2/3 card light/dark
        compose.setContent {
            OtterTheme(if (variant % 2 == 0) ThemeMode.LIGHT else ThemeMode.DARK) {
                CompositionLocalProvider(LocalMapRenderer provides { s, m -> MapPlaceholder(s, m) },
                    LocalMapSnapshots provides if (variant < 2) picture else offline) {
                    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
                        app.ottermsg.feature.location.SharingStrip(onStop = {}, modifier = Modifier.fillMaxWidth())
                        // the picture cache is per message: other ids for the card variants
                        val shown = if (variant < 2) items.take(3) else listOf(items[0], items[3], items[4],
                            sampleMessage(6, location = LocationUi.unreadable("cc")))
                        shown.forEach { MessageBubble(it.copy(localId = 1000L + variant / 2 * 100 + it.localId), firstInGroup = true) }
                    }
                }
            }
        }
        for ((v, name) in listOf(0 to "picture_light", 1 to "picture_dark", 2 to "card_light", 3 to "card_dark")) {
            variant = v
            compose.waitForIdle()
            compose.onRoot().captureRoboImage("build/outputs/roborazzi/location_bubbles_$name.png")
        }
    }
}
