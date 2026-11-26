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
import app.ottermsg.core.data.location.Fix
import app.ottermsg.core.data.location.LiveShares
import app.ottermsg.core.data.location.PositionSource
import app.ottermsg.notify.Channels
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.takeWhile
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
    private var job: Job? = null
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        // every start via startForegroundService must reach startForeground in time
        try {
            val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
            ServiceCompat.startForeground(this, ID, notification(this), type)
        } catch (e: Exception) {
            // location permission gone (Android 14 checks it here): the shares cannot go on
            log.log(Level.WARNING, "location foreground refused", e)
            stopEverything()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP) stopEverything()
        else if (job == null) job = scope.launch { share() }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun share() {
        try {
            accounts.load() // every background entry point loads the account first (D61)
            if (shares.expire()) {
                // a ticker ends timed shares on time while standing still (no new fixes)
                val ticks = flow { while (true) { delay(TICK_MS); emit(null) } }
                merge(positions.fixes().map<Fix, Fix?> { it }, ticks)
                    .takeWhile { f -> if (f == null) shares.expire() else shares.onFix(f) }
                    .collect()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // no permission any more (SecurityException) or no position source: never share a frozen position
            log.log(Level.WARNING, "live location ended: ${e.javaClass.simpleName}") // never the coordinates
            shares.stopAll()
        }
        finish()
    }

    private fun stopEverything() {
        job?.cancel()
        job = scope.launch { shares.stopAll(); finish() }
    }

    private fun finish() {
        job = null
        if (stopSelfResult(lastStartId)) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        else job = scope.launch { share() } // started again meanwhile (a new share): go on
    }

    companion object {
        const val ID = Int.MAX_VALUE - 5
        const val ACTION_STOP = "app.ottermsg.location.STOP"
        private const val TICK_MS = 60_000L
        private val log = Logger.getLogger("LiveLocationService")

        /** Starts (or keeps) the service after an own live share started. */
        fun start(c: Context) = ContextCompat.startForegroundService(c, Intent(c, LiveLocationService::class.java))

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
