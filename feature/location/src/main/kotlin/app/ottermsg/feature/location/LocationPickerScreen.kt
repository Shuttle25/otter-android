package app.ottermsg.feature.location

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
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

private val PERMS = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

private fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/** The app's page in Android's settings: the only way back after «Больше не спрашивать». */
private fun openAppSettings(ctx: Context) {
    try { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))) }
    catch (e: ActivityNotFoundException) { ctx.startActivity(Intent(Settings.ACTION_SETTINGS)) }
}

@Composable
fun LocationPickerRoute(onBack: () -> Unit, vm: LocationViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    val ui by vm.picker.collectAsStateWithLifecycle()
    fun granted() = PERMS.any { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }
    // precise or approximate: the user chooses in Android's dialog; either is enough to send. Refused with no rationale
    // left to show: Android will not ask again, so the screen offers the app's settings page instead.
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        val ok = r.values.any { it }
        val activity = ctx.activity()
        vm.onPermission(ok, deniedForGood = !ok && activity != null &&
            PERMS.none { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) })
    }
    LaunchedEffect(Unit) { if (granted()) vm.onPermission(true) else ask.launch(PERMS) }
    // back from Android's settings (permission or location switched on): look again
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (granted() && (!ui.permission || ui.noFix)) { if (ui.permission) vm.locate() else vm.onPermission(true) }
    }
    LaunchedEffect(vm) {
        vm.events.collect { e ->
            when (e) {
                LocationEvent.Done -> onBack()
                LocationEvent.LiveRefused -> Toast.makeText(ctx, R.string.loc_live_refused, Toast.LENGTH_LONG).show()
            }
        }
    }
    LocationPickerScreen(ui, onBack = onBack, onAllow = { ask.launch(PERMS) }, onOpenSettings = { openAppSettings(ctx) },
        onRetry = vm::locate, onCenter = vm::onCenter,
        onSendCurrent = vm::sendCurrent, onSendPoint = vm::sendPoint, onStartLive = vm::startLive)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LocationPickerScreen(
    state: PickerUi, onBack: () -> Unit, onAllow: () -> Unit, onOpenSettings: () -> Unit, onRetry: () -> Unit,
    onCenter: (GeoPoint) -> Unit,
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
                        if (state.deniedForGood) OutlinedButton(onClick = onOpenSettings) { Text(stringResource(R.string.loc_open_settings)) }
                        else OutlinedButton(onClick = onAllow) { Text(stringResource(R.string.loc_allow)) }
                    }
                    here == null && state.locating -> Text(stringResource(R.string.loc_locating), style = MaterialTheme.typography.bodyMedium)
                    here == null && state.noFix -> {
                        Text(stringResource(R.string.loc_no_fix), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error)
                        OutlinedButton(onClick = onRetry) { Text(stringResource(R.string.loc_retry)) }
                    }
                }
                val shown = state.point ?: here
                if (shown != null) Text(coordinatesText(shown, if (state.point == null) pos?.accuracyM else null),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = onSendCurrent, enabled = pos != null && !state.busy, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.loc_send_current), textAlign = TextAlign.Center)
                }
                OutlinedButton(onClick = onSendPoint, enabled = state.point != null && !state.busy, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.loc_send_point), textAlign = TextAlign.Center)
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
