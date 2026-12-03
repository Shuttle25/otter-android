package app.ottermsg.core.data.sync

import app.ottermsg.core.data.Clock
import app.ottermsg.core.data.account.AccountRepository
import app.ottermsg.core.data.backup.BackupManager
import app.ottermsg.core.data.backup.InstallGuard
import app.ottermsg.core.data.media.MediaTransfers
import app.ottermsg.core.data.profile.ProfileRepository
import app.ottermsg.core.data.di.AllowPlaintext
import app.ottermsg.core.data.di.ApplicationScope
import app.ottermsg.core.data.directory.DirectorySync
import app.ottermsg.core.data.group.GroupRevocations
import app.ottermsg.core.data.invite.OnlineApi
import app.ottermsg.core.data.messaging.MailboxReceiver
import app.ottermsg.core.data.messaging.Outbox
import app.ottermsg.core.data.news.NewsRepository
import app.ottermsg.core.data.push.PushMonitor
import app.ottermsg.core.data.push.PushRegistrar
import app.ottermsg.core.data.settings.Settings
import app.ottermsg.core.data.signal.PrekeyRefill
import app.ottermsg.core.data.signal.SignedPrekeyRotation
import app.ottermsg.core.network.Candidate
import app.ottermsg.core.network.ConnectionManager
import app.ottermsg.core.network.ConnectionState
import app.ottermsg.core.network.NodeApi
import app.ottermsg.core.network.EndpointStats
import app.ottermsg.core.network.NetLog
import app.ottermsg.core.network.NodeSelector
import app.ottermsg.core.network.RpcException
import app.ottermsg.proto.v1.Status
import java.io.IOException
import app.ottermsg.proto.v1.Event
import app.ottermsg.proto.v1.ManifestResponse
import app.ottermsg.proto.v1.PrekeysLow
import app.ottermsg.proto.v1.RecordBatch
import app.ottermsg.proto.v1.RecordBody
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.logging.Level
import java.util.logging.Logger
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

/**
 * Keeps the account connected while started: login → directory sync → pending prekey refill → outbox,
 * while handling node events (envelopes, directory, prekeys_low, manifest, news) for the lifetime of each connection.
 */
@Singleton
class SyncEngine @Inject constructor(
    stats: EndpointStats,
    private val selector: NodeSelector,
    private val accounts: AccountRepository, private val settings: Settings, private val manifests: ManifestUpdater,
    private val directory: DirectorySync, private val receiver: MailboxReceiver, private val outbox: Outbox,
    private val prekeys: PrekeyRefill, private val profile: ProfileRepository, private val media: MediaTransfers,
    @ApplicationScope private val appScope: CoroutineScope, @param:AllowPlaintext private val allowPlaintext: Boolean,
    private val clock: Clock, private val guard: InstallGuard, private val backups: BackupManager,
    private val news: NewsRepository, private val groupRevocations: GroupRevocations,
    private val rotation: SignedPrekeyRotation,
    private val installed: app.ottermsg.core.data.news.InstalledVersion, private val identity: RuntimeClientIdentity,
    netLog: NetLog = NetLog.None,
    private val pushRegistrar: PushRegistrar = PushRegistrar(accounts, settings, clock),
    private val pushMonitor: PushMonitor = PushMonitor(settings, clock),
) : OnlineApi {
    private val manager = ConnectionManager(selector, ::candidates, stats, appScope, { api -> runSession(api, this) }, clock::now,
        netLog = netLog)
    val connection: StateFlow<ConnectionState> = manager.state

    private val leases = mutableSetOf<String>()
    /** Last login or `envelopes` event (BackgroundSync's idle clock). */
    @Volatile var lastActivityMs: Long = 0L; private set
    @Volatile private var sessionStartMs = 0L
    @Volatile private var sessionId = 0L

    /** Runs while at least one lease is held (D61): [FOREGROUND] (app visible) or [WAKE] (push / battery saver). */
    @Synchronized fun acquire(tag: String) { val idle = leases.isEmpty(); leases += tag; if (idle) start() }
    @Synchronized fun release(tag: String) {
        if (!leases.remove(tag) || leases.isNotEmpty()) return
        stop()
        appScope.launch { pushMonitor.onOffline() }
    }
    @Synchronized fun holds(tag: String) = tag in leases

    /** A push or the battery saver: give the last-good node a 2 s head start, then race (docs/05). */
    fun startWake() { manager.nextHeadStartMs = WAKE_HEAD_START_MS; acquire(WAKE) }

    suspend fun outboxHasDue(): Boolean = outbox.hasDue()

    private val _networkChanged = MutableStateFlow(false)
    /**
     * D139: a node sent a manifest validly signed by another network's key. In memory only (one hostile node must not
     * lock the app on every start); the app shows «Сеть изменилась» while true, and «Понятно» clears it until restart.
     */
    val networkChanged: StateFlow<Boolean> = _networkChanged
    fun dismissNetworkChanged() { networkChangedDismissed = true; _networkChanged.value = false }
    @Volatile private var networkChangedDismissed = false

    private fun foreignManifest() {
        log.warning("manifest of another network from this node")
        if (!networkChangedDismissed) _networkChanged.value = true
    }

    /** Set once another phone restored this account (D52): the engine never connects again. */
    @Volatile private var superseded = false
    /** Set once the account is verified as disabled by the network administrator (C2): never connects again. */
    @Volatile private var revoked = false
    /**
     * Manifest node ids (hex) whose endpoints answered REVOKED in this run of the app. One such node is not believed
     * (it could lie to silence a member) and is no longer raced; two of them, or our own network-signed REVOCATION,
     * mean the account was disabled.
     */
    private val revokedBy = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    fun start() { if (!superseded && !revoked) manager.start() }

    init { appScope.launch { if (settings.accountRevoked()) { revoked = true; stop() } } } // no connection at all after a restart
    /** After InstallGuard.reclaim: this install may connect again. */
    @Synchronized fun resume() { superseded = false; if (leases.isNotEmpty()) start() }
    fun stop() = manager.stop()
    fun retryNow() = manager.retryNow()
    /** Hook for tests; drops the connection and races all candidates again. */
    internal var reconnect: () -> Unit = manager::reconnect
    override fun current(): NodeApi? = (connection.value as? ConnectionState.Online)?.api

    private suspend fun candidates(): List<Candidate> {
        val all = manifests.candidates(allowPlaintext)
        val trusted = all.filterNot { it.nodeId.hex() in revokedBy }
        return trusted.ifEmpty { all }
    }

    /** Default network switched (Wi-Fi ↔ mobile): a live connection may be stale, a waiting one may work now. */
    fun onNetworkChanged() = manager.networkChanged()

    /** One connected session; [session] is cancelled by the ConnectionManager when the connection ends. */
    suspend fun runSession(api: NodeApi, session: CoroutineScope) {
        val me = accounts.require()
        if (settings.superseded()) { superseded = true; stop(); return }
        if (settings.accountRevoked()) { enterRevoked(); return }
        // Subscribe before login: the node pushes queued envelopes right after auth.login.
        session.launch(start = CoroutineStart.UNDISPATCHED) { api.events.collect { e -> onEvent(api, e) } }
        val login = try {
            api.login(me.userId, me.accountKey, installed.code(), identity.kind())
        } catch (e: RpcException) {
            if (e.status != Status.STATUS_REVOKED) throw e
            if (answeredRevoked(api)) return
            throw IOException("node answered REVOKED; not believed from one node: trying the others")
        }
        if (!guard.afterLogin(api, login)) {
            superseded = true
            stop() // this install was replaced by a restore on another phone; the UI shows it (settings.superseded)
            return
        }
        sessionStartMs = clock.now(); sessionId++; lastActivityMs = sessionStartMs
        session.launch {
            try { pushRegistrar.registerIfNeeded(api) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { log.log(Level.WARNING, "push token registration failed", e) } // retried next login
        }
        when (manifests.checkAfterLogin(api)) {
            ManifestUpdater.Result.STORED_NODE_REMOVED -> {
                reconnect() // this node is no longer part of the network
                return
            }
            ManifestUpdater.Result.STORED -> news.purgeRevoked() // a news key may have been revoked (D65)
            ManifestUpdater.Result.IGNORED -> {}
            ManifestUpdater.Result.FOREIGN -> foreignManifest()
        }
        recordNodeVersion(api, login.serverVersion)
        // any later request answered REVOKED (the node then closes the session)
        session.launch { api.awaitRevokedAnswer(); if (!answeredRevoked(api)) reconnect() }
        directory.sync(api)
        if (revokedByDirectory()) return
        handleRevocations()
        session.launch {
            try { news.sync(api) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { log.log(Level.WARNING, "news sync failed", e) } // again on the next login or `news` event
        }
        prekeys.refillIfPending(api)
        try { rotation.rotateIfDue(api) } // D163; a failed publish is tried again at the next sync
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { log.log(Level.WARNING, "signed prekey rotation failed", e) }
        session.launch { profile.run(api) }
        session.launch { media.run(api) }
        session.launch { outbox.run(api) }
        session.launch { backups.runIfDue(api) }
        session.launch { reprobeLoop(api) }
    }

    /**
     * D139: the version the node told us in its login answer, keyed by its manifest label (the connection state is
     * still Connecting here: the manager sets Online after this session's setup). Never ends the session.
     */
    private suspend fun recordNodeVersion(api: NodeApi, version: String) {
        if (version.isEmpty()) return // a node before 0.11.0
        try {
            val label = manifests.nodeLabel(api.endpointNodeId ?: api.hello().nodeId.toByteArray()) ?: return
            settings.setNodeVersion(label, version)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { log.log(Level.WARNING, "node version not recorded", e) }
    }

    /**
     * Every 30 min while online: probe the other candidates and move
     * when one is clearly faster (RTT < 70 % of ours) three times in a row.
     */
    private suspend fun reprobeLoop(api: NodeApi) {
        val policy = ReprobePolicy()
        val self = api.hello().nodeId.toByteArray()
        while (true) {
            delay(REPROBE_EVERY_MS)
            val t0 = clock.now()
            try { api.ping() } catch (e: CancellationException) { throw e } catch (e: Exception) { continue }
            val currentRtt = clock.now() - t0
            val others = candidates().filterNot { it.nodeId.contentEquals(self) }
            if (others.isEmpty()) continue
            val best = coroutineScope { selector.probe(others, this) }
            if (policy.observe(currentRtt, best)) reconnect()
        }
    }

    /**
     * [api]'s node answered REVOKED. Believed only from two different manifest nodes (by the endpoint's manifest node id,
     * not the id a node claims in its hello); a single one is treated as failed for this run of the app. True when
     * the account is now disabled (the engine was stopped).
     */
    private suspend fun answeredRevoked(api: NodeApi): Boolean {
        val node = (api.endpointNodeId ?: api.nodeId()).hex()
        revokedBy += node
        val listed = manifests.nodeIds().map { it.hex() }.toSet()
        val votes = revokedBy.count { it in listed }
        if (node !in listed || votes < minOf(2, listed.size)) {
            log.warning("node $node answered REVOKED; not believed without a second node or a signed revocation ($votes/${listed.size})")
            return false
        }
        log.warning("$votes manifest nodes answered REVOKED: this account was disabled")
        settings.setAccountRevoked(true)
        enterRevoked()
        return true
    }

    /** Our own network-signed REVOCATION came with the directory (DirectorySync sets the flag): stop. */
    private suspend fun revokedByDirectory(): Boolean {
        if (!settings.accountRevoked()) return false
        log.warning("own network-signed REVOCATION: this account was disabled")
        enterRevoked()
        return true
    }

    /** The account is disabled (verified, persisted): unsent messages fail, and the engine never connects again. */
    private suspend fun enterRevoked() {
        revoked = true
        appScope.launch { outbox.cancelAll() } // after stop() has ended the session's outbox worker
        stop()
    }

    /** D104: after a directory sync, groups stop encrypting to newly revoked members; a failure never ends the session. */
    private suspend fun handleRevocations() {
        try { groupRevocations.handle() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { log.log(Level.WARNING, "group revocations", e) }
    }

    private suspend fun onEvent(api: NodeApi, e: Event) {
        try {
            when (e.type) {
                "envelopes" -> {
                    lastActivityMs = clock.now()
                    val records = RecordBatch.parseFrom(e.body).recordsList
                    receiver.handle(api, records)
                    pushMonitor.onDelivered(records.map { RecordBody.parseFrom(it.body).createdMs }, sessionStartMs, sessionId)
                    lastActivityMs = clock.now()
                }
                "directory" -> { directory.sync(api); if (!revokedByDirectory()) handleRevocations() }
                "news" -> news.sync(api)
                "prekeys_low" -> prekeys.refill(api, PrekeysLow.parseFrom(e.body).ownerNode.toByteArray())
                "manifest" -> {
                    val raw = ManifestResponse.parseFrom(e.body).manifest.toByteArray()
                    when (manifests.offer(raw, api.hello().nodeId.toByteArray())) {
                        ManifestUpdater.Result.STORED_NODE_REMOVED -> { news.purgeRevoked(); reconnect() }
                        ManifestUpdater.Result.STORED -> news.purgeRevoked()
                        ManifestUpdater.Result.IGNORED -> {}
                        ManifestUpdater.Result.FOREIGN -> foreignManifest()
                    }
                }
            }
        } catch (x: CancellationException) {
            throw x
        } catch (x: Exception) {
            // Unacked envelopes are redelivered on the next connection; nothing is lost.
            log.log(Level.WARNING, "event ${e.type} failed", x)
        }
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    companion object {
        const val REPROBE_EVERY_MS = 30 * 60_000L
        const val FOREGROUND = "foreground"
        const val WAKE = "wake"
        const val WAKE_HEAD_START_MS = 2_000L
        private val log: Logger = Logger.getLogger("SyncEngine")
    }
}

/** Switch nodes only when another one is clearly faster in [needed] consecutive probes. */
class ReprobePolicy(private val ratio: Double = 0.7, private val needed: Int = 3) {
    private var streak = 0
    fun observe(currentRttMs: Long, bestOtherRttMs: Long?): Boolean {
        streak = if (bestOtherRttMs != null && bestOtherRttMs < currentRttMs * ratio) streak + 1 else 0
        return (streak >= needed).also { if (it) streak = 0 }
    }
}
