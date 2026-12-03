package app.ottermsg.core.data.backup

import app.ottermsg.core.crypto.BackupKeys
import app.ottermsg.core.crypto.BlobCipher
import app.ottermsg.core.crypto.RecordCodec
import app.ottermsg.core.data.Clock
import app.ottermsg.core.data.account.AccountRepository
import app.ottermsg.core.data.account.SeedVault
import app.ottermsg.core.data.bs
import app.ottermsg.core.data.invite.OnlineApi
import app.ottermsg.core.data.media.BlobMetaBuilder
import app.ottermsg.core.data.platform.AppDirs
import app.ottermsg.core.data.settings.Settings
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.tx
import app.ottermsg.core.network.NodeApi
import app.ottermsg.core.network.RpcException
import app.ottermsg.proto.v1.BackupMeta
import app.ottermsg.proto.v1.BlobMeta
import app.ottermsg.proto.v1.RecordType
import app.ottermsg.proto.v1.Status
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

sealed interface BackupState {
    data object Off : BackupState
    /** [lastMs] = 0: no successful backup yet. [error]: BackupManager.ERR_* of the last attempt, 0 = none. */
    data class On(val lastMs: Long, val running: Boolean, val error: Int) : BackupState
}

/** Password backups (D50/D55). Keys are derived once and kept wrapped; backups run while the app is in use. */
@Singleton
class BackupManager @Inject constructor(
    private val dirs: AppDirs,
    private val db: OtterDatabase, private val accounts: AccountRepository, private val settings: Settings,
    private val vault: SeedVault, private val online: Provider<OnlineApi>, private val clock: Clock,
) {
    /** Key derivation; tests swap in cheap parameters. */
    internal var derive: (String, ByteArray, BackupKeys.Profile) -> BackupKeys.Keys = { pw, salt, p -> BackupKeys.derive(pw, salt, p) }
    private val mutex = Mutex()
    private val running = MutableStateFlow(false)

    /**
     * D168: a real backup whose keys come from profile P1 — «Обновите защиту копии» until the member re-enters the
     * password ([reprotect]) or sets a new one.
     */
    val needsReprotect: Flow<Boolean> = combine(settings.observeBackupEnabled(), settings.observeBackupProfile()) { on, p ->
        on && p == BackupKeys.Profile.P1
    }

    val state: Flow<BackupState> = combine(settings.observeBackupEnabled(), settings.observeBackupLastMs(),
        settings.observeBackupError(), running) { on, last, err, run ->
        if (!on) BackupState.Off else BackupState.On(last, run, err)
    }

    /** Sets the password (first time or change: new salt, new keys) and backs up at once. */
    suspend fun setPassword(password: String): Int {
        if (PasswordPolicy.check(password) != PasswordPolicy.Result.OK) return ERR_WEAK
        val salt = BackupKeys.newSalt()
        val profile = BackupKeys.Profile.CURRENT
        val keys = derived { derive(password, salt, profile) } ?: return ERR_MEMORY
        val wrapped = vault.wrap(keys.backupKey + keys.authSecret)
        mutex.withLock {
            // salt, profile and secret belong together: one transaction, or a crash leaves a salt the secret doesn't fit
            db.tx {
                settings.setBackupSalt(salt)
                settings.setBackupProfile(profile)
                settings.setBackupSecret(wrapped)
                settings.setBackupError(0)
            }
        }
        return runNow()
    }

    /** «Создать сейчас»: needs a connection. */
    suspend fun runNow(): Int {
        val api = online.get().current() ?: return ERR_OFFLINE.also { settings.setBackupError(it) }
        return run(api)
    }

    /**
     * «Обновите защиту копии» (D168): checks [password] against the stored P1 keys (stored salt, P1, constant-time
     * comparison of auth_secret), then uploads a new backup version with P2 keys and a new salt. Nothing is sent before
     * the check passes, and the stored keys change only after the new backup is published: a wrong password, no
     * connection, too little memory or a failed upload leave the P1 backup and the prompt as they were.
     */
    suspend fun reprotect(password: String): Int {
        val wrapped = settings.backupSecret() ?: return ERR_OFF
        val oldProfile = settings.backupProfile()
        val oldSalt = settings.backupSalt() ?: return ERR_OFF
        val check = derived { derive(password, oldSalt, oldProfile) } ?: return ERR_MEMORY
        val stored = vault.unwrap(wrapped).copyOfRange(32, 64)
        if (!MessageDigest.isEqual(check.authSecret, stored)) return ERR_WRONG_PASSWORD
        val api = online.get().current() ?: return ERR_OFFLINE
        val salt = BackupKeys.newSalt()
        val profile = BackupKeys.Profile.CURRENT
        val keys = derived { derive(password, salt, profile) } ?: return ERR_MEMORY
        return run(api, NewKeys(salt, profile, keys, replaces = wrapped))
    }

    /** Runs a key derivation off the main thread; null when there is no room for it (P2 needs 128 MiB). */
    private suspend fun derived(block: () -> BackupKeys.Keys): BackupKeys.Keys? = withContext(Dispatchers.Default) {
        try { block() } catch (e: OutOfMemoryError) { null }
    }

    /** Keys for a backup run that become the stored ones only once that backup is published (D168). */
    private class NewKeys(val salt: ByteArray, val profile: BackupKeys.Profile, val keys: BackupKeys.Keys, val replaces: ByteArray)

    /** From each sync session: back up if the last success is older than 24 h; without a backup, make sure of the decoy. */
    suspend fun runIfDue(api: NodeApi) {
        if (settings.backupSecret() == null) { publishDecoyIfNeeded(api); return }
        if (clock.now() - settings.backupLastMs() < DAY_MS) return
        run(api)
    }

    /**
     * C20: an account without a backup publishes one decoy BACKUP_META (version 0, random salt and verifier, no blob),
     * so every node answers backup.auth for it exactly as for an account with a backup. A real backup replaces it.
     * A node older than 0.9.0 refuses it (INVALID): tried again next session. D168: a decoy published with older
     * numbers (P1, before 0.20.0) is published once more with [BackupKeys.Profile.CURRENT]'s; the newer version-0
     * meta wins on the nodes by created_ms, and a real backup (version ≥ 1) is never replaced by it.
     */
    internal suspend fun publishDecoyIfNeeded(api: NodeApi) {
        if (settings.backupVersion() != 0L) return
        if (settings.backupDecoyDone() && settings.backupDecoyProfile() == BackupKeys.Profile.CURRENT) return
        val me = accounts.require()
        val profile = BackupKeys.Profile.CURRENT
        val meta = BackupMeta.newBuilder().setVersion(0).setSalt(bs(BackupKeys.newSalt()))
            .setKdfMKib(profile.mKib).setKdfT(profile.t).setKdfP(profile.p)
            .setAuthVerifier(bs(ByteArray(32).also(SecureRandom()::nextBytes)))
            .setBlobKey(bs(me.userId + ByteArray(16))).setSize(0).build()
        try {
            api.backupPublish(me.sign(RecordCodec.body(RecordType.BACKUP_META, me.userId, meta.toByteArray(),
                createdMs = clock.now())))
            settings.setBackupDecoyDone(true)
            settings.setBackupDecoyProfile(profile)
        } catch (e: RpcException) {
            // refused (an older node): next session
        } catch (e: IOException) {
            // connection dropped: next session
        }
    }

    /** One backup run with the stored keys, or with [next] (stored only after this backup is published, D168). */
    private suspend fun run(api: NodeApi, next: NewKeys? = null): Int = mutex.withLock {
        val wrapped = settings.backupSecret() ?: return ERR_OFF
        // the password was changed while [reprotect] derived its keys: the new password stands
        // (already re-protected by that change → OK; otherwise a generic failure, the prompt stays)
        if (next != null && !wrapped.contentEquals(next.replaces)) return if (settings.backupProfile() == BackupKeys.Profile.P1) ERR_NETWORK else OK
        running.value = true
        val file = File(dirs.cache, "backup-${System.nanoTime()}.otb")
        try {
            val secret = next?.let { it.keys.backupKey + it.keys.authSecret } ?: vault.unwrap(wrapped)
            val backupKey = secret.copyOfRange(0, 32); val authSecret = secret.copyOfRange(32, 64)
            val me = accounts.require()
            val id = ByteArray(16).also(SecureRandom()::nextBytes) // fresh per run: nodes collect a failed run's blob (D50)
            val blobKey = BlobMetaBuilder.blobKey(me.userId, id)
            withContext(Dispatchers.IO) {
                val gz = SnapshotCodec.gzip(SnapshotCodec.export(db, me, settings, clock.now()))
                BlobCipher.encrypt(gz.inputStream(), file, backupKey, blobKey)
            }
            val hashes = withContext(Dispatchers.IO) { BlobCipher.chunkHashes(file) }
            val meta = BlobMeta.newBuilder().setSize(file.length()).setChunkSize(BlobCipher.CHUNK)
                .addAllChunkSha256(hashes.map(::bs)).setPersistent(true).build()
            val metaRec = me.sign(RecordCodec.body(RecordType.BLOB_META, me.userId, meta.toByteArray(), id = id,
                createdMs = clock.now()))
            val status = api.blobCreate(metaRec)
            val missing = status.missingList.toSet()
            file.inputStream().buffered().use { s ->
                val buf = ByteArray(BlobCipher.CHUNK)
                for (i in 0 until status.chunks) {
                    val n = BlobCipher.readFully(s, buf)
                    if (i in missing) api.blobPut(blobKey, i, buf.copyOf(n))
                }
            }
            val version = settings.backupVersion() + 1
            val profile = next?.profile ?: settings.backupProfile()
            val salt = next?.salt ?: checkNotNull(settings.backupSalt())
            val bm = BackupMeta.newBuilder().setVersion(version).setSalt(bs(salt))
                .setKdfMKib(profile.mKib).setKdfT(profile.t).setKdfP(profile.p)
                .setAuthVerifier(bs(BackupKeys.Keys(backupKey, authSecret).verifier)).setBlobKey(bs(blobKey)).setSize(file.length()).build()
            api.backupPublish(me.sign(RecordCodec.body(RecordType.BACKUP_META, me.userId, bm.toByteArray(), createdMs = clock.now())))
            val newWrapped = next?.let { vault.wrap(secret) }
            db.tx { // the new keys (D168) and the version they were published with: all or nothing
                if (next != null) {
                    settings.setBackupSalt(next.salt)
                    settings.setBackupProfile(next.profile)
                    settings.setBackupSecret(checkNotNull(newWrapped))
                }
                settings.setBackupVersion(version)
                settings.setBackupLastMs(clock.now())
                settings.setBackupError(0)
            }
            OK
        } catch (e: CancellationException) {
            throw e
        } catch (e: RpcException) {
            val code = if (e.status == Status.STATUS_QUOTA) ERR_QUOTA else ERR_NETWORK
            settings.setBackupError(code); code
        } catch (e: IOException) {
            settings.setBackupError(ERR_NETWORK); ERR_NETWORK
        } finally {
            file.delete()
            running.value = false
        }
    }

    companion object {
        const val DAY_MS = 86_400_000L
        const val OK = 0; const val ERR_WEAK = 1; const val ERR_OFFLINE = 2; const val ERR_NETWORK = 3; const val ERR_QUOTA = 4; const val ERR_OFF = 5
        /** D168 [reprotect]: the password does not open the current backup / no room for the key derivation. */
        const val ERR_WRONG_PASSWORD = 6; const val ERR_MEMORY = 7
    }
}
