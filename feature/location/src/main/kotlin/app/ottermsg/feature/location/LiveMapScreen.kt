package app.ottermsg.feature.location

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ottermsg.core.ui.components.OtterTopBar
import java.util.Locale

@Composable
fun LiveMapRoute(onBack: () -> Unit, vm: LocationViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    val shares by vm.shares.collectAsStateWithLifecycle()
    val focus by vm.focus.collectAsStateWithLifecycle()
    LiveMapScreen(shares, onBack = onBack, onStop = vm::stop, onOpenInMaps = { openInMaps(ctx, it) }, focus = focus)
}

/** «Открыть в картах»: any map app via a geo: URI (the point as a labelled query, so the app drops a pin). */
fun geoUri(p: GeoPoint): Uri {
    val c = "%.6f,%.6f".format(Locale.ROOT, p.lat, p.lon)
    return "geo:$c?q=$c".toUri()
}

private fun openInMaps(ctx: Context, p: GeoPoint) {
    try { ctx.startActivity(Intent(Intent.ACTION_VIEW, geoUri(p))) }
    catch (e: ActivityNotFoundException) { Toast.makeText(ctx, R.string.loc_no_maps_app, Toast.LENGTH_SHORT).show() }
}

private val COLORS = listOf("#E8590C", "#2B8A3E", "#7048E8", "#C2255C", "#1971C2", "#5C940D")
private const val OWN_COLOR = "#2F80ED"
private const val PIN_COLOR = "#D93025"

internal fun ByteArray.hexId() = joinToString("") { "%02x".format(it) }

/**
 * Every active share in the conversation (D140): our own with «Остановить», each with «Открыть в картах». Opened from a
 * bubble ([focus]): the camera starts on that share, or — a pin or an ended share — on its point, shown as its own row.
 */
@Composable
fun LiveMapScreen(shares: List<ShareUi>, onBack: () -> Unit, onStop: (ByteArray) -> Unit, onOpenInMaps: (GeoPoint) -> Unit,
                  focus: FocusUi? = null) {
    val you = stringResource(R.string.loc_you)
    val member = stringResource(R.string.loc_member)
    // a sender we have no contact for (e.g. a group member not in our list) is «Участник», never a blank line
    fun label(s: ShareUi) = if (s.own) you else s.name.ifBlank { member }
    val pinLabel = stringResource(R.string.loc_pin)
    val focusShare = focus?.let { f -> shares.firstOrNull { it.id.hexId() == f.id } }
    val pin = focus?.takeIf { focusShare == null } // a pin or a share that has ended: its point stays on the map
    val markers = shares.mapIndexed { i, s -> MapMarker(s.point, label(s), if (s.own) OWN_COLOR else COLORS[i % COLORS.size]) } +
        listOfNotNull(pin?.let { MapMarker(it.point, pinLabel, PIN_COLOR) })
    // the tapped bubble first, else others: the map opens on whoever the user came to see
    val camera = focusShare?.point ?: pin?.point ?: (shares.firstOrNull { !it.own } ?: shares.firstOrNull())?.point
    Scaffold(topBar = { OtterTopBar(title = stringResource(R.string.loc_title), onBack = onBack) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                OtterMap(camera = camera ?: GeoPoint(20.0, 0.0), zoom = if (camera != null) 14.0 else 1.0, markers = markers,
                    modifier = Modifier.fillMaxSize())
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp).navigationBarsPadding()) {
                if (pin != null) item(key = "pin") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(pinLabel, style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("livemap_name"))
                        Text(coordinatesText(pin.point, pin.accuracyM), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OpenInMapsButton({ onOpenInMaps(pin.point) }, Modifier.padding(top = 4.dp))
                    }
                    HorizontalDivider()
                }
                items(shares, key = { it.id.hexId() }) { s ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(label(s), style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("livemap_name"))
                        Text(coordinatesText(s.point, s.accuracyM), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (s.staleSince != null) Text(stringResource(R.string.loc_no_updates, s.staleSince),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(top = 4.dp)) {
                            OpenInMapsButton({ onOpenInMaps(s.point) })
                            if (s.own) Button(onClick = { onStop(s.id) }) { Text(stringResource(R.string.loc_stop)) }
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

/** D160 item 25: no inner start padding, so the label starts on the card's text line (the name above it). */
@Composable
private fun OpenInMapsButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick, modifier = modifier, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 8.dp)) {
        Text(stringResource(R.string.loc_open_maps), modifier = Modifier.testTag("livemap_open"))
    }
}
