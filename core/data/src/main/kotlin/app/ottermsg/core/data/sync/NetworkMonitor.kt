package app.ottermsg.core.data.sync

/** Reports default-network switches (Wi-Fi ↔ mobile) while started by ForegroundSync (phone: ConnectivityManager callback in src/android). */
interface NetworkMonitor {
    fun start(onChange: () -> Unit)
    fun stop()
}
