package app.ottermsg.feature.location

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
    LiveMapScreen(shares, onBack = onBack, onStop = vm::stop, onOpenInMaps = { openInMaps(ctx, it) })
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

/** Every active share in the conversation (D140): our own with «Остановить», each with «Открыть в картах». */
@Composable
fun LiveMapScreen(shares: List<ShareUi>, onBack: () -> Unit, onStop: (ByteArray) -> Unit, onOpenInMaps: (GeoPoint) -> Unit) {
    val you = stringResource(R.string.loc_you)
    val member = stringResource(R.string.loc_member)
    // a sender we have no contact for (e.g. a group member not in our list) is «Участник», never a blank line
    fun label(s: ShareUi) = if (s.own) you else s.name.ifBlank { member }
    val markers = shares.mapIndexed { i, s -> MapMarker(s.point, label(s), if (s.own) OWN_COLOR else COLORS[i % COLORS.size]) }
    // others first: the map opens on whoever the user came to see
    val focus = (shares.firstOrNull { !it.own } ?: shares.firstOrNull())?.point
    Scaffold(topBar = { OtterTopBar(title = stringResource(R.string.loc_title), onBack = onBack) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                OtterMap(camera = focus ?: GeoPoint(20.0, 0.0), zoom = if (focus != null) 14.0 else 1.0, markers = markers,
                    modifier = Modifier.fillMaxSize())
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp).navigationBarsPadding()) {
                items(shares, key = { it.id.joinToString("") { b -> "%02x".format(b) } }) { s ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(label(s), style = MaterialTheme.typography.titleMedium)
                        Text(coordinatesText(s.point, s.accuracyM), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (s.staleSince != null) Text(stringResource(R.string.loc_no_updates, s.staleSince),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(top = 4.dp)) {
                            TextButton(onClick = { onOpenInMaps(s.point) }) { Text(stringResource(R.string.loc_open_maps)) }
                            if (s.own) Button(onClick = { onStop(s.id) }) { Text(stringResource(R.string.loc_stop)) }
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}
