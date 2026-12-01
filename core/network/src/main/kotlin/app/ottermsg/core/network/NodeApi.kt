package app.ottermsg.core.network

import app.ottermsg.core.crypto.AuthMessage
import app.ottermsg.core.crypto.Ed25519
import app.ottermsg.proto.v1.ApkChunk
import app.ottermsg.proto.v1.ApkGetRequest
import app.ottermsg.proto.v1.BackupAuthRequest
import app.ottermsg.proto.v1.BackupAuthResponse
import app.ottermsg.proto.v1.BackupFetchRequest
import app.ottermsg.proto.v1.BackupFetchResponse
import app.ottermsg.proto.v1.BlobChunk
import app.ottermsg.proto.v1.BlobGetRequest
import app.ottermsg.proto.v1.BlobPutRequest
import app.ottermsg.proto.v1.ClientKind
import app.ottermsg.proto.v1.BlobStatus
import app.ottermsg.proto.v1.DirectoryGetRequest
import app.ottermsg.proto.v1.DirectoryLookupRequest
import app.ottermsg.proto.v1.Empty
import app.ottermsg.proto.v1.Event
import app.ottermsg.proto.v1.Hello
import app.ottermsg.proto.v1.LoginRequest
import app.ottermsg.proto.v1.LoginResponse
import app.ottermsg.proto.v1.ManifestResponse
import app.ottermsg.proto.v1.PreKeyBundle
import app.ottermsg.proto.v1.PreKeyFetchRequest
import app.ottermsg.proto.v1.PushStatus
import app.ottermsg.proto.v1.PushStatusRequest
import app.ottermsg.proto.v1.Record
import app.ottermsg.proto.v1.RecordBatch
import app.ottermsg.proto.v1.RecordRequest
import app.ottermsg.proto.v1.RegisterRequest
import app.ottermsg.proto.v1.Status
import app.ottermsg.proto.v1.TileRequest
import app.ottermsg.proto.v1.TileResponse
import app.ottermsg.proto.v1.TurnCredentials
import com.google.protobuf.ByteString
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow

/** The node's client API (docs/02 §4). Faked in core:data tests. */
interface NodeApi {
    val events: Flow<Event>
    /** This connection's hello: node id (owner of one-time prekeys we upload here), manifest version. */
    suspend fun hello(): Hello
    suspend fun nodeId(): ByteArray = hello().nodeId.toByteArray()
    suspend fun register(req: RegisterRequest)
    /** auth.login (D165: with the app's versionCode and client kind; 0 = unknown); the answer names the newest install the node knows (D52). */
    suspend fun login(userId: ByteArray, account: Ed25519.KeyPair, appVersion: Int = 0, client: ClientKind = ClientKind.PHONE): LoginResponse
    suspend fun manifest(): Record
    /** directory.sync: on a node from 0.11.0 the caller's visible set (D135), on an older one every entry. */
    suspend fun directory(): List<Record>
    /** M9.5 (D135): the caller's visible set plus invite ancestry; an old node's full `directory.sync` is the fallback. */
    suspend fun directoryList(): List<Record> = directory()
    /** M9.5 (D137): entries for known ids (any count, sent in parts of 256) plus their invite ancestry. */
    suspend fun directoryGet(ids: List<ByteArray>): List<Record> = if (ids.isEmpty()) emptyList() else directory()
    /** M9.5 (D137): one exact username plus ancestry; null = not found. [LookupLimitException], [OldNodeException]. */
    suspend fun directoryLookup(username: String): List<Record>? = throw OldNodeException()
    /**
     * M11 (D141): one map piece from this node's tile cache; null = no such piece or the node serves no map.
     * [TileBusyException] (quota or node busy), [OldNodeException].
     */
    suspend fun tile(z: Int, x: Int, y: Int): ByteArray? = throw OldNodeException()
    suspend fun uploadPrekeys(record: Record)
    suspend fun fetchPrekeys(userId: ByteArray, device: Int = 1): PreKeyBundle
    suspend fun send(envelope: Record)
    suspend fun ack(ack: Record)
    suspend fun createInvite(invite: Record)
    /** Publishes a newer version of our own DIRECTORY_ENTRY (profile edit). */
    suspend fun updateDirectory(entry: Record)
    /** Announces a blob (signed BLOB_META); returns the chunk count and the indexes the node still needs. */
    suspend fun blobCreate(meta: Record): BlobStatus
    suspend fun blobPut(key: ByteArray, index: Int, data: ByteArray)
    suspend fun blobGet(key: ByteArray, index: Int): ByteArray
    /** BLOB_FETCHED after a verified download, so nodes can delete the blob (D45). */
    suspend fun blobAck(record: Record)
    suspend fun ping()
    /** Public: salt and KDF params for a username (fake but stable when there is no backup, D51). */
    suspend fun backupAuth(username: String): BackupAuthResponse
    /** Public: on success this connection may blob.get the backup blob (D51). */
    suspend fun backupFetch(username: String, authSecret: ByteArray): BackupFetchResponse
    suspend fun backupPublish(meta: Record)
    /** PUSH_TOKEN record (D60). Default: no push support (fakes). */
    suspend fun registerPush(record: Record) {}
    /** install.publish (C14): this phone's account-signed INSTALL. Old nodes answer INVALID ("unknown method"). */
    suspend fun publishInstall(record: Record) { throw RpcException(Status.STATUS_INVALID, "install.publish") }
    /** Every announcement and deletion the node holds, oldest first (D67). Default: none (fakes). */
    suspend fun newsList(): List<Record> = emptyList()
    /** One 1 MiB chunk of an APK stored on the node (D68). */
    suspend fun apkGet(sha256: ByteArray, index: Int): ApkChunk = throw UnsupportedOperationException()
    /** TURN credentials for this node's relay (D77). Old nodes: STATUS_INVALID; TURN off: STATUS_UNAVAILABLE. */
    suspend fun turnCredentials(): TurnCredentials = throw RpcException(Status.STATUS_UNAVAILABLE, "turn.credentials")
    /** Can the user's phone be woken by push? (D61/D79) Defaults to true so callers never block on it. */
    suspend fun pushStatus(userId: ByteArray): Boolean = true
    /**
     * The manifest node id of the endpoint this connection was opened to (null for fakes): unlike the hello's node id,
     * a node cannot claim another node's id with it.
     */
    val endpointNodeId: ByteArray? get() = null
    /** Returns once this connection answered a request with STATUS_REVOKED; never for fakes without a connection. */
    suspend fun awaitRevokedAnswer() { awaitCancellation() }
}

/** The node runs a release without this method (M9.5 rollout: nodes first, then the app). */
class OldNodeException : Exception("node too old")

/** directory.lookup refused: 30 an hour / 200 a day (D137). */
class LookupLimitException : Exception("lookup limit")

/** tiles.get refused for now: 600 a minute, or the node / this session's tile slots are busy (M11). */
class TileBusyException : Exception("map pieces: try later")

/** The answer of a node that does not know the method (gateway: STATUS_INVALID `unknown method "x"`). */
internal fun RpcException.isUnknownMethod() = status == Status.STATUS_INVALID && message.orEmpty().contains("unknown method")

/** directory.get takes at most this many ids per request (D137). */
const val DIRECTORY_GET_MAX = 256

class RemoteNodeApi(
    private val rpc: RpcClient, private val clock: () -> Long = System::currentTimeMillis,
    override val endpointNodeId: ByteArray? = null,
) : NodeApi {
    override val events: Flow<Event> = rpc.events
    override suspend fun hello(): Hello = rpc.hello.await()
    override suspend fun awaitRevokedAnswer() = rpc.revoked.await()
    private fun req(r: Record) = RecordRequest.newBuilder().setRecord(r).build()

    override suspend fun register(req: RegisterRequest) { rpc.call("register", req) }

    override suspend fun login(userId: ByteArray, account: Ed25519.KeyPair, appVersion: Int, client: ClientKind): LoginResponse {
        val h = rpc.hello.await()
        val ts = clock()
        val sig = account.sign(AuthMessage.build(h.nodeId.toByteArray(), h.nonce.toByteArray(), ts))
        // an older node answers with an empty body: parses as zeros
        return LoginResponse.parseFrom(rpc.call("auth.login", LoginRequest.newBuilder().setUserId(ByteString.copyFrom(userId))
            .setDeviceId(1).setTsMs(ts).setSignature(ByteString.copyFrom(sig))
            .setAppVersion(appVersion).setClient(client).build())) // D165: the node may gate or count by it
    }

    override suspend fun manifest(): Record = ManifestResponse.parseFrom(rpc.call("manifest.get", Empty.getDefaultInstance())).manifest
    override suspend fun directory(): List<Record> = RecordBatch.parseFrom(rpc.call("directory.sync", Empty.getDefaultInstance())).recordsList

    /** The node answered "unknown method" to directory.list/get: it is older than 0.11.0; use directory.sync from now on. */
    @Volatile private var legacyDirectory = false

    override suspend fun directoryList(): List<Record> {
        if (!legacyDirectory) try {
            return RecordBatch.parseFrom(rpc.call("directory.list", Empty.getDefaultInstance())).recordsList
        } catch (e: RpcException) {
            if (!e.isUnknownMethod()) throw e
            legacyDirectory = true
        }
        return directory()
    }

    override suspend fun directoryGet(ids: List<ByteArray>): List<Record> {
        if (ids.isEmpty()) return emptyList()
        if (!legacyDirectory) try {
            return ids.chunked(DIRECTORY_GET_MAX).flatMap { part ->
                RecordBatch.parseFrom(rpc.call("directory.get", DirectoryGetRequest.newBuilder()
                    .addAllUserIds(part.map { ByteString.copyFrom(it) }).build())).recordsList
            }
        } catch (e: RpcException) {
            if (!e.isUnknownMethod()) throw e
            legacyDirectory = true
        }
        return directory()
    }

    override suspend fun directoryLookup(username: String): List<Record>? = try {
        RecordBatch.parseFrom(rpc.call("directory.lookup", DirectoryLookupRequest.newBuilder().setUsername(username).build())).recordsList
    } catch (e: RpcException) {
        when {
            e.status == Status.STATUS_NOT_FOUND -> null
            e.status == Status.STATUS_QUOTA -> throw LookupLimitException()
            e.isUnknownMethod() -> throw OldNodeException()
            else -> throw e
        }
    }
    override suspend fun tile(z: Int, x: Int, y: Int): ByteArray? = try {
        TileResponse.parseFrom(rpc.call("tiles.get", TileRequest.newBuilder().setZ(z).setX(x).setY(y).build())).data.toByteArray()
    } catch (e: RpcException) {
        when {
            e.status == Status.STATUS_NOT_FOUND || e.status == Status.STATUS_UNAVAILABLE -> null
            e.status == Status.STATUS_QUOTA || e.status == Status.STATUS_RETRY_LATER -> throw TileBusyException()
            e.isUnknownMethod() -> throw OldNodeException()
            else -> throw e
        }
    }
    override suspend fun uploadPrekeys(record: Record) { rpc.call("prekeys.upload", req(record)) }
    override suspend fun fetchPrekeys(userId: ByteArray, device: Int): PreKeyBundle =
        PreKeyBundle.parseFrom(rpc.call("prekeys.fetch", PreKeyFetchRequest.newBuilder().setUserId(ByteString.copyFrom(userId)).setDeviceId(device).build()))
    override suspend fun send(envelope: Record) { rpc.call("msg.send", req(envelope)) }
    override suspend fun ack(ack: Record) { rpc.call("msg.ack", req(ack)) }
    override suspend fun createInvite(invite: Record) { rpc.call("invite.create", req(invite)) }
    override suspend fun updateDirectory(entry: Record) { rpc.call("directory.update", req(entry)) }
    override suspend fun blobCreate(meta: Record): BlobStatus = BlobStatus.parseFrom(rpc.call("blob.create", req(meta)))
    override suspend fun blobPut(key: ByteArray, index: Int, data: ByteArray) {
        rpc.call("blob.put", BlobPutRequest.newBuilder().setBlobKey(ByteString.copyFrom(key)).setIndex(index)
            .setData(ByteString.copyFrom(data)).build())
    }
    override suspend fun blobGet(key: ByteArray, index: Int): ByteArray {
        val data = BlobChunk.parseFrom(rpc.call("blob.get", BlobGetRequest.newBuilder().setBlobKey(ByteString.copyFrom(key)).setIndex(index).build())).data
        if (data.size() > ReceiveLimits.BLOB_CHUNK) throw rpc.abort(OversizeFrame("blob chunk", data.size().toLong(), ReceiveLimits.BLOB_CHUNK.toLong()))
        return data.toByteArray()
    }
    override suspend fun blobAck(record: Record) { rpc.call("blob.ack", req(record)) }
    override suspend fun ping() { rpc.call("ping", Empty.getDefaultInstance()) }
    override suspend fun backupAuth(username: String): BackupAuthResponse =
        BackupAuthResponse.parseFrom(rpc.call("backup.auth", BackupAuthRequest.newBuilder().setUsername(username).build()))
    override suspend fun backupFetch(username: String, authSecret: ByteArray): BackupFetchResponse =
        BackupFetchResponse.parseFrom(rpc.call("backup.fetch", BackupFetchRequest.newBuilder().setUsername(username)
            .setAuthSecret(ByteString.copyFrom(authSecret)).build()))
    override suspend fun backupPublish(meta: Record) { rpc.call("backup.publish", req(meta)) }
    override suspend fun registerPush(record: Record) { rpc.call("push.register", req(record)) }
    override suspend fun publishInstall(record: Record) { rpc.call("install.publish", req(record)) }
    override suspend fun newsList(): List<Record> =
        RecordBatch.parseFrom(rpc.call("news.list", Empty.getDefaultInstance())).recordsList
    override suspend fun apkGet(sha256: ByteArray, index: Int): ApkChunk {
        val c = ApkChunk.parseFrom(rpc.call("apk.get", ApkGetRequest.newBuilder().setSha256(ByteString.copyFrom(sha256)).setIndex(index).build()))
        if (c.data.size() > ReceiveLimits.APK_CHUNK) throw rpc.abort(OversizeFrame("apk chunk", c.data.size().toLong(), ReceiveLimits.APK_CHUNK.toLong()))
        return c
    }
    override suspend fun turnCredentials(): TurnCredentials =
        TurnCredentials.parseFrom(rpc.call("turn.credentials", Empty.getDefaultInstance()))
    override suspend fun pushStatus(userId: ByteArray): Boolean =
        PushStatus.parseFrom(rpc.call("push.status", PushStatusRequest.newBuilder().setUserId(ByteString.copyFrom(userId)).build())).hasPush
}
