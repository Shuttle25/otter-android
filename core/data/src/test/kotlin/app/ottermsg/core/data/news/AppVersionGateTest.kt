package app.ottermsg.core.data.news

import app.ottermsg.core.crypto.Ed25519
import app.ottermsg.core.crypto.Ids
import app.ottermsg.core.crypto.RecordCodec
import app.ottermsg.core.data.FakeNode
import app.ottermsg.core.data.TestClock
import app.ottermsg.core.data.TestGraph
import app.ottermsg.core.database.entity.ManifestEntity
import app.ottermsg.proto.v1.Announcement
import app.ottermsg.proto.v1.AppUpdate
import app.ottermsg.proto.v1.RecordType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** D165: the soft gate: a phone below the manifest's min_app_version shows a strip (only a verified manifest counts). */
@RunWith(RobolectricTestRunner::class)
class AppVersionGateTest {
    private val clock = TestClock()
    private val node = FakeNode(clock::now)
    private val g = TestGraph(node, clock)
    private val newsKey = Ed25519.keyPairFromSeed(ByteArray(32) { 7 })

    @After fun tearDown() = g.close()

    private fun gate(installed: Int) = AppVersionGate(g.db.manifestDao(), g.settings, { installed }, g.news)

    private suspend fun store(version: Long, min: Int) {
        g.db.manifestDao().insert(ManifestEntity(version, node.signManifest(version, newsKeys = listOf(newsKey.publicKey), minAppVersion = min).toByteArray()))
    }

    private suspend fun registered() = g.register(node.bootstrapLink(), "Мама", "mama").getOrThrow()

    @Test fun belowMinimumShows() = runBlocking {
        registered(); store(2, 25)
        assertEquals(Outdated(hasUpdate = false), gate(24).outdated.first())
    }

    @Test fun atMinimumHidden() = runBlocking {
        registered(); store(2, 24)
        assertNull(gate(24).outdated.first())
    }

    @Test fun absentHidden() = runBlocking {
        registered(); store(2, 0)
        assertNull(gate(24).outdated.first())
    }

    @Test fun unverifiedManifestIgnored() = runBlocking {
        registered()
        g.db.manifestDao().insert(ManifestEntity(2, ByteArray(40) { 1 })) // garbage
        // a real manifest with a min of 99 whose signature is broken
        val bad = node.signManifest(3, minAppVersion = 99).toByteArray().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        g.db.manifestDao().insert(ManifestEntity(3, bad))
        assertNull(gate(24).outdated.first())
    }

    @Test fun updateButtonOnlyWithNewerApk() = runBlocking {
        registered(); store(2, 25)
        assertEquals(Outdated(hasUpdate = false), gate(24).outdated.first())
        g.news.apply(listOf(update(24))) // not newer than installed
        assertEquals(Outdated(hasUpdate = false), gate(24).outdated.first())
        g.news.apply(listOf(update(25)))
        assertEquals(Outdated(hasUpdate = true), gate(24).outdated.first())
    }

    private fun update(code: Int) = RecordCodec.sign(RecordCodec.body(RecordType.ANNOUNCEMENT, Ids.id16(newsKey.publicKey),
        Announcement.newBuilder().setTextRu("Новая версия $code").setUpdate(AppUpdate.newBuilder().setVersionCode(code).setVersionName("v$code").setSha256(com.google.protobuf.ByteString.copyFrom(ByteArray(32))).setSize(1000)).build().toByteArray(),
        createdMs = clock.now()), newsKey, node.ctx)
}
