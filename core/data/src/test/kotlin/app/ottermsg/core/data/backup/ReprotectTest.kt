package app.ottermsg.core.data.backup

import app.ottermsg.core.crypto.BackupKeys
import app.ottermsg.core.crypto.RecordCodec
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.data.FakeNode
import app.ottermsg.core.data.XorWrapper
import app.ottermsg.core.data.account.SeedVault
import app.ottermsg.core.data.invite.OnlineApi
import app.ottermsg.core.data.platform.AndroidAppDirs
import app.ottermsg.core.data.settings.Settings
import app.ottermsg.core.database.dao.SettingsDao
import app.ottermsg.core.database.entity.SettingEntity
import app.ottermsg.core.data.TestClock
import app.ottermsg.core.data.TestGraph
import app.ottermsg.core.data.bs
import app.ottermsg.core.data.eventually
import app.ottermsg.proto.v1.BackupMeta
import app.ottermsg.proto.v1.RecordType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.security.SecureRandom

/** D168: Argon2 profile 2, P2 decoys and «Обновите защиту копии» (re-protecting a P1 backup). */
@RunWith(RobolectricTestRunner::class)
class ReprotectTest {
    private val clock = TestClock()
    private val node = FakeNode(clock::now)
    private val a = TestGraph(node, clock)
    private val graphs = mutableListOf(a)
    private val pw = "корова лодка зима семь"
    private val P1 = BackupKeys.Profile.P1
    private val P2 = BackupKeys.Profile.match(131072, 4, 1, 16)

    @After fun tearDown() = graphs.forEach { it.close() }

    private fun fresh() = TestGraph(node, clock).also { graphs += it }

    /** Registered, online and its decoy (C20) on the node. */
    private suspend fun mama() {
        a.register(node.bootstrapLink(), "Мама", "mama").getOrThrow(); a.online()
        eventually(what = "decoy") { node.backupOf(a.me.userId) != null }
    }

    /** A phone from before 0.20.0: a real backup with P1 keys and a P1 meta on the node (version 2). */
    private suspend fun p1Backup() {
        mama()
        assertEquals(BackupManager.OK, a.backups.setPassword(pw))
        a.settings.setBackupProfile(P1) // the test keys are cheap either way; the profile is what the phone records
        assertEquals(BackupManager.OK, a.backups.runNow())
        val m = node.backupOf(a.me.userId)!!
        assertEquals(2L, m.version)
        assertEquals(listOf(65536, 3, 1), listOf(m.kdfMKib, m.kdfT, m.kdfP))
        assertTrue(a.backups.needsReprotect.first())
    }

    private suspend fun publishRawDecoy(profile: BackupKeys.Profile) {
        val me = a.me
        val meta = BackupMeta.newBuilder().setVersion(0).setSalt(bs(BackupKeys.newSalt()))
            .setKdfMKib(profile.mKib).setKdfT(profile.t).setKdfP(profile.p)
            .setAuthVerifier(bs(ByteArray(32).also(SecureRandom()::nextBytes)))
            .setBlobKey(bs(me.userId + ByteArray(16))).setSize(0).build()
        a.session!!.backupPublish(me.sign(RecordCodec.body(RecordType.BACKUP_META, me.userId, meta.toByteArray(), createdMs = clock.now())))
    }

    /** Snapshot of everything a failed re-protect must leave alone. */
    private suspend fun state() = listOf(node.backupOf(a.me.userId), node.blobCreates, node.backupPublishes,
        a.settings.backupSalt()!!.toList(), a.settings.backupSecret()!!.toList(), a.settings.backupProfile(), a.settings.backupVersion())

    @Test fun otherNumbersRefusedBeforePassword() = runBlocking<Unit> {
        mama()
        assertEquals(BackupManager.OK, a.backups.setPassword(pw))
        val m = node.backupOf(a.me.userId)!!
        assertEquals(listOf(131072, 4, 1), listOf(m.kdfMKib, m.kdfT, m.kdfP)) // a new password uses P2
        a.offline()
        val link = node.bootstrapLink()
        var derivations = 0
        val near = listOf(Triple(131072, 3, 1), Triple(131072, 4, 2), Triple(65536, 4, 1), Triple(262144, 4, 1))
        for ((mk, t, p) in near) {
            node.authAnswer = { it.toBuilder().setKdfMKib(mk).setKdfT(t).setKdfP(p).build() }
            val phone = fresh()
            val r = phone.restore.apply { derive = { s, salt, _ -> derivations++; BackupKeys.derive(s, salt, mKib = 1024, t = 1, p = 1) } }
            assertEquals(RestoreError.Corrupt, r.withPassword(link, "mama", pw).exceptionOrNull())
            assertNull(phone.db.accountDao().get())
        }
        assertEquals(0, derivations)
        assertEquals(0, node.backupFetches) // no auth_secret left the phone
        node.authAnswer = null
        val used = mutableListOf<BackupKeys.Profile>()
        fresh().restore.apply { derive = { s, salt, p -> used += p; BackupKeys.derive(s, salt, mKib = 1024, t = 1, p = 1) } }
            .withPassword(link, "mama", pw).getOrThrow() // P2 restores
        assertEquals(listOf(P2), used)
    }

    @Test fun restoreOutOfMemoryIsItsOwnError() = runBlocking<Unit> {
        mama()
        assertEquals(BackupManager.OK, a.backups.setPassword(pw))
        a.offline()
        val r = fresh().restore.apply { derive = { _, _, _ -> throw OutOfMemoryError("128 MiB") } }
        assertEquals(RestoreError.Memory, r.withPassword(node.bootstrapLink(), "mama", pw).exceptionOrNull())
        assertEquals(0, node.backupFetches)
    }

    @Test fun decoyRepublishedOnceWithP2() = runBlocking<Unit> {
        mama()
        // a phone from before 0.20.0: its decoy carries P1 numbers and the phone recorded it as such
        clock.advance(1_000)
        publishRawDecoy(P1)
        a.settings.setBackupDecoyProfile(P1)
        val old = node.backupOf(a.me.userId)!!
        assertEquals(65536, old.kdfMKib)
        val pubs = node.backupPublishes

        clock.advance(1_000)
        a.offline(); a.online() // the next session republishes it with P2 numbers
        eventually(what = "P2 decoy") { node.backupOf(a.me.userId)?.kdfMKib == 131072 }
        val d = node.backupOf(a.me.userId)!!
        assertEquals(0L, d.version); assertEquals(0L, d.size)
        assertEquals(listOf(131072, 4, 1), listOf(d.kdfMKib, d.kdfT, d.kdfP))
        assertArrayEquals(a.me.userId + ByteArray(16), d.blobKey.toByteArray())
        assertNotEquals(old.salt, d.salt)
        assertEquals(P2, a.settings.backupDecoyProfile())
        assertEquals(pubs + 1, node.backupPublishes)

        a.backups.publishDecoyIfNeeded(a.session!!) // once: nothing more
        assertEquals(pubs + 1, node.backupPublishes)
        assertEquals(d, node.backupOf(a.me.userId))
        assertFalse(a.backups.needsReprotect.first()) // a decoy is no backup to re-protect
    }

    @Test fun decoyNeverReplacesReal() = runBlocking<Unit> {
        mama()
        assertEquals(BackupManager.OK, a.backups.setPassword(pw))
        a.settings.setBackupDecoyProfile(P1) // as if the P2 decoy were still due
        val pubs = node.backupPublishes
        a.backups.publishDecoyIfNeeded(a.session!!)
        assertEquals(pubs, node.backupPublishes)
        // a version-0 meta arriving later never replaces the real backup, whatever its created_ms
        clock.advance(1_000)
        publishRawDecoy(BackupKeys.Profile.CURRENT)
        assertEquals(1L, node.backupOf(a.me.userId)!!.version)
    }

    @Test fun reprotectWrongPasswordSendsNothing() = runBlocking<Unit> {
        p1Backup()
        val before = state()
        assertEquals(BackupManager.ERR_WRONG_PASSWORD, a.backups.reprotect("ёжик туман лошадь река"))
        assertEquals(before, state())
        assertTrue(a.backups.needsReprotect.first()) // the prompt stays available
    }

    @Test fun reprotectOfflineChangesNothing() = runBlocking<Unit> {
        p1Backup()
        a.offline()
        val before = state()
        assertEquals(BackupManager.ERR_OFFLINE, a.backups.reprotect(pw))
        assertEquals(before, state())
        assertTrue(a.backups.needsReprotect.first())
        a.online() // later, with the network back, the same action works
        assertEquals(BackupManager.OK, a.backups.reprotect(pw))
        assertFalse(a.backups.needsReprotect.first())
    }

    @Test fun reprotectOutOfMemoryChangesNothing() = runBlocking<Unit> {
        p1Backup()
        val cheap = a.backups.derive
        for (dies in listOf(P2, P1)) { // the new keys, or already the check
            a.backups.derive = { s, salt, p -> if (p != dies) cheap(s, salt, p) else throw OutOfMemoryError("128 MiB") }
            val before = state()
            assertEquals(BackupManager.ERR_MEMORY, a.backups.reprotect(pw))
            assertEquals(before, state())
            assertTrue(a.backups.needsReprotect.first())
        }
    }

    /** A BackupManager over [a]'s database whose Settings DAO dies at the write of the backup secret. */
    private fun dyingAtSecret(): BackupManager {
        val real = a.db.settingsDao()
        val dying = object : SettingsDao by real {
            override suspend fun put(s: SettingEntity) {
                if (s.key == Settings.BACKUP_SECRET) throw IllegalStateException("process killed")
                real.put(s)
            }
        }
        return BackupManager(AndroidAppDirs(ApplicationProvider.getApplicationContext()), a.db, a.accounts, Settings(dying),
            SeedVault(XorWrapper), { OnlineApi { a.session } }, clock).apply { derive = a.backups.derive }
    }

    private suspend fun keys() = listOf(a.settings.backupSalt()!!.toList(), a.settings.backupSecret()!!.toList(),
        a.settings.backupProfile(), a.settings.backupVersion())

    /** Fix round 1: salt, profile and secret are one transaction — a crash between them leaves the old three. */
    @Test fun reprotectKeysWrittenAtomically() = runBlocking<Unit> {
        p1Backup()
        val before = keys()
        assertTrue(runCatching { dyingAtSecret().reprotect(pw) }.exceptionOrNull() is IllegalStateException)
        assertEquals(before, keys())
        assertTrue(a.backups.needsReprotect.first())
        assertEquals(BackupManager.OK, a.backups.reprotect(pw)) // the old keys still open it: the prompt still works
    }

    @Test fun setPasswordKeysWrittenAtomically() = runBlocking<Unit> {
        p1Backup()
        val before = keys()
        assertTrue(runCatching { dyingAtSecret().setPassword("ёжик туман лошадь река") }.exceptionOrNull() is IllegalStateException)
        assertEquals(before, keys())
        assertEquals(BackupManager.OK, a.backups.reprotect(pw))
    }

    /** OutOfMemoryError in the derivation: a typed error, nothing written (the transaction never starts). */
    @Test fun setPasswordOutOfMemoryChangesNothing() = runBlocking<Unit> {
        p1Backup()
        a.backups.derive = { _, _, _ -> throw OutOfMemoryError("128 MiB") }
        val before = state()
        assertEquals(BackupManager.ERR_MEMORY, a.backups.setPassword("ёжик туман лошадь река"))
        assertEquals(before, state())
        assertTrue(a.backups.needsReprotect.first())
    }

    /** Minor 4: the password changed while reprotect derived its keys → nothing uploaded, a generic failure. */
    @Test fun reprotectPasswordChangedMeanwhile() = runBlocking<Unit> {
        p1Backup()
        val cheap = a.backups.derive
        a.backups.derive = { s, salt, p ->
            if (p != P1) runBlocking { a.settings.setBackupSecret(SeedVault(XorWrapper).wrap(ByteArray(64) { 9 })) }
            cheap(s, salt, p)
        }
        val creates = node.blobCreates; val pubs = node.backupPublishes
        assertEquals(BackupManager.ERR_NETWORK, a.backups.reprotect(pw))
        assertEquals(creates, node.blobCreates); assertEquals(pubs, node.backupPublishes)
    }

    @Test fun reprotectSuccessUploadsP2() = runBlocking<Unit> {
        p1Backup()
        val old = node.backupOf(a.me.userId)!!
        val oldSalt = a.settings.backupSalt()!!
        val cheap = a.backups.derive
        val calls = mutableListOf<Pair<List<Byte>, BackupKeys.Profile>>()
        a.backups.derive = { s, salt, p -> calls += salt.toList() to p; cheap(s, salt, p) }

        assertEquals(BackupManager.OK, a.backups.reprotect(pw))
        // checked with the stored salt and P1, then new keys with P2 and a new salt
        assertEquals(2, calls.size)
        assertEquals(oldSalt.toList() to P1, calls[0])
        assertEquals(P2, calls[1].second)
        assertNotEquals(oldSalt.toList(), calls[1].first)

        val m = node.backupOf(a.me.userId)!!
        assertEquals(3L, m.version)
        assertEquals(listOf(131072, 4, 1), listOf(m.kdfMKib, m.kdfT, m.kdfP))
        assertNotEquals(old.salt, m.salt)
        assertArrayEquals(calls[1].first.toByteArray(), m.salt.toByteArray())
        assertArrayEquals(m.salt.toByteArray(), a.settings.backupSalt())
        assertEquals(P2, a.settings.backupProfile())
        assertFalse(a.backups.needsReprotect.first())
        assertTrue(node.blobGone(old.blobKey.toByteArray()))

        // later daily backups keep P2
        clock.advance(25 * 3_600_000L)
        assertEquals(BackupManager.OK, a.backups.runNow())
        assertEquals(131072, node.backupOf(a.me.userId)!!.kdfMKib)
        // the new backup opens with the same password on a new phone
        a.offline()
        fresh().restore.withPassword(node.bootstrapLink(), "mama", pw).getOrThrow()
    }
}
