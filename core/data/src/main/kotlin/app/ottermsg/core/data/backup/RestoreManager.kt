package app.ottermsg.core.data.backup

import app.ottermsg.core.database.tx
import app.ottermsg.core.crypto.BackupKeys
import app.ottermsg.core.crypto.Bip39
import app.ottermsg.core.crypto.BlobCipher
import app.ottermsg.core.crypto.Ids
import app.ottermsg.core.crypto.InviteLink
import app.ottermsg.core.crypto.ManifestVerifier
import app.ottermsg.core.crypto.RecordCodec
import app.ottermsg.core.crypto.SeedKeys
import app.ottermsg.core.crypto.SigContext
import app.ottermsg.core.data.Clock
import app.ottermsg.core.data.account.AccountRepository
import app.ottermsg.core.data.account.SeedVault
import app.ottermsg.core.data.bs
import app.ottermsg.core.data.di.AllowPlaintext
import app.ottermsg.core.data.directory.DirectorySync
import app.ottermsg.core.data.registration.NodeConnector
import app.ottermsg.core.data.settings.Settings
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.AccountEntity
import app.ottermsg.core.database.entity.ManifestEntity
import app.ottermsg.core.network.Endpoints
import app.ottermsg.core.network.NodeApi
import app.ottermsg.core.network.RpcException
import app.ottermsg.proto.v1.BackupAuthResponse
import app.ottermsg.proto.v1.BackupMeta
import app.ottermsg.proto.v1.BackupSnapshot
import app.ottermsg.proto.v1.BlobMeta
import app.ottermsg.proto.v1.Manifest
import app.ottermsg.proto.v1.Record
import app.ottermsg.proto.v1.RecordBody
import app.ottermsg.proto.v1.RecordType
import app.ottermsg.proto.v1.Status
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

sealed class RestoreError : Exception() {
    data object BadLink : RestoreError() { private fun readResolve(): Any = BadLink }
    data object BadWords : RestoreError() { private fun readResolve(): Any = BadWords }
    data object WrongPassword : RestoreError() { private fun readResolve(): Any = WrongPassword }
    data object TooManyAttempts : RestoreError() { private fun readResolve(): Any = TooManyAttempts }
    data object NotReplicated : RestoreError() { private fun readResolve(): Any = NotReplicated }
    data object UnknownAccount : RestoreError() { private fun readResolve(): Any = UnknownAccount }
    data object Corrupt : RestoreError() { private fun readResolve(): Any = Corrupt }
    data object Network : RestoreError() { private fun readResolve(): Any = Network }
    /** D168: no room for the key derivation (P2 needs 128 MiB). */
    data object Memory : RestoreError() { private fun readResolve(): Any = Memory }
}

/** Seam for the onboarding ViewModel tests. */
interface Restorer {
    suspend fun withPassword(link: String, username: String, password: String): Result<Unit>
    suspend fun withWords(link: String, words: List<String>): Result<Unit>
    /** After a words restore: add the history from the backup (same password check as a full restore). */
    suspend fun addHistory(password: String): Result<Unit>
}

/**
 * Restores an account on a fresh install (D54/D55). The network comes from any family invite link (only its signed
 * manifest is used; the invite is not consumed). Sessions are re-established after the first login (InstallGuard).
 */
@Singleton
class RestoreManager @Inject constructor(
    private val db: OtterDatabase, private val connector: NodeConnector, private val vault: SeedVault,
    private val accounts: AccountRepository, private val settings: Settings, private val clock: Clock,
    @param:AllowPlaintext private val allowPlaintext: Boolean,
    private val fileCheck: app.ottermsg.core.data.media.FileShareCheck,
    private val installed: app.ottermsg.core.data.news.InstalledVersion, private val identity: app.ottermsg.core.data.sync.RuntimeClientIdentity,
) : Restorer {
    /** Key derivation; tests swap in cheap parameters (the profile's numbers are ignored then). */
    internal var derive: (String, ByteArray, BackupKeys.Profile) -> BackupKeys.Keys = { pw, salt, p -> BackupKeys.derive(pw, salt, p) }

    private class Network(val manifest: Manifest, val raw: ByteArray, val networkPub: ByteArray) {
        /** Records are checked under the link's manifest (D109); a v2 record of this network always passes. */
        val ctx get() = SigContext.of(networkPub, manifest)
    }

    private fun network(link: String): Network {
        val b = try { InviteLink.decode(link) } catch (e: IllegalArgumentException) { throw RestoreError.BadLink }
        val pub = b.networkPub.toByteArray()
        val m = try { ManifestVerifier.verify(b.manifest.toByteArray(), pub, 0, 0) } catch (e: Exception) { throw RestoreError.BadLink }
        return Network(m, b.manifest.toByteArray(), pub)
    }

    private suspend fun <T> guarded(block: suspend () -> T): Result<T> = try { Result.success(block()) }
        catch (e: CancellationException) { throw e }
        catch (e: RestoreError) { Result.failure(e) }
        catch (e: RpcException) { Result.failure(map(e)) }
        catch (e: IOException) { Result.failure(RestoreError.Network) }

    private fun map(e: RpcException): RestoreError = when {
        e.status == Status.STATUS_UNAUTHORIZED -> RestoreError.WrongPassword
        e.status == Status.STATUS_RETRY_LATER && "too many" in e.message.orEmpty() -> RestoreError.TooManyAttempts
        e.status == Status.STATUS_RETRY_LATER -> RestoreError.NotReplicated
        else -> RestoreError.Network // also UNAVAILABLE: a node that keeps no backups (D113) or has them off
    }

    /**
     * Password restore and «Добавить историю» (D113/D114): nodes that keep backups, directly or through a no_backups
     * node's tunnel (TLS pinned to the node that keeps them). A direct connection abroad that freezes from inside a
     * censored network (D132) or a node answering UNAVAILABLE is retried once over the tunnels only. Wrong passwords and
     * bad backups end here at once (no second try costs another attempt).
     */
    private suspend fun <T> withBackupNode(m: Manifest, block: suspend (NodeApi) -> T): T {
        val all = Endpoints.restoreCandidates(m, allowPlaintext)
        val tunnels = all.filter { it.via != null }
        return try { connector.withNode(all, block) } catch (e: Exception) {
            val retry = e is IOException || e is RpcException && e.status == Status.STATUS_UNAVAILABLE
            if (!retry || tunnels.isEmpty()) throw e
            connector.withNode(tunnels, block)
        }
    }

    override suspend fun withPassword(link: String, username: String, password: String): Result<Unit> = guarded {
        check(accounts.account.value == null) { "an account is already installed" }
        val net = network(link)
        val d = withBackupNode(net.manifest) { api ->
            val name = username.trim().lowercase()
            val auth = api.backupAuth(name)
            if (auth.candidatesCount == 0) download(api, name, password, auth, net.ctx)
            else tryCandidates(api, candidatesFor(name, auth.candidatesList), password, net.ctx) // D103: a clashed name
        }
        install(net, d.snapshot, d)
    }

    /**
     * Each candidate with the same password, in the node's order; the first that decrypts wins (the others fail their
     * own verifier). Every wrong one counts as a failed attempt on the node, so the loop stops at the first success.
     */
    private suspend fun tryCandidates(api: NodeApi, names: List<String>, password: String, ctx: SigContext): Downloaded {
        for (n in names) {
            try { return download(api, n, password, api.backupAuth(n), ctx) }
            catch (e: RpcException) { if (e.status != Status.STATUS_UNAUTHORIZED) throw e }
        }
        throw RestoreError.WrongPassword
    }

    private class Downloaded(val snapshot: BackupSnapshot, val keys: BackupKeys.Keys, val meta: BackupMeta, val profile: BackupKeys.Profile)

    /**
     * Fetches, verifies and decrypts the backup over one connection (the fetch grant is per connection, D51). [auth] is
     * the node's backup.auth answer for [username]; a candidate must not be ambiguous itself. [ctx]: the network's
     * record signature context (D109).
     */
    private suspend fun download(api: NodeApi, username: String, password: String, auth: BackupAuthResponse, ctx: SigContext): Downloaded {
        if (auth.candidatesCount > 0) throw RestoreError.WrongPassword
        // C1: the node's numbers only select one of our profiles; anything else ends here, before the password is used
        val profile = BackupKeys.Profile.match(auth.kdfMKib, auth.kdfT, auth.kdfP, auth.salt.size()) ?: throw RestoreError.Corrupt
        val keys = withContext(Dispatchers.Default) {
            try { derive(password, auth.salt.toByteArray(), profile) } catch (e: OutOfMemoryError) { throw RestoreError.Memory }
        }
        val res = api.backupFetch(username, keys.authSecret)
        val metaBody = RecordBody.parseFrom(res.backupMeta.body)
        val meta = BackupMeta.parseFrom(metaBody.payload)
        val blobBody = RecordBody.parseFrom(res.blobMeta.body)
        val blob = BlobMeta.parseFrom(blobBody.payload)
        // the blob meta must be the one the backup meta names, and no bigger than a blob can be (D44)
        if (!(blobBody.author.toByteArray() + blobBody.id.toByteArray()).contentEquals(meta.blobKey.toByteArray()) ||
            blob.chunkSha256Count > MAX_CHUNKS) throw RestoreError.Corrupt
        val tmp = File.createTempFile("restore", ".otb")
        try {
            tmp.outputStream().buffered().use { out ->
                for (i in 0 until blob.chunkSha256Count) {
                    val data = api.blobGet(meta.blobKey.toByteArray(), i)
                    if (!MessageDigest.getInstance("SHA-256").digest(data).contentEquals(blob.getChunkSha256(i).toByteArray())) throw RestoreError.Corrupt
                    out.write(data)
                }
            }
            val snapshot = withContext(Dispatchers.IO) {
                try {
                    BlobCipher.decrypt(tmp, keys.backupKey, meta.blobKey.toByteArray()).use { SnapshotCodec.gunzip(it) }
                } catch (e: IOException) { throw RestoreError.Corrupt } catch (e: GeneralSecurityException) { throw RestoreError.Corrupt }
            }
            // C13: both records signed by the account in the snapshot; the signed meta names our salt and profile
            val account = SeedKeys.accountKeyPair(snapshot.seed.toByteArray())
            val author = Ids.id16(account.publicKey)
            if (snapshot.format != SnapshotCodec.FORMAT ||
                !signedBy(res.backupMeta, metaBody, RecordType.BACKUP_META, account.publicKey, author, ctx) ||
                !signedBy(res.blobMeta, blobBody, RecordType.BLOB_META, account.publicKey, author, ctx) ||
                meta.salt != auth.salt ||
                BackupKeys.Profile.match(meta.kdfMKib, meta.kdfT, meta.kdfP, meta.salt.size()) != profile) throw RestoreError.Corrupt
            return Downloaded(snapshot, keys, meta, profile)
        } finally { tmp.delete() }
    }

    private fun signedBy(rec: Record, body: RecordBody, type: RecordType, pub: ByteArray, author: ByteArray, ctx: SigContext) =
        body.type == type && body.author.toByteArray().contentEquals(author) && RecordCodec.verify(rec, pub, ctx)

    override suspend fun withWords(link: String, words: List<String>): Result<Unit> = guarded {
        check(accounts.account.value == null) { "an account is already installed" }
        val net = network(link)
        val seed = try { Bip39.toEntropy(words.map { it.trim().lowercase() }.filter { it.isNotEmpty() }) }
            catch (e: IllegalArgumentException) { throw RestoreError.BadWords }
        val account = SeedKeys.accountKeyPair(seed)
        val userId = Ids.id16(account.publicKey)
        val entry = connector.withNode(Endpoints.candidates(net.manifest, allowPlaintext)) { api ->
            try { api.login(userId, account, installed.code(), identity.kind()) } catch (e: RpcException) {
                if (e.status == Status.STATUS_UNAUTHORIZED || e.status == Status.STATUS_RETRY_LATER) throw RestoreError.UnknownAccount
                throw e
            }
            // C18: only entries that verify like in sync and belong to the key from the words; the newest wins
            api.directory().mapNotNull { DirectorySync.verifyEntry(it, net.ctx) }
                .filter { it.userId.toByteArray().contentEquals(userId) && it.accountPub.toByteArray().contentEquals(account.publicKey) }
                .maxByOrNull { it.version }
        } ?: throw RestoreError.UnknownAccount
        val snapshot = BackupSnapshot.newBuilder().setFormat(SnapshotCodec.FORMAT).setSeed(bs(seed)).setUsername(entry.username)
            .setDisplayName(entry.displayName).setRegisteredMs(entry.registeredMs).setEntryVersion(entry.version.toInt())
            .setPhotoAutoDownload(Settings.AUTO_WIFI).build()
        install(net, snapshot, null)
    }

    override suspend fun addHistory(password: String): Result<Unit> = guarded {
        val me = accounts.require()
        val networkPub = settings.networkPub()
        val m = ManifestVerifier.verify(checkNotNull(db.manifestDao().latest()) { "no manifest" }.raw, networkPub, 0, 0)
        // D103: always the tagged name, never ambiguous (a plain name that ever clashed is CONFLICT)
        val tagged = me.username.substringBefore('#') + "#" + tag(me.userId)
        val d = withBackupNode(m) { api ->
            download(api, tagged, password, api.backupAuth(tagged), SigContext.of(networkPub, m))
        }
        if (!d.snapshot.seed.toByteArray().contentEquals(me.seed)) throw RestoreError.Corrupt
        SnapshotCodec.import(d.snapshot, db, settings, fileCheck)
        keepBackupOn(d)
    }

    /**
     * The restored phone keeps backing up with the same password. Versions continue from max(restored, now): a node
     * that served an older backup must not make this phone's next backups lose to a newer one (D87).
     */
    private suspend fun keepBackupOn(d: Downloaded) {
        settings.setBackupSalt(d.meta.salt.toByteArray())
        settings.setBackupProfile(d.profile)
        settings.setBackupSecret(vault.wrap(d.keys.backupKey + d.keys.authSecret))
        settings.setBackupVersion(maxOf(d.meta.version, clock.now()))
        settings.setBackupLastMs(0) // back up from this phone at the first session
    }

    private suspend fun install(net: Network, s: BackupSnapshot, d: Downloaded?) {
        val seed = s.seed.toByteArray()
        val userId = Ids.id16(SeedKeys.accountKeyPair(seed).publicKey)
        val now = clock.now()
        db.tx {
            db.accountDao().insert(AccountEntity(userId, s.username, s.displayName, vault.wrap(seed), s.registeredMs))
            settings.setRegistrationId(SecureRandom().nextInt(16380) + 1) // a new install (D52)
            settings.setInstalledMs(now)
            settings.setRestorePending(true)
            settings.setNetworkPub(net.networkPub)
            db.manifestDao().insert(ManifestEntity(net.manifest.version, net.raw, receivedMs = now))
            SnapshotCodec.import(s, db, settings, fileCheck)
            if (d != null) keepBackupOn(d)
        }
        accounts.load()
    }

    companion object {
        /** 100 MiB in 256 KiB chunks (D44). */
        const val MAX_CHUNKS = 400
        /** A node cannot make the phone run the key derivation (and spend failed attempts) more often than this (D103). */
        const val MAX_CANDIDATES = 4

        private fun tag(userId: ByteArray) = userId.copyOf(4).joinToString("") { "%02x".format(it) }
        private val TAGGED = Regex("[0-9a-f]{8}")

        /** The node's candidates that are the typed name with a tag (anything else is not ours to try), at most four. */
        internal fun candidatesFor(name: String, listed: List<String>): List<String> =
            listed.filter { it.startsWith("$name#") && TAGGED.matches(it.substring(name.length + 1)) }.distinct().take(MAX_CANDIDATES)
    }
}
