package app.ottermsg.core.data.avatar

import app.ottermsg.core.data.Clock
import app.ottermsg.core.data.account.AccountRepository
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.AvatarEntity
import app.ottermsg.core.database.tx
import app.ottermsg.proto.v1.ProfileUpdate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import javax.inject.Inject
import javax.inject.Singleton

/**
 * D162: profile photos — mine (set, remove, fanned out by [AvatarSender]) and others' (incoming [ProfileUpdate]s with
 * every check). A photo is a ≤ 96 KiB JPEG of 64..640 px a side ([AvatarRules]); the engine never decodes it.
 */
@Singleton
class AvatarRepository @Inject constructor(
    private val db: OtterDatabase, private val accounts: AccountRepository, private val sender: AvatarSender, private val clock: Clock,
) {
    private val dao get() = db.avatarDao()

    /** Every stored photo (mine included; removed ones left out); emits on every change. */
    fun observePhotos(): Flow<List<AvatarEntity>> = dao.observeAll()

    /** My photo's JPEG, or null; emits on every change. */
    fun observeMine(): Flow<ByteArray?> = combine(accounts.account, dao.observeAll()) { acc, all ->
        acc?.userId?.let { me -> all.firstOrNull { it.userId.contentEquals(me) }?.jpeg }
    }
        .distinctUntilChanged { a, b -> a.contentEqualsNullable(b) }

    /** The stored photo of [userId], or null (none, or removed). */
    suspend fun jpeg(userId: ByteArray): ByteArray? = dao.get(userId)?.jpeg

    /** My photo's JPEG, or null. */
    suspend fun myJpeg(): ByteArray? = jpeg(accounts.require().userId)

    /**
     * Sets my photo: [jpeg] must pass [AvatarRules.valid] (the UI makes it with PhotoPrep at [AvatarRules.EDGE]). Stored with
     * version = now (strictly above the previous one), then sent to everyone ([AvatarSender.fanOut]). False if invalid.
     */
    suspend fun setMine(jpeg: ByteArray): Boolean {
        if (!AvatarRules.valid(jpeg)) return false
        store(jpeg)
        return true
    }

    /** Removes my photo: a tombstone with a new version, sent to everyone as `removed`. */
    suspend fun removeMine() = store(null)

    private suspend fun store(jpeg: ByteArray?) {
        val me = accounts.require().userId
        db.tx {
            val now = clock.now()
            dao.upsert(AvatarEntity(me, maxOf(now, (dao.get(me)?.version ?: 0) + 1), jpeg, now))
        }
        sender.fanOut()
    }

    /**
     * An incoming [u] from [from]; [groupId] = the group the envelope came through (null: a 1:1 Signal envelope). Anything
     * that fails a check is ignored silently: not a verified, non-revoked contact; group context differing from the
     * envelope's; a group update while I am not a member or from a non-member (never parked); a 1:1 update from someone
     * with neither a chat nor a shared group; a version not above the stored one or more than [AvatarRules.FUTURE_MS]
     * ahead; a photo failing [AvatarRules.valid]. Only the `avatars` row changes: never a chat, message, unread or alert.
     */
    suspend fun onIncoming(from: ByteArray, groupId: ByteArray?, u: ProfileUpdate) {
        val me = accounts.require().userId
        db.tx {
            val now = clock.now()
            if (from.contentEquals(me)) return@tx
            val c = db.contactDao().get(from) ?: return@tx
            if (c.entryVersion <= 0 || c.revoked) return@tx
            val gid = if (u.hasGroup()) u.group.groupId.toByteArray() else null
            if (!gid.contentEqualsNullable(groupId)) return@tx
            val groups = db.groupDao()
            val allowed = if (gid != null) {
                groups.get(gid)?.iAmMember == true && groups.isMember(gid, me) > 0 && groups.isMember(gid, from) > 0
            } else {
                db.conversationDao().byPeer(from) != null ||
                    groups.groupsWithMember(from).any { g -> groups.get(g)?.iAmMember == true && groups.isMember(g, me) > 0 }
            }
            if (!allowed) return@tx
            val v = u.version
            if (v <= 0 || v > now + AvatarRules.FUTURE_MS) return@tx
            val stored = dao.get(from)
            if (stored != null && v <= stored.version) return@tx
            if (u.removed) { dao.upsert(AvatarEntity(from, v, null, now)); return@tx }
            val jpeg = u.avatarJpeg.toByteArray()
            if (!AvatarRules.valid(jpeg)) return@tx
            dao.upsert(AvatarEntity(from, v, jpeg, now))
        }
    }

    /** A revoked (or re-keyed) account's photo is deleted. */
    suspend fun onRevoked(userId: ByteArray) = dao.delete(userId)

    private fun ByteArray?.contentEqualsNullable(o: ByteArray?) = if (this == null) o == null else o != null && contentEquals(o)
}
