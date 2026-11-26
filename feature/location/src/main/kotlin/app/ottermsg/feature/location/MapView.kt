package app.ottermsg.feature.location

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.ottermsg.core.data.location.LocationCodec
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import java.util.Locale

/** A point in degrees (screens and tests stay free of MapLibre types). */
data class GeoPoint(val lat: Double, val lon: Double) {
    companion object { fun e7(latE7: Int, lonE7: Int) = GeoPoint(LocationCodec.deg(latE7), LocationCodec.deg(lonE7)) }
}

/** A dot on the map; [color] as #RRGGBB. */
data class MapMarker(val point: GeoPoint, val label: String, val color: String)

/** What a map shows: where the camera looks and the dots. */
data class MapSpec(val camera: GeoPoint, val zoom: Double, val markers: List<MapMarker> = emptyList(),
                   val onCenter: ((GeoPoint) -> Unit)? = null, val onLongPress: ((GeoPoint) -> Unit)? = null)

/**
 * Draws a [MapSpec]. MapLibre's native view does not render under Robolectric, so tests provide a plain box here.
 */
val LocalMapRenderer = staticCompositionLocalOf<@Composable (MapSpec, Modifier) -> Unit> { { spec, m -> MapLibreSurface(spec, m) } }

/** «© OpenMapTiles © OpenStreetMap» on every map (D144; the style's design licence asks for OpenMapTiles too). */
const val MAP_ATTRIBUTION = "© OpenMapTiles © OpenStreetMap"

/**
 * The Otter map (D144): MapLibre drawn from the bundled style; its only network path is [TileBridge]. The attribution
 * is our own text (MapLibre's (i) button and logo are off: its dialog would offer web links).
 */
@Composable
fun OtterMap(camera: GeoPoint, zoom: Double, markers: List<MapMarker>, modifier: Modifier = Modifier,
             onCenter: ((GeoPoint) -> Unit)? = null, onMapLongPress: ((GeoPoint) -> Unit)? = null) {
    Box(modifier) {
        LocalMapRenderer.current(MapSpec(camera, zoom, markers, onCenter, onMapLongPress), Modifier.matchParentSize())
        Text(MAP_ATTRIBUTION, style = MaterialTheme.typography.labelSmall, color = Color(0xFF333333),
            modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                .background(Color(0xCCFFFFFF), MaterialTheme.shapes.extraSmall).padding(horizontal = 4.dp, vertical = 1.dp))
    }
}

/** «55.75580, 37.61730 · ±12 м» (accuracy only when known). */
@Composable
fun coordinatesText(p: GeoPoint, accuracyM: Int? = null): String {
    val c = "%.5f, %.5f".format(Locale.ROOT, p.lat, p.lon)
    return if (accuracyM == null || accuracyM <= 0) c else c + " · " + stringResource(R.string.loc_accuracy, accuracyM)
}

/** Plain stand-in for tests and screenshots: the surrounding UI is what they check. */
@Composable
fun MapPlaceholder(spec: MapSpec, modifier: Modifier) {
    Box(modifier.background(Color(0xFFDCE6D9)).testTag("map")) {
        Text("%.5f, %.5f · %d".format(Locale.ROOT, spec.camera.lat, spec.camera.lon, spec.markers.size),
            color = Color(0xFF55624F), style = MaterialTheme.typography.labelSmall, modifier = Modifier.align(Alignment.Center))
    }
}

private const val MARKERS = "otter-markers"

/** A camera step: go to [target]; [zoom] null = keep the zoom the map has now. */
internal data class CameraMove(val target: GeoPoint, val zoom: Double?)

/**
 * Where the camera goes for a new [spec], given the place and zoom the screen last asked for. Null = stay where the user
 * panned or zoomed. A new place keeps the user's zoom unless the screen also asks for another zoom: the picker and the
 * live map start on the world at zoom 1 and only then learn a position (zoom 15 / 14).
 */
internal fun cameraMove(lastCamera: GeoPoint?, lastZoom: Double?, spec: MapSpec): CameraMove? {
    val zoomChanged = spec.zoom != lastZoom
    if (spec.camera == lastCamera && !zoomChanged) return null
    return CameraMove(spec.camera, if (zoomChanged) spec.zoom else null)
}

@Composable
private fun MapLibreSurface(spec: MapSpec, modifier: Modifier) {
    val ctx = LocalContext.current
    val holder = remember { MapHolder() }
    val current = rememberUpdatedState(spec)
    val view = remember {
        MapInit.ensure(ctx)
        MapView(ctx).also { v ->
            v.onCreate(null)
            v.getMapAsync { map ->
                map.uiSettings.isLogoEnabled = false
                map.uiSettings.isAttributionEnabled = false
                map.uiSettings.isRotateGesturesEnabled = false
                map.uiSettings.isTiltGesturesEnabled = false
                val s = current.value
                map.cameraPosition = CameraPosition.Builder().target(s.camera.latLng()).zoom(s.zoom).build()
                holder.camera = s.camera; holder.zoom = s.zoom
                map.addOnCameraIdleListener { map.cameraPosition.target?.let { t -> current.value.onCenter?.invoke(GeoPoint(t.latitude, t.longitude)) } }
                map.addOnMapLongClickListener { p -> current.value.onLongPress?.let { it(GeoPoint(p.latitude, p.longitude)); true } ?: false }
                map.setStyle(Style.Builder().fromUri("asset://map/style.json")) { style ->
                    style.addSource(GeoJsonSource(MARKERS))
                    style.addLayer(CircleLayer("$MARKERS-dots", MARKERS).withProperties(
                        PropertyFactory.circleRadius(8f), PropertyFactory.circleColor(Expression.get("color")),
                        PropertyFactory.circleStrokeColor("#FFFFFF"), PropertyFactory.circleStrokeWidth(2.5f)))
                    style.addLayer(SymbolLayer("$MARKERS-names", MARKERS).withProperties(
                        PropertyFactory.textField(Expression.get("label")), PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
                        PropertyFactory.textSize(13f), PropertyFactory.textOffset(arrayOf(0f, 1.3f)),
                        PropertyFactory.textAnchor("top"), PropertyFactory.textColor("#1F2A1C"),
                        PropertyFactory.textHaloColor("#FFFFFF"), PropertyFactory.textHaloWidth(1.5f)))
                    holder.map = map; holder.style = style
                    holder.apply(current.value)
                }
            }
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, view) {
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer) // replays START/RESUME up to the current state
        onDispose {
            lifecycle.removeObserver(observer)
            val state = lifecycle.currentState
            if (state.isAtLeast(Lifecycle.State.RESUMED)) view.onPause()
            if (state.isAtLeast(Lifecycle.State.STARTED)) view.onStop()
            view.onDestroy()
            holder.map = null; holder.style = null
        }
    }
    AndroidView(factory = { view }, modifier = modifier, update = { holder.apply(spec) })
}

private class MapHolder {
    var map: MapLibreMap? = null
    var style: Style? = null
    var camera: GeoPoint? = null
    var zoom: Double? = null

    fun apply(spec: MapSpec) {
        val map = map ?: return
        val style = style ?: return
        // the camera moves only when the screen asks for a new place, never back after the user panned
        cameraMove(camera, zoom, spec)?.let { m ->
            camera = spec.camera; zoom = spec.zoom
            map.animateCamera(m.zoom?.let { CameraUpdateFactory.newLatLngZoom(m.target.latLng(), it) }
                ?: CameraUpdateFactory.newLatLng(m.target.latLng()))
        }
        style.getSourceAs<GeoJsonSource>(MARKERS)?.setGeoJson(FeatureCollection.fromFeatures(spec.markers.map { m ->
            Feature.fromGeometry(Point.fromLngLat(m.point.lon, m.point.lat)).apply {
                addStringProperty("label", m.label); addStringProperty("color", m.color)
            }
        }))
    }
}

private fun GeoPoint.latLng() = LatLng(lat, lon)
