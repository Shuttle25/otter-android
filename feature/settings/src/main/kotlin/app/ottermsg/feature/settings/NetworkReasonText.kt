package app.ottermsg.feature.settings

import androidx.annotation.StringRes

/**
 * Human text for a connection-status reason. Waiting.reason values: "unreachable", "no endpoints", "connection lost",
 * "node broke a size limit" (the last always shows the oversized-message text). Netlog details / exception messages:
 * "limit: frame: N bytes > M", "limit: http: ...", "refused", "timeout", "tls".
 * Unknown text returns null: the screen then shows the masked raw text.
 */
@StringRes
fun reasonText(reason: String): Int? = when (reason) {
    "unreachable" -> R.string.network_reason_unreachable
    "refused" -> R.string.network_reason_refused
    "timeout" -> R.string.network_reason_timeout
    "tls" -> R.string.network_reason_tls
    "no endpoints" -> R.string.network_reason_no_endpoints
    "connection lost" -> R.string.network_reason_lost
    "node broke a size limit" -> R.string.network_reason_limit_frame
    else -> when {
        reason.startsWith("limit: frame") -> R.string.network_reason_limit_frame
        reason.startsWith("limit: http") -> R.string.network_reason_limit_http
        else -> null
    }
}
