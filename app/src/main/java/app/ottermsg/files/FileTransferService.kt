package app.ottermsg.files

import android.app.Notification
import android.app.NotificationManager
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
import app.ottermsg.core.data.media.FileStore
import app.ottermsg.core.data.media.TransferLink
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.notify.Channels
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.math.roundToInt

/**
 * D148: a `dataSync` foreground service while FILE parts upload or download: «Отправка файла · 35 %» with the name and
 * «Отменить». It holds the `transfer` lease only while a part moves and stops as soon as none does (no keep-alive).
 * Offline parts never stall (no attempts), so a connection down for [OFFLINE_STOP_MS] also stops it and [parked] keeps
 * [TransferWatcher] from starting it again until the app comes to the foreground or the connection is back.
 * Started by [TransferWatcher]; not sticky.
 */
class FileTransferService : Service() {
    @EntryPoint @InstallIn(SingletonComponent::class)
    interface Deps { fun db(): OtterDatabase; fun fileStore(): FileStore; fun transferLink(): TransferLink }

    /** Test seam (Robolectric tests run on a plain Application without Hilt). */
    internal var deps: Deps? = null
    private val d by lazy { deps ?: EntryPointAccessors.fromApplication(applicationContext, Deps::class.java) }

    /** The first moving file as the notification shows it. */
    internal data class Shown(val localId: Long, val outgoing: Boolean, val name: String, val percent: Int)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var lastStartId = 0
    /** The last start got the dataSync type. */
    private var foreground = false
    private var holding = false
    /** The database answered at least once; [current] null then means nothing moves. */
    private var known = false
    private var current: Shown? = null
    /** stopSelf went out: nothing is posted any more. */
    private var stopping = false

    /** Test seam: how long the connection may stay down. */
    internal var offlineStopMs = OFFLINE_STOP_MS
    /** The connection stayed down for [offlineStopMs]: starts on their way finish at once. */
    private var downTooLong = false

    /** Test seam: startForeground with a type, or the no-type call (null). */
    internal var startForegroundCall: (Notification, Int?) -> Unit = { n, type ->
        if (type == null) startForeground(ID, n) else ServiceCompat.startForeground(this, ID, n, type)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        scope.launch { observe() }
        scope.launch { watchConnection() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (intent?.action == ACTION_CANCEL) {
            val id = intent.getLongExtra(EXTRA_LOCAL_ID, 0)
            if (id > 0) scope.launch { d.fileStore().cancel(id) }
            if (!foreground && known && current == null) finish()
            return START_NOT_STICKY
        }
        foreground = enterForeground()
        when {
            !foreground -> finish() // refused: transfers go on under the existing leases
            known && current == null -> finish()
            downTooLong -> finish()
            !holding -> { d.transferLink().acquire(); holding = true; running.value = true }
        }
        return START_NOT_STICKY
    }

    /** Android 14: the shortService fallback ran out. */
    @Deprecated("Android 15 calls the two-argument form")
    override fun onTimeout(startId: Int) = stopEverything()

    /** Android 15: the dataSync time limit ran out; stop at once, never an ANR. */
    override fun onTimeout(startId: Int, fgsType: Int) = stopEverything()

    override fun onDestroy() {
        release()
        running.value = false
        scope.cancel()
        super.onDestroy()
    }

    /** Not Online for [offlineStopMs] in a row: let the lease go and stay parked (owner rule: no phone keep-alive). */
    private suspend fun watchConnection() {
        d.transferLink().online().distinctUntilChanged().collectLatest { on ->
            downTooLong = false
            if (on) return@collectLatest
            delay(offlineStopMs)
            if (stopping) return@collectLatest
            log.info("connection down for $offlineStopMs ms: transfer lease released")
            downTooLong = true
            parked.value = true
            finish()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun observe() {
        d.db().attachmentDao().observeActiveFileTransfers()
            .map { parts -> parts.firstOrNull()?.messageLocalId }
            .distinctUntilChanged()
            .flatMapLatest { id ->
                if (id == null) flowOf(null)
                else d.fileStore().observeFile(id).map { ui ->
                    Shown(id, ui?.outgoing ?: false, ui?.name.orEmpty(), ((ui?.progress ?: 0f) * 100).roundToInt().coerceIn(0, 100))
                }
            }
            .distinctUntilChanged()
            .collect { show(it) }
    }

    private fun show(s: Shown?) {
        if (stopping) return
        known = true
        current = s
        if (s == null) { finish(); return }
        if (foreground) getSystemService(NotificationManager::class.java).notify(ID, notification(this, s))
    }

    /**
     * Every start via startForegroundService must reach startForeground, or stopping the service crashes the app. When
     * Android refuses dataSync (Android 15 time limit), the start is satisfied without it and the service stops at once:
     * Android 14+ with the permission-free shortService type, Android 8–13 with the no-type call. True only when the
     * dataSync type was accepted.
     */
    private fun enterForeground(): Boolean {
        val n = notification(this, current)
        val dataSync = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        try {
            startForegroundCall(n, dataSync)
            return true
        } catch (e: Exception) {
            log.log(Level.WARNING, "dataSync foreground refused", e)
        }
        val fallback = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE else null
        try { startForegroundCall(n, fallback) }
        catch (e: Exception) { log.log(Level.WARNING, "fallback foreground refused", e) }
        return false
    }

    private fun release() {
        if (!holding) return
        holding = false
        d.transferLink().release()
    }

    /** Nothing moves (or no foreground): drop the lease; a start still on its way keeps the service and re-checks. */
    private fun finish() {
        release()
        running.value = false
        if (stopSelfResult(lastStartId)) {
            stopping = true; foreground = false
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
    }

    private fun stopEverything() {
        release()
        running.value = false
        stopping = true; foreground = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        const val ID = Int.MAX_VALUE - 6
        /** D148: how long the connection may stay down before the service lets the lease go. */
        const val OFFLINE_STOP_MS = 60_000L

        /** Stopped because the connection stayed down; cleared on app foreground or when the connection is back. */
        internal val parked = MutableStateFlow(false)
        const val ACTION_CANCEL = "app.ottermsg.files.CANCEL"
        const val EXTRA_LOCAL_ID = "local_id"
        private val log = Logger.getLogger("FileTransferService")

        /** True while a service holds the lease; [TransferWatcher] starts one again when parts move without it. */
        internal val running = MutableStateFlow(false)

        /** Called by [TransferWatcher]; throws when Android refuses a background start. */
        fun start(c: Context) { ContextCompat.startForegroundService(c, Intent(c, FileTransferService::class.java)) }

        internal fun notification(c: Context, s: Shown?): Notification {
            val main = Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val open = PendingIntent.getActivity(c, 8, main, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val b = NotificationCompat.Builder(c, Channels.TRANSFERS).setSmallIcon(R.drawable.ic_stat_otter).setContentIntent(open)
                .setOngoing(true).setSilent(true).setOnlyAlertOnce(true).setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            if (s == null) return b.setContentTitle(c.getString(R.string.notif_channel_transfers)).setProgress(0, 0, true).build()
            val cancel = Intent(c, FileTransferService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_LOCAL_ID, s.localId)
            val pi = PendingIntent.getService(c, 9, cancel, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            return b.setContentTitle(c.getString(if (s.outgoing) R.string.transfer_upload else R.string.transfer_download, s.percent))
                .setContentText(s.name).setProgress(100, s.percent, false)
                .addAction(0, c.getString(R.string.transfer_cancel), pi).build()
        }
    }
}
