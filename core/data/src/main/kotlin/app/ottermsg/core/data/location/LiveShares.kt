package app.ottermsg.core.data.location

import app.ottermsg.core.data.Clock
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.LiveLocationEntity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Drives our own live shares for `LiveLocationService` (D142): every fix goes through [UpdatePolicy] per active share,
 * a share past its end is stopped, and once no own share remains the service stops. After process death no service can
 * be running, so [stopOrphans] stops every share left active (no resume).
 */
@Singleton
class LiveShares @Inject constructor(
    private val db: OtterDatabase, private val sender: LocationSender, private val clock: Clock,
) {
    private val dao = db.liveLocationDao()
    private val lock = Mutex()
    private val lastSent = mutableMapOf<String, Pair<Fix, Long>>() // share hex → (fix, sentMs)

    /** Called by the service for every fix. Returns false when no own share is active (the service stops). */
    suspend fun onFix(fix: Fix): Boolean = step(fix)

    /** The service's ticker: ends timed shares on time even without new fixes. Returns false when none is left. */
    suspend fun expire(): Boolean = step(null)

    private suspend fun step(fix: Fix?): Boolean = lock.withLock {
        val now = clock.now()
        for (s in dao.ownActive()) {
            val k = s.messageId.toHex()
            if (now >= s.liveUntilMs) { sender.stop(s.messageId); lastSent.remove(k); continue }
            if (fix == null) continue
            // the start itself carried the position: the first update follows the policy from there
            val last = lastSent[k] ?: (s.fix() to s.updatedMs)
            if (UpdatePolicy.shouldSend(last.first, last.second, fix, now)) {
                // refused (conversation gone, left the group…): the share cannot go on
                if (sender.sendUpdate(s.messageId, fix)) lastSent[k] = fix to now
                else { sender.stop(s.messageId); lastSent.remove(k) }
            }
        }
        dao.ownActive().isNotEmpty()
    }

    /** «Остановить» or a lost permission: stops every own share. */
    suspend fun stopAll() = lock.withLock {
        dao.ownActive().forEach { sender.stop(it.messageId) }
        lastSent.clear()
    }

    /** At app start: a share can't still be running in a fresh process (D142). */
    suspend fun stopOrphans() = stopAll()

    private fun LiveLocationEntity.fix() = Fix(latE7, lonE7, accuracyM, headingDeg, speedCms, fixMs)
    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
}
