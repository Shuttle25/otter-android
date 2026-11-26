package app.ottermsg.core.data.location

import kotlinx.coroutines.flow.Flow

/** The device position (the app: fused positions with Google Play services, else the platform GPS + network providers). */
interface PositionSource {
    /** Emits fixes until the flow is cancelled. Throws SecurityException without permission. */
    fun fixes(intervalMs: Long = 10_000): Flow<Fix>
    suspend fun current(): Fix?
}
