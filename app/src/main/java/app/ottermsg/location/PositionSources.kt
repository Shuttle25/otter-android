package app.ottermsg.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import androidx.core.os.CancellationSignal
import app.ottermsg.core.data.location.Fix
import app.ottermsg.core.data.location.LocationCodec
import app.ottermsg.core.data.location.PositionSource
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Singleton
import kotlin.coroutines.resume

/** Fixes from Android: never logged (privacy). */
object PositionSources {
    /** The fix time is put on our clock from the fix's age (GNSS and network times may differ from the phone's). */
    fun toFix(l: Location, nowMs: Long = System.currentTimeMillis(), elapsedMs: Long = SystemClock.elapsedRealtime()): Fix {
        val ageMs = (elapsedMs - l.elapsedRealtimeNanos / 1_000_000).coerceAtLeast(0)
        return Fix(LocationCodec.toE7(l.latitude), LocationCodec.toE7(l.longitude), l.accuracy.toInt(),
            if (l.hasBearing()) l.bearing.toInt().coerceIn(0, 359) else 0,
            if (l.hasSpeed()) (l.speed * 100).toInt() else 0, nowMs - ageMs)
    }

    internal fun requirePermission(ctx: Context) {
        val fine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (fine != PackageManager.PERMISSION_GRANTED && coarse != PackageManager.PERMISSION_GRANTED)
            throw SecurityException("no location permission")
    }

    /** One wait for the current position. */
    const val CURRENT_TIMEOUT_MS = 30_000L
}

/** Google Play services' fused positions (only where they are available). */
class FusedPositionSource(private val ctx: Context) : PositionSource {
    private val client = LocationServices.getFusedLocationProviderClient(ctx)

    @SuppressLint("MissingPermission") // checked in requirePermission
    override fun fixes(intervalMs: Long): Flow<Fix> = callbackFlow {
        PositionSources.requirePermission(ctx)
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, intervalMs).setMinUpdateIntervalMillis(5_000).build()
        val callback = object : LocationCallback() {
            override fun onLocationResult(r: LocationResult) { r.lastLocation?.let { trySend(PositionSources.toFix(it)) } }
        }
        client.requestLocationUpdates(request, callback, Looper.getMainLooper())
        awaitClose { client.removeLocationUpdates(callback) }
    }

    @SuppressLint("MissingPermission") // checked in requirePermission
    override suspend fun current(): Fix? {
        PositionSources.requirePermission(ctx)
        val cancel = CancellationTokenSource()
        return withTimeoutOrNull(PositionSources.CURRENT_TIMEOUT_MS) {
            suspendCancellableCoroutine { c ->
                c.invokeOnCancellation { cancel.cancel() }
                client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cancel.token)
                    .addOnSuccessListener { l -> if (c.isActive) c.resume(l?.let(PositionSources::toFix)) }
                    .addOnFailureListener { if (c.isActive) c.resume(null) }
            }
        }
    }
}

/** Without Google Play services: the platform GPS and network providers. */
class PlatformPositionSource(private val ctx: Context) : PositionSource {
    private val lm = ctx.getSystemService(LocationManager::class.java)
    private val providers get() = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter { it in lm.allProviders }

    @SuppressLint("MissingPermission") // checked in requirePermission
    override fun fixes(intervalMs: Long): Flow<Fix> = callbackFlow {
        PositionSources.requirePermission(ctx)
        val request = LocationRequestCompat.Builder(intervalMs).setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY).build()
        val listener = LocationListenerCompat { l -> trySend(PositionSources.toFix(l)) }
        // both providers, also when off now: a provider switched on later starts delivering
        for (p in providers) LocationManagerCompat.requestLocationUpdates(lm, p, request, ContextCompat.getMainExecutor(ctx), listener)
        awaitClose { LocationManagerCompat.removeUpdates(lm, listener) }
    }

    @SuppressLint("MissingPermission") // checked in requirePermission
    override suspend fun current(): Fix? {
        PositionSources.requirePermission(ctx)
        for (p in providers.filter { lm.isProviderEnabled(it) }) {
            val signal = CancellationSignal()
            val l = withTimeoutOrNull(PositionSources.CURRENT_TIMEOUT_MS) {
                suspendCancellableCoroutine<Location?> { c ->
                    c.invokeOnCancellation { signal.cancel() }
                    LocationManagerCompat.getCurrentLocation(lm, p, signal, ContextCompat.getMainExecutor(ctx)) { if (c.isActive) c.resume(it) }
                }
            }
            if (l != null) return PositionSources.toFix(l)
        }
        return null
    }
}

@Module
@InstallIn(SingletonComponent::class)
object PositionModule {
    /** play-services-location only where Google Play services are usable (D142); otherwise the platform providers. */
    @Provides @Singleton fun positionSource(@ApplicationContext ctx: Context): PositionSource =
        if (GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(ctx) == ConnectionResult.SUCCESS) FusedPositionSource(ctx)
        else PlatformPositionSource(ctx)
}
