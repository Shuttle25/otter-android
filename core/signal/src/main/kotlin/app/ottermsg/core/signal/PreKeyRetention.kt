package app.ottermsg.core.signal

/**
 * Signed / Kyber last-resort prekey ids and retention (D163). Ids are 24-bit; id 1 belongs to registration and restore,
 * so a rotation wraps from 0xFFFFFF to 2. A replaced key is kept [KEEP_MS] for sessions started from an old bundle.
 */
object PreKeyRetention {
    const val MAX_ID = 0xFFFFFF
    const val ROTATE_MS = 7 * 24 * 3_600_000L
    const val KEEP_MS = 30 * 24 * 3_600_000L

    fun next(id: Int): Int = if (id !in 2 until MAX_ID) 2 else id + 1

    /** The first id from [start] on (wrapping, never 1) that is free for both the EC and the Kyber prekey. */
    fun freeId(store: OtterProtocolStore, start: Int): Int {
        val taken = (store.signedPreKeyIds() + store.kyberPreKeyIds()).toSet()
        var id = if (start in 2..MAX_ID) start else 2
        repeat(MAX_ID) { if (id !in taken) return id; id = next(id) }
        error("no free signed prekey id")
    }

    /**
     * Deletes keys retired at least [KEEP_MS] before [nowMs]; never [current] or [pending] (those are dropped from the
     * retired lists instead). Returns the retired lists left (signed, kyber).
     */
    fun prune(store: OtterProtocolStore, signed: Map<Int, Long>, kyber: Map<Int, Long>, current: Int, pending: Int?, nowMs: Long):
        Pair<Map<Int, Long>, Map<Int, Long>> {
        fun keep(id: Int) = id == current || id == pending
        val s = signed.filterKeys { !keep(it) }
        val k = kyber.filterKeys { !keep(it) }
        s.filterValues { nowMs - it >= KEEP_MS }.keys.forEach(store::removeSignedPreKey)
        k.filterValues { nowMs - it >= KEEP_MS }.keys.forEach(store::removeKyberPreKey)
        return s.filterValues { nowMs - it < KEEP_MS } to k.filterValues { nowMs - it < KEEP_MS }
    }
}
