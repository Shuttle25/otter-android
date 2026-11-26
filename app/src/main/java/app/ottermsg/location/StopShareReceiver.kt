package app.ottermsg.location

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.ottermsg.core.data.di.ApplicationScope
import app.ottermsg.core.data.location.LiveShares
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.logging.Level
import java.util.logging.Logger
import javax.inject.Inject

/** «Остановить» on the sharing notification: the service stops every own share, then itself. */
@AndroidEntryPoint
class StopShareReceiver : BroadcastReceiver() {
    @Inject lateinit var shares: LiveShares
    @Inject @ApplicationScope lateinit var appScope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        try {
            context.startService(LiveLocationService.stop(context)) // running in the foreground: allowed
        } catch (e: Exception) {
            // the service is gone already: stop the shares directly
            log.log(Level.INFO, "stop without the service", e)
            val pending = goAsync()
            appScope.launch { try { shares.stopAll() } finally { pending.finish() } }
        }
    }

    companion object {
        private val log = Logger.getLogger("StopShareReceiver")
        fun intent(c: Context): Intent = Intent(c, StopShareReceiver::class.java)
    }
}
