package app.ottermsg.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class NetworkReasonTextTest {
    @Test fun knownCodesTranslated() {
        listOf("unreachable", "refused", "timeout", "tls", "limit: frame", "limit: http",
            "no endpoints", "connection lost", "node broke a size limit").forEach {
            assertNotNull(it, reasonText(it))
        }
        assertEquals(R.string.network_reason_unreachable, reasonText("unreachable"))
        assertEquals(R.string.network_reason_limit_http, reasonText("limit: http"))
    }

    @Test fun realSizeLimitStringsMatchByPrefix() {
        assertEquals(R.string.network_reason_limit_frame, reasonText("limit: frame: 5000000 bytes > 4194304"))
        assertEquals(R.string.network_reason_limit_http, reasonText("limit: http: 70000 bytes > 65536"))
    }

    @Test fun unknownCodeFallsBack() {
        assertNull(reasonText("failed to connect to /203.0.113.7 (port 443)"))
        assertNull(reasonText(""))
    }
}
