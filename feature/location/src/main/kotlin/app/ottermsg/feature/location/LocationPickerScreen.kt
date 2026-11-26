package app.ottermsg.feature.location

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ottermsg.core.data.location.LocationCodec
import app.ottermsg.core.ui.components.OtterTopBar

/** The five live periods (D140) in the order shown. */
internal val LIVE_CHOICES = listOf(
    900 to R.string.loc_live_15m, 1800 to R.string.loc_live_30m, 3600 to R.string.loc_live_1h,
    28800 to R.string.loc_live_8h, LocationCodec.UNTIL_STOPPED to R.string.loc_live_until_stop,
)

private val WORLD = GeoPoint(20.0, 0.0)

@Composable
fun LocationPickerRoute(onBack: () -> Unit, vm: LocationViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    val ui by vm.picker.collectAsStateWithLifecycle()
    // precise or approximate: the user chooses in Android's dialog; either is enough to send
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> vm.onPermission(r.values.any { it }) }
    val perms = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    LaunchedEffect(Unit) {
        val has = perms.any { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }
        if (has) vm.onPermission(true) else ask.launch(perms)
    }
    LaunchedEffect(vm) {
        vm.events.collect { e ->
            when (e) {
                LocationEvent.Done -> onBack()
                LocationEvent.LiveRefused -> Toast.makeText(ctx, R.string.loc_live_refused, Toast.LENGTH_LONG).show()
            }
        }
    }
    LocationPickerScreen(ui, onBack = onBack, onAllow = { ask.launch(perms) }, onCenter = vm::onCenter,
        onSendCurrent = vm::sendCurrent, onSendPoint = vm::sendPoint, onStartLive = vm::startLive)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LocationPickerScreen(
    state: PickerUi, onBack: () -> Unit, onAllow: () -> Unit, onCenter: (GeoPoint) -> Unit,
    onSendCurrent: () -> Unit, onSendPoint: () -> Unit, onStartLive: (Int) -> Unit,
) {
    val pos = state.position
    val here = pos?.let { GeoPoint.e7(it.latE7, it.lonE7) }
    val you = stringResource(R.string.loc_you)
    Scaffold(topBar = { OtterTopBar(title = stringResource(R.string.loc_title), onBack = onBack) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                OtterMap(camera = here ?: WORLD, zoom = if (here != null) 15.0 else 1.0,
                    markers = listOfNotNull(here?.let { MapMarker(it, you, "#2F80ED") }),
                    modifier = Modifier.fillMaxSize(), onCenter = onCenter, onMapLongPress = null)
                // the pin stays in the middle; the user moves the map under it
                Icon(Icons.Filled.Place, contentDescription = stringResource(R.string.loc_pin), tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.align(Alignment.Center).size(40.dp).offset(y = (-20).dp))
            }
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    !state.permission -> {
                        Text(stringResource(R.string.loc_permission), style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = onAllow) { Text(stringResource(R.string.loc_allow)) }
                    }
                    here == null && state.locating -> Text(stringResource(R.string.loc_locating), style = MaterialTheme.typography.bodyMedium)
                }
                val shown = state.point ?: here
                if (shown != null) Text(coordinatesText(shown, if (state.point == null) pos?.accuracyM else null),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = onSendCurrent, enabled = pos != null && !state.busy, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.loc_send_current))
                }
                OutlinedButton(onClick = onSendPoint, enabled = state.point != null && !state.busy, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.loc_send_point))
                }
                Text(stringResource(R.string.loc_live), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((period, label) in LIVE_CHOICES) {
                        OutlinedButton(onClick = { onStartLive(period) }, enabled = pos != null && !state.busy) { Text(stringResource(label)) }
                    }
                }
            }
        }
    }
}
