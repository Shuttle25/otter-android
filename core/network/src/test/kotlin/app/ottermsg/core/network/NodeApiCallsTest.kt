package app.ottermsg.core.network

import app.ottermsg.proto.v1.ApkChunk
import app.ottermsg.proto.v1.BlobChunk
import app.ottermsg.proto.v1.PushStatus
import app.ottermsg.proto.v1.PushStatusRequest
import app.ottermsg.proto.v1.Status
import app.ottermsg.proto.v1.TileRequest
import app.ottermsg.proto.v1.TileResponse
import app.ottermsg.proto.v1.TurnCredentials
import com.google.protobuf.ByteString
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeApiCallsTest {
    @Test fun loginSendsVersionAndClient() = runTest {
        var sent: app.ottermsg.proto.v1.LoginRequest? = null
        val t = FakeTransport { r ->
            if (r.method == "auth.login") sent = app.ottermsg.proto.v1.LoginRequest.parseFrom(r.body)
            ok(app.ottermsg.proto.v1.LoginResponse.getDefaultInstance().toByteString())
        }
        val api = RemoteNodeApi(RpcClient(t.connect(cand("x")), backgroundScope))
        val account = app.ottermsg.core.crypto.Ed25519.keyPairFromSeed(ByteArray(32) { 5 })
        api.login(ByteArray(16), account, 24, app.ottermsg.proto.v1.ClientKind.PHONE)
        assertEquals(24, sent!!.appVersion)
        assertEquals(app.ottermsg.proto.v1.ClientKind.PHONE, sent!!.client)
        api.login(ByteArray(16), account, 7, app.ottermsg.proto.v1.ClientKind.DESKTOP)
        assertEquals(7, sent!!.appVersion)
        assertEquals(app.ottermsg.proto.v1.ClientKind.DESKTOP, sent!!.client)
    }

    @Test fun turnCredentialsAndPushStatus() = runTest {
        val bodies = mutableMapOf<String, ByteString>()
        val t = FakeTransport { r ->
            bodies[r.method] = r.body
            when (r.method) {
                "turn.credentials" -> ok(TurnCredentials.newBuilder().setUsername("1:ab").setPassword("p").setTtlS(43200)
                    .addUrls("turn:203.0.113.7:3478?transport=udp").build().toByteString())
                "push.status" -> ok(PushStatus.newBuilder().setHasPush(false).build().toByteString())
                else -> err(Status.STATUS_INVALID, "unknown method")
            }
        }
        val api = RemoteNodeApi(RpcClient(t.connect(cand("x")), backgroundScope))
        val creds = api.turnCredentials()
        assertEquals("1:ab", creds.username)
        assertEquals(listOf("turn:203.0.113.7:3478?transport=udp"), creds.urlsList)
        assertFalse(api.pushStatus(ByteArray(16)))
        assertEquals(PushStatusRequest.newBuilder().setUserId(ByteString.copyFrom(ByteArray(16))).build().toByteString(),
            bodies["push.status"])
    }

    private suspend fun tileApi(scope: kotlinx.coroutines.CoroutineScope, answer: (TileRequest) -> app.ottermsg.proto.v1.Response) =
        RemoteNodeApi(RpcClient(FakeTransport { r ->
            if (r.method == "tiles.get") answer(TileRequest.parseFrom(r.body)) else err(Status.STATUS_INVALID, "unknown method \"${r.method}\"")
        }.connect(cand("x")), scope))

    @Test fun tileReturnsTheBytes() = runTest {
        var asked: TileRequest? = null
        val api = tileApi(backgroundScope) { asked = it; ok(TileResponse.newBuilder().setData(ByteString.copyFrom(byteArrayOf(1, 2, 3))).build().toByteString()) }
        assertArrayEquals(byteArrayOf(1, 2, 3), api.tile(14, 9372, 5136))
        assertEquals(TileRequest.newBuilder().setZ(14).setX(9372).setY(5136).build(), asked)
    }

    @Test fun tileStatusMapping() = runTest {
        for (s in listOf(Status.STATUS_NOT_FOUND, Status.STATUS_UNAVAILABLE))
            assertNull(tileApi(backgroundScope) { err(s, "no") }.tile(1, 0, 0))
        for (s in listOf(Status.STATUS_QUOTA, Status.STATUS_RETRY_LATER))
            assertTrue(runCatching { tileApi(backgroundScope) { err(s, "busy") }.tile(1, 0, 0) }.exceptionOrNull() is TileBusyException)
        assertTrue(runCatching { tileApi(backgroundScope) { err(Status.STATUS_INVALID, "unknown method \"tiles.get\"") }.tile(1, 0, 0) }
            .exceptionOrNull() is OldNodeException)
        val other = runCatching { tileApi(backgroundScope) { err(Status.STATUS_INVALID, "bad tile") }.tile(1, 0, 0) }.exceptionOrNull()
        assertTrue(other is RpcException && other.status == Status.STATUS_INVALID)
    }

    private suspend fun apiAnswering(method: String, body: ByteString, scope: kotlinx.coroutines.CoroutineScope):
        Pair<RemoteNodeApi, FakeTransport.FakeConnection> {
        val conn = FakeTransport { r -> if (r.method == method) ok(body) else ok() }.connect(cand("x")) as FakeTransport.FakeConnection
        val rpc = RpcClient(conn, scope).also { it.hello.await() }
        return RemoteNodeApi(rpc) to conn
    }

    @Test fun oversizeBlobChunkDropsTheConnection() = runTest {
        val body = BlobChunk.newBuilder().setData(ByteString.copyFrom(ByteArray(ReceiveLimits.BLOB_CHUNK + 1))).build().toByteString()
        val (api, conn) = apiAnswering("blob.get", body, backgroundScope)
        assertTrue(runCatching { api.blobGet(ByteArray(32), 0) }.exceptionOrNull() is OversizeFrame)
        assertTrue(conn.closed)
    }

    @Test fun oversizeApkChunkDropsTheConnection() = runTest {
        val body = ApkChunk.newBuilder().setData(ByteString.copyFrom(ByteArray(ReceiveLimits.APK_CHUNK + 1))).build().toByteString()
        val (api, conn) = apiAnswering("apk.get", body, backgroundScope)
        assertTrue(runCatching { api.apkGet(ByteArray(32), 0) }.exceptionOrNull() is OversizeFrame)
        assertTrue(conn.closed)
    }

    @Test fun fullSizeChunksPass() = runTest {
        val blob = BlobChunk.newBuilder().setData(ByteString.copyFrom(ByteArray(ReceiveLimits.BLOB_CHUNK))).build().toByteString()
        assertEquals(ReceiveLimits.BLOB_CHUNK, apiAnswering("blob.get", blob, backgroundScope).first.blobGet(ByteArray(32), 0).size)
        val apk = ApkChunk.newBuilder().setData(ByteString.copyFrom(ByteArray(ReceiveLimits.APK_CHUNK))).build().toByteString()
        assertEquals(ReceiveLimits.APK_CHUNK, apiAnswering("apk.get", apk, backgroundScope).first.apkGet(ByteArray(32), 0).data.size())
    }
}
