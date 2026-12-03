package app.ottermsg.feature.settings

import androidx.annotation.StringRes

/**
 * Human text for a connection-status reason code (ConnectionManager's `Waiting.reason`, the netlog outcome codes).
 * Unknown codes (an exception message, say) return null: the screen then shows the masked raw text.
 */
@StringRes
fun reasonText(reason: String): Int? = when (reason) {
    "unreachable" -> R.string.network_reason_unreachable
    "refused" -> R.string.network_reason_refused
    "timeout" -> R.string.network_reason_timeout
    "tls" -> R.string.network_reason_tls
    "limit: frame" -> R.string.network_reason_limit_frame
    "limit: http" -> R.string.network_reason_limit_http
    "no endpoints" -> R.string.network_reason_no_endpoints
    "connection lost" -> R.string.network_reason_lost
    "node broke a size limit" -> R.string.network_reason_limit_frame
    else -> null
}
