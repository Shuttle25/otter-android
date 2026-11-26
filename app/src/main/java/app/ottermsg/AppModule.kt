package app.ottermsg

import app.ottermsg.core.data.di.AllowPlaintext
import app.ottermsg.core.data.news.InstalledVersion
import app.ottermsg.core.data.news.UpdateInstaller
import app.ottermsg.core.data.location.LiveShares
import app.ottermsg.core.data.location.SendTrigger
import app.ottermsg.feature.location.LiveLocationStarter
import app.ottermsg.feature.location.LiveShareStopper
import app.ottermsg.core.data.location.LocationSender
import app.ottermsg.location.LiveLocationService
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import app.ottermsg.core.data.push.PushTokenSource
import app.ottermsg.push.FirebasePushTokens
import app.ottermsg.push.WakeScheduler
import app.ottermsg.update.ApkInstaller
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    /** Plain ws:// endpoints only in debug builds; release apps drop WS_PLAIN from the manifest. */
    @Provides @AllowPlaintext fun allowPlaintext(): Boolean = BuildConfig.ALLOW_PLAINTEXT
    /** «Обновить» shows only for a newer versionCode (D68). */
    @Provides fun installedVersion(): InstalledVersion = InstalledVersion { BuildConfig.VERSION_CODE }
    @Provides fun updateInstaller(i: ApkInstaller): UpdateInstaller = i
    /** «Пробуждение через Google» deletes and re-fetches the FCM token (D94). */
    @Provides fun pushTokens(f: FirebasePushTokens): PushTokenSource = f
    /** D142: a queued live location update is sent by one expedited wake (no persistent connection). */
    @Provides fun sendTrigger(w: WakeScheduler): SendTrigger = SendTrigger { w.wakeNow() }
    /** The picker starts (or nudges) LiveLocationService after a live share started or one stopped (D142). */
    @Provides fun liveLocationStarter(@ApplicationContext c: Context, shares: LiveShares): LiveLocationStarter =
        LiveLocationStarter { LiveLocationService.start(c, shares) }
    /** The chat's sharing strip «Остановить»: stop the share, then let the service re-check (it ends with the last share). */
    @Provides fun liveShareStopper(sender: LocationSender, starter: LiveLocationStarter): LiveShareStopper =
        LiveShareStopper { id -> sender.stop(id); starter.start() }
}
