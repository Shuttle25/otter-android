package app.ottermsg.core.data.media

/** Is the current network unmetered (Wi-Fi-like)? Decides "Wi-Fi only" auto-download (D47). */
fun interface NetworkInfo { fun unmetered(): Boolean }
