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
    /**
     * The fix time is put on our clock from the fix's age (GNSS and network times may differ from the phone's).
     * Null without an accuracy: unknown is not 0 m, and no fix is sent with a made-up accuracy.
     */
    fun toFix(l: Location, nowMs: Long = System.currentTimeMillis(), elapsedMs: Long = SystemClock.elapsedRealtime()): Fix? {
        if (!l.hasAccuracy()) return null
        val ageMs = (elapsedMs - l.elapsedRealtimeNanos / 1_000_000).coerceAtLeast(0)
        return Fix(LocationCodec.toE7(l.latitude), LocationCodec.toE7(l.longitude), l.accuracy.toInt(),
            if (l.hasBearing()) l.bearing.toInt().coerceIn(0, 359) else 0,
            if (l.hasSpeed()) (l.speed * 100).toInt() else 0, nowMs - ageMs)
    }

    fun hasPermission(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    internal fun requirePermission(ctx: Context) {
        if (!hasPermission(ctx)) throw SecurityException("no location permission")
    }

    /** One wait for the current position. */
    const val CURRENT_TIMEOUT_MS = 30_000L
}

/**
 * Two platform providers interleave: a network fix much worse than a recent GPS fix would make the share jump.
 * A fix less accurate than [factor] x the best fix of the last [windowMs] is dropped. Not thread-safe (one flow).
 */
class CoarseFixFilter(private val windowMs: Long = 30_000, private val factor: Int = 4) {
    private val recent = ArrayDeque<Fix>()

    fun accept(f: Fix): Boolean {
        while (recent.isNotEmpty() && f.fixMs - recent.first().fixMs > windowMs) recent.removeFirst()
        val best = recent.minOfOrNull { it.accuracyM }
        if (best != null && f.accuracyM > factor.toLong() * best.coerceAtLeast(1)) return false
        recent.addLast(f)
        return true
    }
}

/** Google Play services' fused positions (only where they are available). */
class FusedPositionSource(private val ctx: Context) : PositionSource {
    private val client = LocationServices.getFusedLocationProviderClient(ctx)

    @SuppressLint("MissingPermission") // checked in requirePermission
    override fun fixes(intervalMs: Long): Flow<Fix> = callbackFlow {
        PositionSources.requirePermission(ctx)
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, intervalMs).setMinUpdateIntervalMillis(5_000).build()
        val callback = object : LocationCallback() {
            override fun onLocationResult(r: LocationResult) { r.lastLocation?.let(PositionSources::toFix)?.let { trySend(it) } }
        }
        client.requestLocationUpdates(request, callback, Looper.getMainLooper()).addOnFailureListener { close(it) }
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
        val filter = CoarseFixFilter()
        val listener = LocationListenerCompat { l -> PositionSources.toFix(l)?.takeIf(filter::accept)?.let { trySend(it) } }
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
            l?.let(PositionSources::toFix)?.let { return it }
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
