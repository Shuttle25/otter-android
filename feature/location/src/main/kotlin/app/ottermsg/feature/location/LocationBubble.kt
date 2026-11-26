package app.ottermsg.feature.location

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import app.ottermsg.core.database.entity.LiveLocationEntity
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.proto.v1.Location
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.snapshotter.MapSnapshotter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.coroutines.resume

/**
 * The live line of a live share's bubble (D140): «Обновлено N мин назад · ещё M мин» ([leftMin] null = open-ended),
 * «Нет обновлений с HH:mm» ([staleSince]) or «Трансляция завершена» ([ended]).
 */
data class LiveUi(val updatedAgoMin: Int = 0, val leftMin: Int? = null, val ended: Boolean = false, val staleSince: String? = null)

/**
 * What a location bubble shows: the point (for a live share its latest position), its accuracy and, for a live share,
 * its [live] line. [id] = the message id (hex): the live map focuses on it. Never the coordinate fallback body.
 */
data class LocationUi(val latE7: Int, val lonE7: Int, val accuracyM: Int = 0, val live: LiveUi? = null, val id: String = "",
                      /** False: the stored Location is unreadable — a small «📍 Местоположение» card, no coordinates, no map. */
                      val known: Boolean = true) {
    val point: GeoPoint get() = GeoPoint.e7(latE7, lonE7)

    companion object { fun unreadable(id: String) = LocationUi(0, 0, id = id, known = false) }
}

/** Pure mapping of a LOCATION message (Location in systemData) and its live row, if any. */
object LocationMapping {
    private val hhmm = DateTimeFormatter.ofPattern("HH:mm")

    /** Null for unreadable bytes. A live start without a row (restored from a backup) is a plain pin. */
    fun ui(systemData: ByteArray?, idHex: String, row: LiveLocationEntity?, now: Long, zone: ZoneId): LocationUi? {
        val loc = systemData?.let { runCatching { Location.parseFrom(it) }.getOrNull() } ?: return null
        if (loc.livePeriodS == 0 || row == null) return LocationUi(loc.latE7, loc.lonE7, loc.accuracyM, null, idHex)
        val ended = row.stopped || now >= row.liveUntilMs
        val openEnded = row.liveUntilMs == Long.MAX_VALUE
        val stale = !ended && openEnded && now - row.updatedMs > LiveShareMapping.STALE_MS
        val live = LiveUi(
            updatedAgoMin = ((now - row.updatedMs).coerceAtLeast(0) / 60_000).toInt(),
            leftMin = if (openEnded || ended) null else ((row.liveUntilMs - now + 59_999) / 60_000).toInt(),
            ended = ended,
            staleSince = if (stale) hhmm.format(Instant.ofEpochMilli(row.updatedMs).atZone(zone)) else null)
        return LocationUi(row.latE7, row.lonE7, row.accuracyM, live, idHex)
    }

    /**
     * Where the live map starts for a tapped bubble: a LOCATION [m] of conversation [cid]; with a live row ([row]) its last
     * position (ended or not), else the message's point. Null for anything else or unreadable bytes.
     */
    fun focus(m: MessageEntity, row: LiveLocationEntity?, cid: Long): FocusUi? {
        if (m.conversationId != cid || m.kind != MessageKind.LOCATION) return null
        val loc = ui(m.systemData, "", row, 0, ZoneId.systemDefault()) ?: return null
        return FocusUi(m.messageId.joinToString("") { "%02x".format(it) }, loc.point, loc.accuracyM)
    }

    /** A share whose line can still change: the screen re-reads it every 30 s. */
    fun ticking(row: LiveLocationEntity, now: Long) = !row.stopped && row.liveUntilMs > now
}

/** «43 мин», «2 ч», «7 ч 59 мин». */
@Composable
fun durationText(min: Int): String = when {
    min < 60 -> stringResource(R.string.loc_minutes, min)
    min % 60 == 0 -> stringResource(R.string.loc_hours, min / 60)
    else -> stringResource(R.string.loc_hours_minutes, min / 60, min % 60)
}

@Composable
fun liveLineText(l: LiveUi): String = when {
    l.ended -> stringResource(R.string.loc_live_ended)
    l.staleSince != null -> stringResource(R.string.loc_no_updates, l.staleSince)
    else -> {
        val updated = if (l.updatedAgoMin < 1) stringResource(R.string.loc_live_updated_now)
            else stringResource(R.string.loc_live_updated, durationText(l.updatedAgoMin))
        if (l.leftMin == null) updated else updated + " · " + stringResource(R.string.loc_live_left, durationText(l.leftMin))
    }
}

/** «Местоположение» / «Трансляция местоположения, …» + coordinates (+ live line): what TalkBack reads for the bubble. */
@Composable
fun locationDescription(loc: LocationUi): String = if (!loc.known) stringResource(R.string.loc_title) else listOfNotNull(
    stringResource(if (loc.live != null) R.string.loc_live_title else R.string.loc_title),
    coordinatesText(loc.point, loc.accuracyM), loc.live?.let { liveLineText(it) }).joinToString(", ")

/** Draws the bubble's map picture; tests provide a fake (MapLibre's native snapshotter does not run under Robolectric). */
fun interface MapSnapshots {
    /** A [widthDp]×[heightDp] picture centred on [p] at [density] pixels per dp; null = offline, no pieces or failed. */
    suspend fun snapshot(ctx: Context, p: GeoPoint, widthDp: Int, heightDp: Int, density: Float): Bitmap?

    /** False while offline: the bubble waits (no card) and asks for the picture once this turns true. */
    fun online(): Boolean = true
}

val LocalMapSnapshots = staticCompositionLocalOf<MapSnapshots> { MapLibreSnapshots }

/** Pictures already drawn, per message and position (memory only, ~16 MiB). */
internal object SnapshotCache : LruCache<String, Bitmap>(16 shl 20) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
}

/**
 * MapLibre's snapshotter (D144) on the same HTTP client as the map, so its pieces too come only through [TileBridge].
 * One picture at a time. A failure, or a picture for which the node had no piece at all → null (the card).
 */
object MapLibreSnapshots : MapSnapshots {
    private val one = Mutex()
    override fun online(): Boolean = MapInit.online()
    private const val TIMEOUT_MS = 20_000L

    override suspend fun snapshot(ctx: Context, p: GeoPoint, widthDp: Int, heightDp: Int, density: Float): Bitmap? = one.withLock {
        withContext(Dispatchers.Main) {
            if (!MapInit.online()) return@withContext null
            MapInit.ensure(ctx) // before the snapshotter: MapLibre's HTTP client must be the bridge
            val served = TileBridge.stats.served.get(); val missed = TileBridge.stats.missed.get()
            val bmp = withTimeoutOrNull(TIMEOUT_MS) {
                suspendCancellableCoroutine<Bitmap?> { cont ->
                    val s = MapSnapshotter(ctx.applicationContext, MapSnapshotter.Options(widthDp, heightDp)
                        .withPixelRatio(density).withLogo(false)
                        .withStyleBuilder(Style.Builder().fromUri("asset://map/style.json"))
                        .withCameraPosition(CameraPosition.Builder().target(LatLng(p.lat, p.lon)).zoom(ZOOM).build()))
                    cont.invokeOnCancellation { Handler(Looper.getMainLooper()).post { s.cancel() } }
                    s.start({ snap -> if (cont.isActive) cont.resume(snap.bitmap) }, { _ -> if (cont.isActive) cont.resume(null) })
                }
            }
            // every piece missed and none came: the node has no map (or none for this place) → the coordinates card
            val nothing = TileBridge.stats.served.get() == served && TileBridge.stats.missed.get() > missed
            if (nothing) null else bmp
        }
    }

    private const val ZOOM = 15.0
}

private val PICTURE_W = 240.dp
private val PICTURE_H = 140.dp
private val PICTURE_INSET = 4.dp

private sealed interface Picture {
    data object Loading : Picture
    data object Card : Picture
    class Ready(val bitmap: Bitmap) : Picture
}

/**
 * The body of a location bubble (D140, D144): a 240×140 dp map picture with the pin and the attribution (or, offline
 * or without pieces, a card with the coordinates), the coordinates, the live line and [meta] (time and ticks).
 * [header] = the group author line. [key] keys the in-memory picture cache (the message's local id).
 */
@Composable
fun LocationBubble(key: Long, loc: LocationUi, maxWidth: Dp, contentColor: Color, secondaryColor: Color,
                   meta: @Composable (Modifier) -> Unit, header: @Composable () -> Unit = {}) {
    val width = min(PICTURE_W, maxWidth - PICTURE_INSET * 2)
    if (!loc.known) return UnknownLocation(width + PICTURE_INSET * 2, contentColor, meta, header)
    val ctx = LocalContext.current
    val density = LocalDensity.current.density
    val snaps = LocalMapSnapshots.current
    val wDp = width.value.toInt(); val hDp = PICTURE_H.value.toInt()
    val cacheKey = "$key:${loc.latE7}:${loc.lonE7}:${wDp}x$hDp@$density"
    // kept across positions: a live share's previous picture stays on screen while the new one is drawn
    var picture by remember(key, wDp, density) {
        mutableStateOf(SnapshotCache.get(cacheKey)?.let { Picture.Ready(it) } ?: Picture.Loading)
    }
    LaunchedEffect(cacheKey) {
        SnapshotCache.get(cacheKey)?.let { picture = Picture.Ready(it); return@LaunchedEffect }
        // offline (e.g. a cold start from a notification, before the node answers): wait, then draw — no card for that
        while (!snaps.online()) delay(ONLINE_POLL_MS)
        val b = try { snaps.snapshot(ctx, loc.point, wDp, hDp, density) } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { null }
        picture = if (b != null) { SnapshotCache.put(cacheKey, b); Picture.Ready(b) } else Picture.Card
    }
    val coords = coordinatesText(loc.point, loc.accuracyM)
    Column(Modifier.width(width + PICTURE_INSET * 2)) {
        header()
        Box(Modifier.padding(PICTURE_INSET).size(width, PICTURE_H).clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)) {
            when (val p = picture) {
                is Picture.Ready -> {
                    Image(p.bitmap.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().testTag("location_picture"))
                    // the camera looks at the point: the pin's tip sits in the middle
                    Icon(Icons.Filled.LocationOn, contentDescription = null, tint = Color(0xFFD93025),
                        modifier = Modifier.align(Alignment.Center).offset(y = (-16).dp).size(32.dp))
                    Text(MAP_ATTRIBUTION, style = MaterialTheme.typography.labelSmall, color = Color(0xFF333333),
                        modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                            .background(Color(0xCCFFFFFF), MaterialTheme.shapes.extraSmall).padding(horizontal = 4.dp, vertical = 1.dp))
                }
                Picture.Card -> Row(Modifier.align(Alignment.Center).padding(horizontal = 12.dp).testTag("location_card"),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.LocationOn, contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp))
                    Text(coords, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Picture.Loading -> Icon(Icons.Filled.LocationOn, contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.Center).size(28.dp))
            }
        }
        Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)) {
            Text(stringResource(if (loc.live != null) R.string.loc_live_title else R.string.loc_title),
                style = MaterialTheme.typography.titleSmall, color = contentColor)
            // the card already says where: no second coordinates line under it
            if (picture !is Picture.Card) Text(coords, style = MaterialTheme.typography.bodySmall, color = secondaryColor)
            loc.live?.let { Text(liveLineText(it), style = MaterialTheme.typography.bodySmall, color = secondaryColor) }
            meta(Modifier.align(Alignment.End))
        }
    }
}

private const val ONLINE_POLL_MS = 2_000L

/** A LOCATION whose stored data cannot be read: «📍 Местоположение» and the time, nothing else. */
@Composable
private fun UnknownLocation(width: Dp, contentColor: Color, meta: @Composable (Modifier) -> Unit, header: @Composable () -> Unit) {
    Column(Modifier.width(min(200.dp, width))) {
        header()
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).testTag("location_unknown")) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.LocationOn, contentDescription = null, tint = contentColor, modifier = Modifier.size(20.dp))
                Text(stringResource(R.string.loc_title), style = MaterialTheme.typography.titleSmall, color = contentColor)
            }
            meta(Modifier.align(Alignment.End))
        }
    }
}

/** «Вы делитесь местоположением · Остановить» under the chat's top bar while an own share in this chat is live (D142). */
@Composable
fun SharingStrip(onStop: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.background(MaterialTheme.colorScheme.secondaryContainer).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.LocationOn, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.size(20.dp))
        Text(stringResource(R.string.loc_sharing), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.weight(1f).padding(start = 8.dp))
        androidx.compose.material3.TextButton(onClick = onStop) { Text(stringResource(R.string.loc_stop)) }
    }
}
