package app.ottermsg

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Configuration
import android.media.AudioManager
import app.ottermsg.core.data.calls.CallManager
import app.ottermsg.core.data.calls.CallState
import app.ottermsg.core.data.account.AccountRepository
import app.ottermsg.core.data.di.ApplicationScope
import app.ottermsg.core.data.invite.OnlineApi
import app.ottermsg.core.data.location.LiveShares
import app.ottermsg.feature.location.MapInit
import app.ottermsg.core.data.push.PushMonitor
import app.ottermsg.core.data.security.AppLock
import app.ottermsg.core.data.settings.Settings
import app.ottermsg.core.data.sync.ForegroundSync
import app.ottermsg.core.data.sync.ForegroundSyncObserver
import app.ottermsg.files.FileContentProvider
import app.ottermsg.files.LockGrants
import app.ottermsg.files.TransferWatcher
import app.ottermsg.notify.Channels
import app.ottermsg.notify.MessageNotifier
import app.ottermsg.push.PushAvailability
import app.ottermsg.push.WakeScheduler
import com.google.firebase.messaging.FirebaseMessaging
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class OtterApp : Application(), Configuration.Provider {
    @Inject lateinit var accounts: AccountRepository
    @Inject lateinit var foregroundSync: ForegroundSync
    @Inject @ApplicationScope lateinit var appScope: CoroutineScope
    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var settings: Settings
    @Inject lateinit var monitor: PushMonitor
    @Inject lateinit var wake: WakeScheduler
    @Inject lateinit var calls: dagger.Lazy<CallManager>
    @Inject lateinit var appLock: AppLock
    @Inject lateinit var notifier: dagger.Lazy<MessageNotifier>
    @Inject lateinit var liveShares: dagger.Lazy<LiveShares>
    @Inject lateinit var online: dagger.Lazy<OnlineApi>
    @Inject lateinit var transfers: dagger.Lazy<TransferWatcher>
    @Inject lateinit var sweeper: dagger.Lazy<app.ottermsg.core.data.media.MediaSweeper>

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        Channels.create(this)
        // Map pieces only from our node (D141, D144); MapLibre itself starts with the first map, not here.
        MapInit.configure { online.get().current() }
        // App lock (D121): read its state at once (MainActivity shows nothing until then), lock on leaving the screen.
        // D147: file grants follow the lock (LockGrants), never revoked while the viewer takes over.
        val grants = LockGrants(appLock) { FileContentProvider.revokeAll(this) }
        appScope.launch {
            appLock.init()
            grants.afterInit()
            var was = appLock.enabled.value
            // Turned on just now: notifications already shown may carry text and «Ответить».
            appLock.enabled.collect { on ->
                if (on && !was) { notifier.get().hideAll(); grants.turnedOn() }
                was = on
            }
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) = grants.onStop()
            override fun onStart(owner: LifecycleOwner) = grants.onStart()
        })
        // Sync while visible, once an account exists (loaded at start, or right after registration).
        appScope.launch(Dispatchers.Main) {
            accounts.account.filterNotNull().first()
            ProcessLifecycleOwner.get().lifecycle.addObserver(ForegroundSyncObserver(foregroundSync))
        }
        // A fresh process has no live-location service: own shares left on are stopped, never resumed (D142).
        appScope.launch {
            accounts.account.filterNotNull().first() // loaded below (or right after registration)
            liveShares.get().stopOrphans()
        }
        // D148: the transfer notification (and its lease) only while file parts move.
        appScope.launch { accounts.account.filterNotNull().first(); transfers.get().run() }
        // D147: leftovers of a killed send (strip copies, unreferenced parts), once per process
        appScope.launch { accounts.account.filterNotNull().first(); sweeper.get().sweep() }
        appScope.launch {
            val available = PushAvailability.check(this@OtterApp)
            settings.setPushAvailable(available)
            if (available && settings.googleWake())
                FirebaseMessaging.getInstance().token.addOnSuccessListener { t -> appScope.launch { settings.setPushToken(t) } }
            else if (available) FirebaseMessaging.getInstance().isAutoInitEnabled = false // wake-ups off (D94)
            // Background jobs only make sense with an account; then FAST/SAVER decides whether the 15-min check runs (D61).
            if (accounts.load() == null) accounts.account.filterNotNull().first()
            // Another call (GSM or another VoIP app) in progress: an incoming Otter call is answered BUSY (D80).
            val am = getSystemService(AudioManager::class.java)
            val manager = calls.get()
            manager.systemBusy = {
                am.mode == AudioManager.MODE_IN_CALL ||
                    (am.mode == AudioManager.MODE_IN_COMMUNICATION && manager.state.value == CallState.Idle)
            }
            monitor.observeMode().distinctUntilChanged().collect { wake.apply(it) }
        }
    }
}
