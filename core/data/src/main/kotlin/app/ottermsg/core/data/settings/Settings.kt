package app.ottermsg.core.data.settings

import app.ottermsg.core.crypto.BackupKeys
import app.ottermsg.core.database.dao.SettingsDao
import app.ottermsg.core.database.entity.SettingEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.nio.ByteBuffer
import javax.inject.Inject
import javax.inject.Singleton

/** Typed wrapper over the settings table. */
@Singleton
class Settings @Inject constructor(private val dao: SettingsDao) {
    private suspend fun int(key: String): Int? = dao.get(key)?.let { ByteBuffer.wrap(it).int }
    private suspend fun putInt(key: String, v: Int) = dao.put(SettingEntity(key, ByteBuffer.allocate(4).putInt(v).array()))
    private suspend fun long(key: String): Long? = dao.get(key)?.let { ByteBuffer.wrap(it).long }
    private suspend fun putLong(key: String, v: Long) = dao.put(SettingEntity(key, ByteBuffer.allocate(8).putLong(v).array()))

    suspend fun registrationId(): Int = checkNotNull(int(REGISTRATION_ID)) { "registration id missing" }
    suspend fun setRegistrationId(v: Int) = putInt(REGISTRATION_ID, v)
    suspend fun nextOneTimeId(): Int = int(NEXT_ONE_TIME_ID) ?: 1
    suspend fun setNextOneTimeId(v: Int) = putInt(NEXT_ONE_TIME_ID, v)
    suspend fun networkPub(): ByteArray = checkNotNull(dao.get(NETWORK_PUB)) { "network key missing" }
    suspend fun setNetworkPub(v: ByteArray) = dao.put(SettingEntity(NETWORK_PUB, v))
    /** Our invite chain (D100): the INVITE record and the redeem proof, copied into every new version of our entry. */
    suspend fun ownInvite(): Pair<ByteArray, ByteArray>? {
        val rec = dao.get(OWN_INVITE_RECORD) ?: return null
        val proof = dao.get(OWN_INVITE_PROOF) ?: return null
        return rec to proof
    }
    suspend fun setOwnInvite(record: ByteArray, proof: ByteArray) {
        dao.put(SettingEntity(OWN_INVITE_RECORD, record)); dao.put(SettingEntity(OWN_INVITE_PROOF, proof))
    }
    /** M1 flag: a refill for the connected node was pending. Read once for compatibility. */
    suspend fun prekeysLow(): Boolean = (int(PREKEYS_LOW) ?: 0) != 0
    suspend fun setPrekeysLow(v: Boolean) = putInt(PREKEYS_LOW, if (v) 1 else 0)

    /** Owner node ids (hex) whose one-time prekey refill has not been uploaded yet. */
    suspend fun pendingRefills(): Set<String> =
        dao.get(PENDING_REFILLS)?.decodeToString()?.split('\n')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
    suspend fun setPendingRefills(owners: Set<String>) = dao.put(SettingEntity(PENDING_REFILLS, owners.joinToString("\n").encodeToByteArray()))

    /** Recent prekey refill times per owner node (hex), for the refill bounds (D108). */
    suspend fun refillTimes(): Map<String, List<Long>> =
        dao.get(REFILL_TIMES)?.decodeToString()?.split('\n')?.mapNotNull { line ->
            val k = line.substringBefore(':', "").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            k to line.substringAfter(':').split(',').mapNotNull { it.toLongOrNull() }
        }?.toMap() ?: emptyMap()
    suspend fun setRefillTimes(m: Map<String, List<Long>>) =
        dao.put(SettingEntity(REFILL_TIMES, m.entries.joinToString("\n") { (k, v) -> k + ":" + v.joinToString(",") }.encodeToByteArray()))

    /** D104: `<user hex>:<group hex>` pairs whose revocation GroupRevocations already handled (rotate once, remove once). */
    suspend fun revocationsHandled(): Set<String> =
        dao.get(REVOCATIONS_HANDLED)?.decodeToString()?.split('\n')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
    suspend fun addRevocationsHandled(keys: Collection<String>) {
        if (keys.isEmpty()) return
        dao.put(SettingEntity(REVOCATIONS_HANDLED, (revocationsHandled() + keys).joinToString("\n").encodeToByteArray()))
    }

    /**
     * D111/D112: accounts (hex) with a network-signed REVOCATION whose reason is "rekey" (`otter-admin user rekey --old`),
     * and its earliest created_ms. Their group removal waits for the REKEY so groups swap them instead. Grows only.
     */
    suspend fun rekeyRevocations(): Map<String, Long> = parseRekeyRevocations(dao.get(REKEY_REVOCATIONS))
    private fun parseRekeyRevocations(raw: ByteArray?): Map<String, Long> =
        raw?.decodeToString()?.split('\n')?.mapNotNull { line ->
            val k = line.substringBefore(':', "").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            line.substringAfter(':').toLongOrNull()?.let { k to it }
        }?.toMap() ?: emptyMap()
    suspend fun addRekeyRevocations(m: Map<String, Long>) {
        if (m.isEmpty()) return
        val cur = rekeyRevocations().toMutableMap()
        var changed = false
        for ((k, v) in m) if (cur[k]?.let { v < it } != false) { cur[k] = v; changed = true }
        if (changed) dao.put(SettingEntity(REKEY_REVOCATIONS, cur.entries.joinToString("\n") { (k, v) -> "$k:$v" }.encodeToByteArray()))
    }

    /**
     * Accounts (hex) of [rekeyRevocations] whose wait for the REKEY ended without one (or that were also revoked
     * outright): their removal line is written, they count as removed. Grows only.
     */
    suspend fun rekeyWaitOver(): Set<String> = parseSet(dao.get(REKEY_WAIT_OVER))
    suspend fun addRekeyWaitOver(keys: Collection<String>) {
        if (keys.isEmpty()) return
        dao.put(SettingEntity(REKEY_WAIT_OVER, (rekeyWaitOver() + keys).joinToString("\n").encodeToByteArray()))
    }
    /** Accounts (hex) revoked for a re-key whose wait is not over ([rekeyRevocations] minus [rekeyWaitOver]). */
    fun observeRekeyWaiting(): Flow<Set<String>> =
        kotlinx.coroutines.flow.combine(dao.observe(REKEY_REVOCATIONS), dao.observe(REKEY_WAIT_OVER)) { revs, over ->
            parseRekeyRevocations(revs).keys - parseSet(over)
        }
    private fun parseSet(raw: ByteArray?): Set<String> = raw?.decodeToString()?.split('\n')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()

    /** Accounts (hex) seen losing a doubly redeemed invite (D102). Grows only: a later batch hiding the winner changes nothing. */
    suspend fun duplicateLosers(): Set<String> =
        dao.get(DUPLICATE_LOSERS)?.decodeToString()?.split('\n')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
    suspend fun setDuplicateLosers(users: Set<String>) = dao.put(SettingEntity(DUPLICATE_LOSERS, users.joinToString("\n").encodeToByteArray()))

    /** Verified inviters (hex) per contact (hex), from their entries' invite chains; kept when a node hides an entry. */
    suspend fun contactInviters(): Map<String, Set<String>> =
        dao.get(CONTACT_INVITERS)?.decodeToString()?.split('\n')?.mapNotNull { line ->
            val k = line.substringBefore(':', "").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            k to line.substringAfter(':').split(',').filter { it.isNotEmpty() }.toSet()
        }?.toMap() ?: emptyMap()
    suspend fun setContactInviters(m: Map<String, Set<String>>) =
        dao.put(SettingEntity(CONTACT_INVITERS, m.entries.joinToString("\n") { (k, v) -> k + ":" + v.joinToString(",") }.encodeToByteArray()))

    /** Version of our own DIRECTORY_ENTRY as last published or seen (M1–M3 registrations are version 1). */
    suspend fun entryVersion(): Int = int(ENTRY_VERSION) ?: 1
    suspend fun setEntryVersion(v: Int) = putInt(ENTRY_VERSION, v)
    /** A display-name change is saved locally but not yet accepted by a node. */
    suspend fun profilePending(): Boolean = (int(PROFILE_PENDING) ?: 0) != 0
    suspend fun setProfilePending(v: Boolean) = putInt(PROFILE_PENDING, if (v) 1 else 0)
    /** «Показывать меня в каталоге сети» (D136): the signed `listed` of every new version of our entry; default off. */
    suspend fun catalogListed(): Boolean = (int(CATALOG_LISTED) ?: 0) != 0
    suspend fun setCatalogListed(v: Boolean) = putInt(CATALOG_LISTED, if (v) 1 else 0)
    fun observeCatalogListed(): Flow<Boolean> = observeInt(CATALOG_LISTED, 0).map { it != 0 }

    /** Photo auto-download (D47): [AUTO_WIFI] (default), [AUTO_ANY], [AUTO_MANUAL]. */
    suspend fun photoAutoDownload(): Int = int(PHOTO_AUTO) ?: AUTO_WIFI
    suspend fun setPhotoAutoDownload(v: Int) = putInt(PHOTO_AUTO, v)
    /** Save every downloaded photo to the gallery (default off). */
    suspend fun photoSaveToGallery(): Boolean = (int(PHOTO_GALLERY) ?: 0) != 0
    suspend fun setPhotoSaveToGallery(v: Boolean) = putInt(PHOTO_GALLERY, if (v) 1 else 0)
    /** Raw value changes of one key (settings screens). */
    fun observe(key: String): Flow<ByteArray?> = dao.observe(key)
    fun observeInt(key: String, default: Int): Flow<Int> = dao.observe(key).map { it?.let { b -> ByteBuffer.wrap(b).int } ?: default }
    fun observeLong(key: String, default: Long): Flow<Long> = dao.observe(key).map { it?.let { b -> ByteBuffer.wrap(b).long } ?: default }

    // ---- install identity (D52) ----
    /** Time this install was created (registration or restore); 0 for installs from before M6. */
    suspend fun installedMs(): Long = long(INSTALLED_MS) ?: 0
    suspend fun setInstalledMs(v: Long) = putLong(INSTALLED_MS, v)

    /** D163 signed / Kyber last-resort prekey rotation: the id the next rotation starts from (never 1). */
    suspend fun signedPrekeyNextId(): Int = int(SIGNED_PREKEY_NEXT_ID) ?: 2
    suspend fun setSignedPrekeyNextId(v: Int) = putInt(SIGNED_PREKEY_NEXT_ID, v)
    /** When a node last accepted our signed prekeys; 0 (an install from before D163) = due at once. */
    suspend fun signedPrekeyRotatedMs(): Long = long(SIGNED_PREKEY_ROTATED_MS) ?: 0
    suspend fun setSignedPrekeyRotatedMs(v: Long) = putLong(SIGNED_PREKEY_ROTATED_MS, v)
    /** The published signed + Kyber prekey id (both share it). */
    suspend fun signedPrekeyCurrentId(): Int = int(SIGNED_PREKEY_CURRENT_ID) ?: 1
    suspend fun setSignedPrekeyCurrentId(v: Int) = putInt(SIGNED_PREKEY_CURRENT_ID, v)
    /** Id of a rotation whose keys are (being) generated but not yet accepted by a node; null = none. */
    suspend fun pendingSignedRotation(): Int? = int(SIGNED_PREKEY_PENDING)?.takeIf { it != 0 }
    suspend fun setPendingSignedRotation(v: Int?) = if (v == null) dao.delete(SIGNED_PREKEY_PENDING) else putInt(SIGNED_PREKEY_PENDING, v)
    /** Replaced signed / Kyber prekeys: id -> when replaced; deleted 30 days later. */
    suspend fun retiredSignedPrekeys(): Map<Int, Long> = idTimes(RETIRED_SIGNED_PREKEYS)
    suspend fun setRetiredSignedPrekeys(m: Map<Int, Long>) = putIdTimes(RETIRED_SIGNED_PREKEYS, m)
    suspend fun retiredKyberPrekeys(): Map<Int, Long> = idTimes(RETIRED_KYBER_PREKEYS)
    suspend fun setRetiredKyberPrekeys(m: Map<Int, Long>) = putIdTimes(RETIRED_KYBER_PREKEYS, m)
    /** Registration, restore and «Этот телефон снова главный» publish id 1: the rotation clock restarts at [nowMs]. */
    suspend fun resetSignedPrekeyRotation(nowMs: Long) {
        setSignedPrekeyCurrentId(1)
        setSignedPrekeyNextId(2)
        setPendingSignedRotation(null)
        setSignedPrekeyRotatedMs(nowMs)
    }
    private suspend fun idTimes(key: String): Map<Int, Long> =
        dao.get(key)?.decodeToString()?.split('\n')?.mapNotNull { line ->
            val id = line.substringBefore(':').toIntOrNull() ?: return@mapNotNull null
            val ms = line.substringAfter(':', "").toLongOrNull() ?: return@mapNotNull null
            id to ms
        }?.toMap() ?: emptyMap()
    private suspend fun putIdTimes(key: String, m: Map<Int, Long>) =
        dao.put(SettingEntity(key, m.entries.joinToString("\n") { (k, v) -> "$k:$v" }.encodeToByteArray()))
    /** A restore wrote the database but prekeys/resets are not done yet (InstallGuard finishes it). */
    suspend fun restorePending(): Boolean = (int(RESTORE_PENDING) ?: 0) != 0
    suspend fun setRestorePending(v: Boolean) = putInt(RESTORE_PENDING, if (v) 1 else 0)
    /** Another phone restored this account; this install stopped syncing. */
    suspend fun superseded(): Boolean = (int(SUPERSEDED) ?: 0) != 0
    suspend fun setSuperseded(v: Boolean) = putInt(SUPERSEDED, if (v) 1 else 0)
    fun observeSuperseded(): Flow<Boolean> = observeInt(SUPERSEDED, 0).map { it != 0 }
    /**
     * The network administrator disabled this account, and the phone verified it (our own network-signed REVOCATION,
     * or REVOKED from two manifest nodes): the engine never connects again and the app shows only that.
     */
    suspend fun accountRevoked(): Boolean = (int(ACCOUNT_REVOKED) ?: 0) != 0
    suspend fun setAccountRevoked(v: Boolean) = putInt(ACCOUNT_REVOKED, if (v) 1 else 0)
    fun observeAccountRevoked(): Flow<Boolean> = observeInt(ACCOUNT_REVOKED, 0).map { it != 0 }
    /** This install's INSTALL record reached a node (C14); cleared by «Этот телефон снова главный». */
    suspend fun installPublished(): Boolean = (int(INSTALL_PUBLISHED) ?: 0) != 0
    suspend fun setInstallPublished(v: Boolean) = putInt(INSTALL_PUBLISHED, if (v) 1 else 0)

    // ---- password backup (D55) ----
    /** backup_key ‖ auth_secret wrapped by SeedVault; null = backup off. */
    suspend fun backupSecret(): ByteArray? = dao.get(BACKUP_SECRET)
    suspend fun setBackupSecret(v: ByteArray) = dao.put(SettingEntity(BACKUP_SECRET, v))
    suspend fun backupSalt(): ByteArray? = dao.get(BACKUP_SALT)
    suspend fun setBackupSalt(v: ByteArray) = dao.put(SettingEntity(BACKUP_SALT, v))
    suspend fun backupVersion(): Long = long(BACKUP_VERSION) ?: 0
    suspend fun setBackupVersion(v: Long) = putLong(BACKUP_VERSION, v)
    suspend fun backupLastMs(): Long = long(BACKUP_LAST_MS) ?: 0
    suspend fun setBackupLastMs(v: Long) = putLong(BACKUP_LAST_MS, v)
    fun observeBackupLastMs(): Flow<Long> = observeLong(BACKUP_LAST_MS, 0)
    /** Last backup error code (BackupManager.ERR_*), 0 = none. */
    suspend fun backupError(): Int = int(BACKUP_ERROR) ?: 0
    suspend fun setBackupError(v: Int) = putInt(BACKUP_ERROR, v)
    fun observeBackupError(): Flow<Int> = observeInt(BACKUP_ERROR, 0)
    fun observeBackupEnabled(): Flow<Boolean> = dao.observe(BACKUP_SECRET).map { it != null }
    /** Profile of the stored backup keys (C1); P1 for backups made before 0.9.0. */
    suspend fun backupProfile(): BackupKeys.Profile =
        parseProfile(dao.get(BACKUP_PROFILE))
    suspend fun setBackupProfile(p: BackupKeys.Profile) = dao.put(SettingEntity(BACKUP_PROFILE, p.name.encodeToByteArray()))
    fun observeBackupProfile(): Flow<BackupKeys.Profile> = dao.observe(BACKUP_PROFILE).map(::parseProfile)
    private fun parseProfile(raw: ByteArray?): BackupKeys.Profile =
        raw?.decodeToString()?.let { n -> BackupKeys.Profile.entries.firstOrNull { it.name == n } } ?: BackupKeys.Profile.P1
    /** D168: the profile whose numbers our published decoy carries; null = a decoy from before 0.20.0 (P1) or none. */
    suspend fun backupDecoyProfile(): BackupKeys.Profile? =
        dao.get(BACKUP_DECOY_PROFILE)?.decodeToString()?.let { n -> BackupKeys.Profile.entries.firstOrNull { it.name == n } }
    suspend fun setBackupDecoyProfile(p: BackupKeys.Profile) = dao.put(SettingEntity(BACKUP_DECOY_PROFILE, p.name.encodeToByteArray()))
    /** D168: when «Обновите защиту копии» was shown at app start (0 = never); it is shown once. */
    suspend fun reprotectPromptShownMs(): Long = long(REPROTECT_PROMPT_SHOWN_MS) ?: 0
    suspend fun setReprotectPromptShownMs(v: Long) = putLong(REPROTECT_PROMPT_SHOWN_MS, v)
    /** C20: the decoy BACKUP_META of an account without a backup has been published. */
    suspend fun backupDecoyDone(): Boolean = (int(BACKUP_DECOY) ?: 0) != 0
    suspend fun setBackupDecoyDone(v: Boolean) = putInt(BACKUP_DECOY, if (v) 1 else 0)

    // ---- push (D60/D61) and notifications (D62) ----
    suspend fun pushToken(): String? = dao.get(PUSH_TOKEN)?.decodeToString()
    suspend fun setPushToken(v: String) = dao.put(SettingEntity(PUSH_TOKEN, v.encodeToByteArray()))
    fun observePushToken(): Flow<String?> = dao.observe(PUSH_TOKEN).map { it?.decodeToString() }
    suspend fun pushTokenSent(): String? = dao.get(PUSH_TOKEN_SENT)?.decodeToString()
    suspend fun setPushTokenSent(v: String) = dao.put(SettingEntity(PUSH_TOKEN_SENT, v.encodeToByteArray()))
    /** «Пробуждение через Google» (D94): off = FCM token deleted and withdrawn, battery saver. Default on. */
    suspend fun googleWake(): Boolean = (int(GOOGLE_WAKE) ?: 1) != 0
    suspend fun setGoogleWake(v: Boolean) = putInt(GOOGLE_WAKE, if (v) 1 else 0)
    fun observeGoogleWake(): Flow<Boolean> = observeInt(GOOGLE_WAKE, 1).map { it != 0 }
    /** Google Play services + Firebase configured in this build (set by the app at start). */
    suspend fun pushAvailable(): Boolean = (int(PUSH_AVAILABLE) ?: 0) != 0
    suspend fun setPushAvailable(v: Boolean) = putInt(PUSH_AVAILABLE, if (v) 1 else 0)
    fun observePushAvailable(): Flow<Boolean> = observeInt(PUSH_AVAILABLE, 0).map { it != 0 }
    suspend fun pushLastWakeMs(): Long = long(PUSH_LAST_WAKE_MS) ?: 0
    suspend fun setPushLastWakeMs(v: Long) = putLong(PUSH_LAST_WAKE_MS, v)
    /** Times of recent missed FCM wake-ups (D61). */
    suspend fun pushMisses(): List<Long> = parseMisses(dao.get(PUSH_MISSES))
    suspend fun setPushMisses(v: List<Long>) = dao.put(SettingEntity(PUSH_MISSES, v.joinToString(",").encodeToByteArray()))
    fun observePushMisses(): Flow<List<Long>> = dao.observe(PUSH_MISSES).map(::parseMisses)
    private fun parseMisses(b: ByteArray?): List<Long> = b?.decodeToString()?.split(',')?.mapNotNull { it.toLongOrNull() } ?: emptyList()
    /** When the engine last went fully offline (no lease); 0 = never. */
    suspend fun lastOfflineMs(): Long = long(LAST_OFFLINE_MS) ?: 0
    suspend fun setLastOfflineMs(v: Long) = putLong(LAST_OFFLINE_MS, v)
    suspend fun notificationsEnabled(): Boolean = (int(NOTIF_ENABLED) ?: 1) != 0
    suspend fun setNotificationsEnabled(v: Boolean) = putInt(NOTIF_ENABLED, if (v) 1 else 0)
    fun observeNotificationsEnabled(): Flow<Boolean> = observeInt(NOTIF_ENABLED, 1).map { it != 0 }
    /** «Звонки только через сервер» (D77): ICE transport policy RELAY; default on. */
    suspend fun callsRelayOnly(): Boolean = (int(CALLS_RELAY_ONLY) ?: 1) != 0
    suspend fun setCallsRelayOnly(v: Boolean) = putInt(CALLS_RELAY_ONLY, if (v) 1 else 0)
    fun observeCallsRelayOnly(): Flow<Boolean> = observeInt(CALLS_RELAY_ONLY, 1).map { it != 0 }
    /** «Экономить трафик в видеозвонках» (D126): every call starts with the 360p ≤ 500 kbit/s cap; default off. */
    suspend fun videoSaver(): Boolean = (int(VIDEO_SAVER) ?: 0) != 0
    suspend fun setVideoSaver(v: Boolean) = putInt(VIDEO_SAVER, if (v) 1 else 0)
    fun observeVideoSaver(): Flow<Boolean> = observeInt(VIDEO_SAVER, 0).map { it != 0 }
    suspend fun notificationPermissionAsked(): Boolean = (int(NOTIF_ASKED) ?: 0) != 0
    suspend fun setNotificationPermissionAsked() = putInt(NOTIF_ASKED, 1)
    /** The one-time «Звонки на заблокированном экране» prompt (USE_FULL_SCREEN_INTENT, Android 14+) was shown. */
    suspend fun fullScreenIntentAsked(): Boolean = (int(FSI_ASKED) ?: 0) != 0
    suspend fun setFullScreenIntentAsked() = putInt(FSI_ASKED, 1)

    // ---- node versions (D139) ----
    /** Last `LoginResponse.server_version` per node label (manifest label → version), stored as "label=version" lines. */
    suspend fun nodeVersions(): Map<String, String> = dao.get(NODE_VERSIONS)?.decodeToString().orEmpty()
        .lines().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
    /** Records [version] for [label]; an empty version (a node before 0.11.0) or a line break in either is ignored. */
    suspend fun setNodeVersion(label: String, version: String) {
        if (label.isEmpty() || version.isEmpty() || '=' in label || '\n' in label + version) return
        val cur = nodeVersions()
        if (cur[label] == version) return
        val m = cur + (label to version)
        dao.put(SettingEntity(NODE_VERSIONS, m.entries.joinToString("\n") { "${it.key}=${it.value}" }.encodeToByteArray()))
    }

    // ---- app lock (D121), screenshots, appearance (D124) ----
    /** salt ‖ Argon2id(PIN) (PinHash); null = app lock off. */
    suspend fun appLockHash(): ByteArray? = dao.get(APP_LOCK_HASH)
    suspend fun setAppLockHash(v: ByteArray?) = if (v == null) dao.delete(APP_LOCK_HASH) else dao.put(SettingEntity(APP_LOCK_HASH, v))
    fun observeAppLockOn(): Flow<Boolean> = dao.observe(APP_LOCK_HASH).map { it != null }
    suspend fun appLockBiometric(): Boolean = (int(APP_LOCK_BIO) ?: 0) != 0
    suspend fun setAppLockBiometric(v: Boolean) = putInt(APP_LOCK_BIO, if (v) 1 else 0)
    fun observeAppLockBiometric(): Flow<Boolean> = observeInt(APP_LOCK_BIO, 0).map { it != 0 }
    suspend fun appLockTimeoutMs(): Long = long(APP_LOCK_TIMEOUT) ?: AppLockDefaults.TIMEOUT_MS
    suspend fun setAppLockTimeoutMs(v: Long) = putLong(APP_LOCK_TIMEOUT, v)
    fun observeAppLockTimeoutMs(): Flow<Long> = observeLong(APP_LOCK_TIMEOUT, AppLockDefaults.TIMEOUT_MS)
    /** Wrong PINs in a row (persisted, D121 backoff). */
    suspend fun appLockFailures(): Int = int(APP_LOCK_FAILS) ?: 0
    suspend fun setAppLockFailures(v: Int) = putInt(APP_LOCK_FAILS, v)
    /** No PIN is checked before this time (wall clock ms); 0 = no wait. */
    suspend fun appLockUntilMs(): Long = long(APP_LOCK_UNTIL) ?: 0
    suspend fun setAppLockUntilMs(v: Long) = putLong(APP_LOCK_UNTIL, v)
    /** «Запрет скриншотов»: FLAG_SECURE on the whole app (default off). */
    fun observeScreenSecure(): Flow<Boolean> = observeInt(SCREEN_SECURE, 0).map { it != 0 }
    suspend fun setScreenSecure(v: Boolean) = putInt(SCREEN_SECURE, if (v) 1 else 0)
    /** 0 = as the system, 1 = light, 2 = dark (ThemeMode.ordinal). */
    fun observeThemeMode(): Flow<Int> = observeInt(THEME_MODE, 0)
    suspend fun setThemeMode(v: Int) = putInt(THEME_MODE, v)

    companion object {
        const val NODE_VERSIONS = "node_versions"
        const val APP_LOCK_HASH = "app_lock_hash"
        const val APP_LOCK_BIO = "app_lock_biometric"
        const val APP_LOCK_TIMEOUT = "app_lock_timeout_ms"
        const val APP_LOCK_FAILS = "app_lock_failures"
        const val APP_LOCK_UNTIL = "app_lock_until_ms"
        const val SCREEN_SECURE = "screen_secure"
        const val THEME_MODE = "theme_mode"
        const val PUSH_TOKEN = "push_token"
        const val PUSH_TOKEN_SENT = "push_token_sent"
        const val PUSH_AVAILABLE = "push_available"
        const val GOOGLE_WAKE = "google_wake"
        const val PUSH_LAST_WAKE_MS = "push_last_wake_ms"
        const val PUSH_MISSES = "push_misses"
        const val LAST_OFFLINE_MS = "last_offline_ms"
        const val NOTIF_ENABLED = "notifications_enabled"
        const val NOTIF_ASKED = "notifications_permission_asked"
        const val FSI_ASKED = "full_screen_intent_asked"
        const val CALLS_RELAY_ONLY = "calls_relay_only"
        const val VIDEO_SAVER = "calls_video_saver"
        const val INSTALLED_MS = "installed_ms"
        const val RESTORE_PENDING = "restore_pending"
        const val SUPERSEDED = "superseded"
        const val ACCOUNT_REVOKED = "account_revoked"
        const val INSTALL_PUBLISHED = "install_published"
        const val BACKUP_SECRET = "backup_secret"
        const val BACKUP_SALT = "backup_salt"
        const val BACKUP_VERSION = "backup_version"
        const val BACKUP_LAST_MS = "backup_last_ms"
        const val BACKUP_ERROR = "backup_error"
        const val BACKUP_PROFILE = "backup_profile"
        const val BACKUP_DECOY = "backup_decoy_done"
        const val BACKUP_DECOY_PROFILE = "backup_decoy_profile"
        const val REPROTECT_PROMPT_SHOWN_MS = "reprotect_prompt_shown_ms"
        const val PHOTO_AUTO = "photo_auto_download"
        const val PHOTO_GALLERY = "photo_save_gallery"
        const val AUTO_WIFI = 0
        const val AUTO_ANY = 1
        const val AUTO_MANUAL = 2
        const val ENTRY_VERSION = "profile_entry_version"
        const val PROFILE_PENDING = "profile_pending"
        const val CATALOG_LISTED = "catalog_listed"
        const val REGISTRATION_ID = "registration_id"
        const val NEXT_ONE_TIME_ID = "next_one_time_id"
        const val SIGNED_PREKEY_NEXT_ID = "signed_prekey_next_id"
        const val SIGNED_PREKEY_ROTATED_MS = "signed_prekey_rotated_ms"
        const val SIGNED_PREKEY_CURRENT_ID = "signed_prekey_current_id"
        const val SIGNED_PREKEY_PENDING = "signed_prekey_pending"
        const val RETIRED_SIGNED_PREKEYS = "signed_prekeys_retired"
        const val RETIRED_KYBER_PREKEYS = "kyber_prekeys_retired"
        const val NETWORK_PUB = "network_pub"
        const val OWN_INVITE_RECORD = "own_invite_record"
        const val OWN_INVITE_PROOF = "own_invite_proof"
        const val PREKEYS_LOW = "prekeys_low"
        const val PENDING_REFILLS = "prekeys_pending_owners"
        const val REFILL_TIMES = "prekeys_refill_times"
        const val REVOCATIONS_HANDLED = "revocations_handled"
        const val REKEY_REVOCATIONS = "rekey_revocations"
        const val REKEY_WAIT_OVER = "rekey_wait_over"
        const val DUPLICATE_LOSERS = "duplicate_losers"
        const val CONTACT_INVITERS = "contact_inviters"
    }
}

/** Settings must not depend on `security`; AppLock.DEFAULT_TIMEOUT_MS is the same value (D121: 1 min). */
private object AppLockDefaults { const val TIMEOUT_MS = 60_000L }
