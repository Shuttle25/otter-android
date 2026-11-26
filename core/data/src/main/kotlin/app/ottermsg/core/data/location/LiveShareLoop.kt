package app.ottermsg.core.data.location

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.takeWhile
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Logger

/**
 * The live-location service's run loop (D142): positions and a ticker go to [LiveShares] while an own share is on.
 * [nudge] (each start of the service) re-checks the shares at once, and a share started while the loop is ending
 * runs it again instead of being lost. [run] returns only when no own share is left (or positions failed: all stopped).
 */
class LiveShareLoop(private val shares: LiveShares, private val positions: PositionSource, private val tickMs: Long = TICK_MS) {
    private val nudges = Channel<Unit>(Channel.CONFLATED)
    private val nudged = AtomicBoolean(false)

    /** A share started or stopped: check the shares now; a loop that is ending goes on. */
    fun nudge() { nudged.set(true); nudges.trySend(Unit) }

    /** True once after a [nudge] that no run has seen yet. */
    fun takeNudge(): Boolean = nudged.getAndSet(false)

    suspend fun run() {
        do {
            nudged.set(false) // a nudge before this point found its share in the database already
            try {
                if (!shares.expire()) continue
                // the ticker ends timed shares on time while standing still (no new fixes)
                val ticks = flow { while (true) { delay(tickMs); emit(null) } }
                merge(positions.fixes().map<Fix, Fix?> { it }, ticks, nudges.receiveAsFlow().map { null })
                    .takeWhile { f -> if (f == null) shares.expire() else shares.onFix(f) }
                    .collect()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // no permission any more (SecurityException) or no position source: never share a frozen position
                log.warning("live location ended: ${e.javaClass.simpleName}") // never the coordinates
                shares.stopAll()
                return
            }
        } while (nudged.get())
    }

    companion object {
        const val TICK_MS = 60_000L
        private val log = Logger.getLogger("LiveShareLoop")
    }
}
