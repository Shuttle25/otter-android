package app.ottermsg.location

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.ottermsg.MainActivity
import app.ottermsg.R
import app.ottermsg.core.data.account.AccountRepository
import app.ottermsg.core.data.location.LiveShareLoop
import app.ottermsg.core.data.location.LiveShares
import app.ottermsg.core.data.location.PositionSource
import app.ottermsg.notify.Channels
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.logging.Level
import java.util.logging.Logger
import javax.inject.Inject

/**
 * Our live location shares while at least one is on (D142): a `location` foreground service with «Вы делитесь
 * местоположением · Остановить». Each fix goes to [LiveShares] (update policy → outbox → one wake); it opens no connection
 * of its own and keeps none. Not sticky: after process death the share is stopped at the next start, never resumed.
 */
@AndroidEntryPoint
class LiveLocationService : Service() {
    @Inject lateinit var shares: LiveShares
    @Inject lateinit var positions: PositionSource
    @Inject lateinit var accounts: AccountRepository

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val loop by lazy { LiveShareLoop(shares, positions) }
    private var job: Job? = null
    private var lastStartId = 0
    /** The last start got the location type; under the shortService fallback the loop never runs (3-min limit). */
    private var locationForeground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        locationForeground = enterForeground()
        if (!locationForeground) {
            stopEverything() // foreground (if any) only with the permission-free shortService type, removed when done
            return START_NOT_STICKY
        }
        when {
            intent?.action == ACTION_STOP -> stopEverything()
            job == null -> job = scope.launch { share() } // only reached with the location type
            else -> loop.nudge() // a share started or stopped: re-check at once
        }
        return START_NOT_STICKY
    }

    /** The shortService fallback ran out (Android 14): stop at once, never an ANR. */
    @Deprecated("Android 15 calls the two-argument form")
    override fun onTimeout(startId: Int) = stopEverything()

    override fun onTimeout(startId: Int, fgsType: Int) = stopEverything()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /**
     * Every start via startForegroundService must reach startForeground, or stopping the service crashes the app.
     * Android 14+ refuses the location type without the permission: then the permission-free shortService type
     * satisfies the start and the service stops at once. True only when the location type was accepted.
     */
    private fun enterForeground(): Boolean {
        val n = notification(this)
        val location = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        try {
            ServiceCompat.startForeground(this, ID, n, location)
            return true
        } catch (e: Exception) {
            log.log(Level.WARNING, "location foreground refused", e)
        }
        if (Build.VERSION.SDK_INT >= 34) {
            try { ServiceCompat.startForeground(this, ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE) }
            catch (e: Exception) { log.log(Level.WARNING, "shortService foreground refused", e) }
        }
        return false
    }

    private suspend fun share() {
        accounts.load() // every background entry point loads the account first (D61)
        loop.run()
        finish()
    }

    private fun stopEverything() {
        loop.takeNudge() // earlier starts are answered by this stop; only a start after it may relaunch
        job?.cancel()
        job = scope.launch { shares.stopAll(); finish() }
    }

    /** Runs on the main thread with no suspension after the loop's last check, so no start can slip in between. */
    private fun finish() {
        job = null
        // a share started meanwhile: go on, but only in the location foreground type
        if (loop.takeNudge() && locationForeground) { job = scope.launch { share() }; return }
        // a start still on its way keeps the service: its onStartCommand enters the foreground again and relaunches
        if (stopSelfResult(lastStartId)) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }

    companion object {
        const val ID = Int.MAX_VALUE - 5
        const val ACTION_STOP = "app.ottermsg.location.STOP"
        private val log = Logger.getLogger("LiveLocationService")

        /**
         * Starts the service after an own live share started, or nudges a running one to re-check the shares (also
         * after a single share stopped). Without the location permission, or when Android refuses the start (app in
         * the background), every own share is stopped and the result is false.
         */
        suspend fun start(c: Context, shares: LiveShares): Boolean = start(c) { shares.stopAll() }

        internal suspend fun start(c: Context, refused: suspend () -> Unit): Boolean {
            val started = PositionSources.hasPermission(c) && try {
                ContextCompat.startForegroundService(c, Intent(c, LiveLocationService::class.java))
                true
            } catch (e: IllegalStateException) { // ForegroundServiceStartNotAllowedException (Android 12+) is one
                log.log(Level.WARNING, "live location service not started", e); false
            } catch (e: SecurityException) {
                log.log(Level.WARNING, "live location service not started", e); false
            }
            if (!started) refused()
            return started
        }

        /** «Остановить»: stops every own share, then the service. */
        fun stop(c: Context): Intent = Intent(c, LiveLocationService::class.java).setAction(ACTION_STOP)

        fun notification(c: Context): Notification {
            val main = Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val open = PendingIntent.getActivity(c, 6, main, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val stop = PendingIntent.getBroadcast(c, 7, StopShareReceiver.intent(c), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            return NotificationCompat.Builder(c, Channels.LOCATION).setSmallIcon(R.drawable.ic_stat_otter)
                .setContentTitle(c.getString(R.string.location_sharing_title)).setContentIntent(open)
                .setOngoing(true).setSilent(true).setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(0, c.getString(R.string.location_stop), stop).build()
        }
    }
}
