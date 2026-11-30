package app.ottermsg.core.data.group

import app.ottermsg.core.database.tx
import app.ottermsg.core.crypto.GroupRules
import app.ottermsg.core.crypto.GroupRules.Verdict
import app.ottermsg.core.crypto.GroupSigning
import app.ottermsg.core.data.Clock
import app.ottermsg.core.data.account.AccountRepository
import app.ottermsg.core.data.directory.DirectorySync
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.dao.GroupDao
import app.ottermsg.core.database.entity.GroupEntity
import app.ottermsg.core.database.entity.GroupMemberEntity
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.entity.PendingGroupUpdateEntity
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.core.network.NodeApi
import app.ottermsg.proto.v1.GroupState
import app.ottermsg.proto.v1.SignedGroupState
import com.google.protobuf.ByteString
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.SecureRandom
import java.util.logging.Logger
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

/**
 * Applies signed group states, local and incoming alike: verify → [GroupRules] → store state, members, conversation
 * and system events, or park (D36) / drop. After every accepted state the parked updates of that group are retried.
 *
 * A state signed by an account revoked on this phone (verified REVOCATION, verified REKEY of that account, or a
 * duplicate-invite loser) is refused like a bad signature, never parked: once revoked, an account's signatures no longer
 * authorize changes, whatever version they carry (a lost phone, or a re-keyed member's old key, could still sign). A
 * state we already hold from such a signer no longer outranks valid states of the honest members ([GroupRules.evaluate],
 * `currentSignerRevoked`), so every phone converges on the remaining admins' next state.
 */
@Singleton
class GroupApplier @Inject constructor(
    private val db: OtterDatabase, private val accounts: AccountRepository, private val directory: DirectorySync, private val clock: Clock,
) {
    private val groups: GroupDao = db.groupDao()
    private val contacts = db.contactDao()
    private val conversations = db.conversationDao()
    private val messages = db.messageDao()
    private val rng = SecureRandom()
    private val lock = Mutex()

    /** Current accepted state of a group, or null. */
    suspend fun current(groupId: ByteArray): GroupRules.Applied? = groups.get(groupId)?.let { applied(it) }

    /** Applies [signed] received from [from]; [api] (if online) lets an unknown signer be looked up once. */
    suspend fun apply(signed: SignedGroupState, from: ByteArray, api: NodeApi? = null): Result = lock.withLock { applyLocked(signed, from, api) }

    /**
     * Local change: builds the next state from the current one under the lock, signs it and applies it like an incoming
     * update. Throws [GroupChangeRefused] when the rules would reject it (e.g. a non-admin rename).
     */
    suspend fun change(groupId: ByteArray?, build: (current: GroupState?) -> GroupState): Pair<SignedGroupState, GroupState?> = lock.withLock {
        val me = accounts.require()
        val cur = groupId?.let { current(it) }
        val next = build(cur?.state)
        val prev = groups.get(next.groupId.toByteArray())?.prevState?.let { GroupState.parseFrom(it) }
        val verdict = GroupRules.evaluate(cur, prev, next, me.userId, rekeys = rekeys(), currentSignerRevoked = signedByRevoked(cur))
        if (verdict != Verdict.Accept) throw GroupChangeRefused(verdict.toString())
        val signed = GroupSigning.sign(next, me.accountKey)
        val r = applyLocked(signed, me.userId, null)
        check(r.verdict == Verdict.Accept) { "local change not accepted: ${r.verdict}" }
        signed to cur?.state
    }

    /** Retries the parked updates of every group (D112: a swap parked as "unknown rekey" once its REKEY is known). */
    suspend fun retryAllParked(): List<ByteArray> = lock.withLock {
        val accepted = mutableListOf<ByteArray>()
        for (gid in groups.groupsWithPendingUpdates()) {
            val before = groups.get(gid)?.version
            retryParked(gid)
            if (groups.get(gid)?.version != before) accepted += gid
        }
        accepted
    }

    /** The winning verified REKEYs (D111), old user id → new user id. */
    private suspend fun rekeys(): Map<ByteString, ByteString> =
        db.rekeyDao().all().associate { ByteString.copyFrom(it.oldUserId) to ByteString.copyFrom(it.newUserId) }

    class Result(val verdict: Verdict, val groupId: ByteArray?, /** Groups with a newly accepted state (incl. unparked updates). */ val accepted: List<ByteArray>)

    private suspend fun applyLocked(signed: SignedGroupState, from: ByteArray, api: NodeApi?): Result {
        val state = runCatching { GroupState.parseFrom(signed.state) }.getOrNull() ?: return Result(Verdict.Reject("malformed"), null, emptyList())
        val gid = state.groupId.toByteArray()
        val signer = signed.signer.toByteArray()
        val pub = when (val k = signerKey(signer, api)) {
            SignerKey.Unknown -> {
                park(gid, signed, from)
                return Result(Verdict.Park("unknown signer"), gid, emptyList())
            }
            SignerKey.Revoked -> return Result(Verdict.Reject("revoked signer"), gid, emptyList())
            is SignerKey.Known -> k.pub
        }
        if (!GroupSigning.verify(signed, pub)) return Result(Verdict.Reject("bad signature"), gid, emptyList())
        val verdict = evaluateAndStore(signed, state, signer, from)
        val accepted = mutableListOf<ByteArray>()
        if (verdict == Verdict.Accept) {
            accepted += gid
            retryParked(gid)
            if (api != null) fetchUnknownMembers(gid, api)
        }
        if (verdict != Verdict.Accept) log.fine("group update ${verdict}")
        return Result(verdict, gid, accepted)
    }

    private sealed interface SignerKey {
        class Known(val pub: ByteArray) : SignerKey
        /** Not in the directory yet (or only link-known): park until it is. */
        data object Unknown : SignerKey
        /** Revoked on this phone: the signature authorizes nothing, the state is refused. */
        data object Revoked : SignerKey
    }

    private suspend fun signerKey(signer: ByteArray, api: NodeApi?): SignerKey {
        val me = accounts.require()
        if (signer.contentEquals(me.userId)) return SignerKey.Known(me.accountKey.publicKey)
        suspend fun known(): SignerKey? {
            if (isRevoked(signer)) return SignerKey.Revoked
            // a link-only contact (C23) is not trusted to sign group states
            return contacts.get(signer)?.takeIf { it.entryVersion > 0 }?.let { SignerKey.Known(it.accountPub) }
        }
        known()?.let { return it }
        if (api == null) return SignerKey.Unknown
        try { directory.fetch(api, listOf(signer)) } catch (e: CancellationException) { throw e } catch (e: Exception) { return SignerKey.Unknown }
        return known() ?: SignerKey.Unknown
    }

    /**
     * M9.5 (D137): members this phone has no entry for (not in its visible set) are fetched by id, so their keys are
     * known before anything is sent to the group; a failure waits for the next directory sync (it refreshes members).
     */
    private suspend fun fetchUnknownMembers(gid: ByteArray, api: NodeApi) {
        val me = accounts.require().userId
        val unknown = groups.members(gid).map { it.userId }
            .filter { !it.contentEquals(me) && contacts.get(it)?.takeIf { c -> c.entryVersion > 0 } == null }
        if (unknown.isEmpty()) return
        try { directory.fetch(api, unknown) } catch (e: CancellationException) { throw e } catch (e: Exception) {
            log.fine("group members not fetched: ${e.message}")
        }
    }

    /** Revoked on this phone: REVOCATION or duplicate-invite loser (sticky `revoked` flag), or the old side of a verified REKEY. */
    private suspend fun isRevoked(user: ByteArray): Boolean =
        contacts.get(user)?.revoked == true || db.rekeyDao().get(user) != null

    /** [state] was signed by someone other than us who is revoked by now. */
    private suspend fun signedByRevoked(state: GroupRules.Applied?): Boolean =
        state != null && !state.signer.contentEquals(accounts.require().userId) && isRevoked(state.signer)

    private suspend fun park(gid: ByteArray, signed: SignedGroupState, from: ByteArray) {
        groups.insertPendingUpdate(PendingGroupUpdateEntity(groupId = gid, signed = signed.toByteArray(), fromUser = from, receivedMs = clock.now()))
    }

    /** Verdict for [state]; on Accept it is stored with its members, conversation and events in one transaction. */
    private suspend fun evaluateAndStore(signed: SignedGroupState, state: GroupState, signer: ByteArray, from: ByteArray, parkIt: Boolean = true): Verdict {
        val gid = state.groupId.toByteArray()
        val me = accounts.require().userId
        return db.tx {
            val row = groups.get(gid)
            val cur = row?.let { applied(it) }
            val prev = row?.prevState?.let { GroupState.parseFrom(it) }
            val rekeys = rekeys()
            val verdict = GroupRules.evaluate(cur, prev, state, signer, signed.state.toByteArray(), rekeys, signedByRevoked(cur))
            when (verdict) {
                is Verdict.Park -> { if (parkIt) park(gid, signed, from); return@tx verdict }
                is Verdict.Reject -> return@tx verdict
                Verdict.Accept -> {}
            }
            val old = cur?.state
            // A concurrent winner at the same version replaces the loser but keeps the common previous state (D37).
            val newPrev = if (old != null && old.version == state.version) row.prevState else old?.toByteArray()
            val iAmMember = state.membersList.any { it.toByteArray().contentEquals(me) }
            groups.upsert(GroupEntity(gid, state.name, state.family, state.version, signed.toByteArray(), newPrev, iAmMember,
                state.createdBy.toByteArray()))
            val admins = state.adminsList.map { it.toByteArray().toList() }.toSet()
            groups.replaceMembers(gid, state.membersList.map { GroupMemberEntity(gid, it.toByteArray(), it.toByteArray().toList() in admins) })
            val now = clock.now()
            val cid = conversations.getOrCreateGroupConversation(gid, state.name, now)
            conversations.setGroupTitle(gid, state.name)
            for (e in GroupEvents.between(old, state, signer, me, rekeys)) {
                messages.insert(MessageEntity(messageId = ByteArray(16).also(rng::nextBytes), conversationId = cid, senderId = signer,
                    outgoing = false, sentMs = now, receivedMs = now, body = "", status = MessageStatus.DELIVERED,
                    kind = MessageKind.SYSTEM_GROUP, systemData = e.toByteArray()))
            }
            // D112: a re-keyed member stays in the group under its new account: «Ключ безопасности изменился», not removed/added
            for (n in GroupEvents.swapped(old, state, rekeys).values) {
                messages.insert(MessageEntity(messageId = ByteArray(16).also(rng::nextBytes), conversationId = cid, senderId = n.toByteArray(),
                    outgoing = false, sentMs = now, receivedMs = now, body = "", status = MessageStatus.DELIVERED,
                    kind = MessageKind.SYSTEM_KEY_CHANGED, readReceiptSent = true))
            }
            conversations.touch(cid, now)
            // Rotation: anyone removed (or left, or swapped for its re-keyed account, D112) ⇒ our next group message uses a
            // fresh sender key shared with the rest.
            val removedSomeone = old != null && old.membersList.any { it !in state.membersList }
            // D140: a member who left or was removed (or swapped for its re-keyed account) can't send a stop to the group
            // any more: their shares end here; once we are out ourselves, every share of the group ends.
            if (!iAmMember) db.liveLocationDao().stopAllIn(cid)
            else old?.membersList.orEmpty().filter { it !in state.membersList }
                .forEach { db.liveLocationDao().stopFrom(cid, it.toByteArray()) }
            // D162: someone new (also a re-keyed member's new account) gets my profile photo before my next message there
            if (old == null || state.membersList.any { it !in old.membersList }) db.avatarDao().resetGroup(gid)
            if (removedSomeone) {
                groups.deleteMyDistribution(gid)
                groups.clearShared(gid)
            }
            verdict
        }
    }

    /** Retries parked updates of [gid] until none is accepted in a full pass (D36); expired ones are dropped. */
    private suspend fun retryParked(gid: ByteArray) {
        groups.prunePendingUpdates(clock.now() - GroupDao.PENDING_TTL_MS)
        while (true) {
            var progress = false
            for (p in groups.pendingUpdates(gid)) {
                val signed = runCatching { SignedGroupState.parseFrom(p.signed) }.getOrNull()
                val state = signed?.let { runCatching { GroupState.parseFrom(it.state) }.getOrNull() }
                if (signed == null || state == null) { groups.deletePendingUpdate(p.id); continue }
                val pub = when (val k = signerKey(signed.signer.toByteArray(), null)) {
                    SignerKey.Unknown -> continue
                    SignerKey.Revoked -> { groups.deletePendingUpdate(p.id); continue } // revoked while parked
                    is SignerKey.Known -> k.pub
                }
                if (!GroupSigning.verify(signed, pub)) { groups.deletePendingUpdate(p.id); continue }
                when (evaluateAndStore(signed, state, signed.signer.toByteArray(), p.fromUser, parkIt = false)) {
                    Verdict.Accept -> { groups.deletePendingUpdate(p.id); progress = true }
                    is Verdict.Park -> {} // stays parked; its 30-day clock keeps running from the first receipt
                    is Verdict.Reject -> groups.deletePendingUpdate(p.id)
                }
            }
            if (!progress) return
        }
    }

    private fun applied(row: GroupEntity): GroupRules.Applied {
        val signed = SignedGroupState.parseFrom(row.stateSigned)
        return GroupRules.Applied(GroupState.parseFrom(signed.state), signed.signer.toByteArray(), signed.state.toByteArray())
    }

    companion object { private val log = Logger.getLogger("GroupApplier") }
}

class GroupChangeRefused(reason: String) : Exception(reason)
