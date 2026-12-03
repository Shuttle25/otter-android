package app.ottermsg.core.data.news

import app.ottermsg.core.crypto.ManifestException
import app.ottermsg.core.crypto.ManifestVerifier
import app.ottermsg.core.data.settings.Settings
import app.ottermsg.core.database.dao.ManifestDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** [hasUpdate]: the news already holds an APK newer than the installed one («Обновить» is useful). */
data class Outdated(val hasUpdate: Boolean)

/**
 * Soft gate (D165): the latest stored manifest, if it verifies, names a `min_app_version`; below it the chat list shows
 * a strip. An unverifiable manifest is ignored; 0 means no minimum. The rest of the app works unchanged.
 */
@Singleton
class AppVersionGate @Inject constructor(
    private val manifests: ManifestDao, private val settings: Settings, private val installed: InstalledVersion,
    private val news: NewsRepository,
) {
    val outdated: Flow<Outdated?> = combine(manifests.observeLatest().map { m -> m?.let { minVersion(it.raw) } ?: 0 }, news.newestUpdateCode()) { min, apk ->
        val have = installed.code()
        if (min > have) Outdated(hasUpdate = apk > have) else null
    }.distinctUntilChanged()

    private suspend fun minVersion(raw: ByteArray): Int = try {
        ManifestVerifier.verify(raw, settings.networkPub(), 0, 0).minAppVersion
    } catch (e: ManifestException) { 0 } catch (e: IllegalStateException) { 0 } // not verifiable (or no network key yet)
}
