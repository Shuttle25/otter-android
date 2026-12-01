package app.ottermsg.core.data.signal

import app.ottermsg.core.crypto.RecordCodec
import app.ottermsg.core.data.Clock
import app.ottermsg.core.data.account.AccountRepository
import app.ottermsg.core.data.settings.Settings
import app.ottermsg.core.network.NodeApi
import app.ottermsg.core.signal.PreKeyFactory
import app.ottermsg.core.signal.PreKeyRetention
import app.ottermsg.proto.v1.PreKeys
import app.ottermsg.proto.v1.RecordType
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * D163: every [ROTATE_MS] a new signed EC prekey and a new Kyber last-resort prekey (one shared id) are published in a
 * PREKEYS record; the replaced ones are deleted [KEEP_MS] later, so sessions started from an old bundle still open.
 *
 * Crash safety: the pending id is written before its keys are generated, and the keys are generated only if not
 * stored yet, so a retry (after a failed upload or a process death) publishes the same keys. The rotation counts only
 * once a node accepted the record; the pending marker is cleared last.
 */
@Singleton
class SignedPrekeyRotation @Inject constructor(
    private val accounts: AccountRepository, private val settings: Settings, private val signal: SignalService, private val clock: Clock,
) {
    private val mutex = Mutex()

    /** On each sync: prunes expired retired keys, then publishes a new pair if due (or the pending one). */
    suspend fun rotateIfDue(api: NodeApi) = mutex.withLock {
        prune(clock.now())
        val id = settings.pendingSignedRotation() ?: run {
            // A negative difference (the clock was ahead at the last rotation) stalls rotation on purpose. It is bounded
            // to about 5 min: rotatedMs is written only after the node accepted the record, which it does not for a
            // createdMs too far ahead. Rotating anyway would not help: a record backdated below the last one is
            // ignored by the node, which keeps the newest PREKEYS.
            if (clock.now() - settings.signedPrekeyRotatedMs() < ROTATE_MS) return@withLock
            val start = settings.signedPrekeyNextId()
            signal.withSessions { store, _ -> PreKeyRetention.freeId(store, start) }
                .also { settings.setPendingSignedRotation(it) } // before the keys exist: no orphaned keys after a crash
        }
        val now = clock.now()
        val (signed, kyber) = signal.withSessions { store, _ -> PreKeyFactory.rotation(store, id, now) }
        val me = accounts.require()
        val payload = PreKeys.newBuilder().setDeviceId(1).setRegistrationId(me.registrationId).setInstalledMs(settings.installedMs())
            .setSignedPrekey(signed).setKyberPrekey(kyber).build()
        // createdMs = now: the node keeps the signed / Kyber prekeys of the newest PREKEYS record (D163)
        api.uploadPrekeys(me.sign(RecordCodec.body(RecordType.PREKEYS, me.userId, payload.toByteArray(), createdMs = now)))

        // Accepted. Every step below is safe to repeat if the process dies before the marker is cleared.
        val old = settings.signedPrekeyCurrentId()
        if (old != id) {
            settings.setRetiredSignedPrekeys(settings.retiredSignedPrekeys() + (old to now))
            settings.setRetiredKyberPrekeys(settings.retiredKyberPrekeys() + (old to now))
            settings.setSignedPrekeyCurrentId(id)
        }
        settings.setSignedPrekeyNextId(PreKeyRetention.next(id))
        settings.setSignedPrekeyRotatedMs(now)
        settings.setPendingSignedRotation(null)
    }

    private suspend fun prune(now: Long) {
        val current = settings.signedPrekeyCurrentId()
        val pending = settings.pendingSignedRotation()
        val signedRetired = settings.retiredSignedPrekeys()
        val kyberRetired = settings.retiredKyberPrekeys()
        if (signedRetired.isEmpty() && kyberRetired.isEmpty()) return
        val (s, k) = signal.withSessions { store, _ -> PreKeyRetention.prune(store, signedRetired, kyberRetired, current, pending, now) }
        if (s != signedRetired) settings.setRetiredSignedPrekeys(s)
        if (k != kyberRetired) settings.setRetiredKyberPrekeys(k)
    }

    companion object {
        const val ROTATE_MS = PreKeyRetention.ROTATE_MS
        const val KEEP_MS = PreKeyRetention.KEEP_MS
    }
}
