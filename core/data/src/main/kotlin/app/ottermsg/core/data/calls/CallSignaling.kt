package app.ottermsg.core.data.calls

import app.ottermsg.core.data.Clock
import app.ottermsg.core.data.messaging.Outbox
import app.ottermsg.proto.v1.CallMessage
import app.ottermsg.proto.v1.Content
import app.ottermsg.proto.v1.ReceiptMessage
import com.google.protobuf.ByteString
import javax.inject.Inject
import javax.inject.Singleton

/** CallManager's signaling seam (CallSignaling in the app, a recorder in tests). */
interface CallTransport {
    suspend fun send(peer: ByteArray, msg: CallMessage)
    suspend fun delivered(peer: ByteArray, callId: ByteArray)
}

/** Call signaling over the ordinary Signal outbox (D78): no message row, so never kept for the 24 h resend. */
@Singleton
class CallSignaling @Inject constructor(private val outbox: Outbox, private val clock: Clock) : CallTransport {
    /**
     * 2-minute record expiry. Only an offer is urgent (its push wakes the callee): nodes count every urgent short-lived
     * envelope against the call-wake budget (D108), and the rest is fetched by a peer that is already awake — the callee
     * woken by the offer, the caller held online by the call lease. The camera state (CallMedia) and the add-video
     * re-offer are never urgent either (D125, amendment A: they must not use the call-wake budget).
     */
    override suspend fun send(peer: ByteArray, msg: CallMessage) {
        val now = clock.now()
        outbox.enqueue(peer, Content.newBuilder().setCall(msg).setSentMs(now).build(), messageLocalId = null,
            urgent = msg.kindCase == CallMessage.KindCase.OFFER && !msg.offer.addVideo, expiresMs = now + EXPIRY_MS)
    }

    /** DELIVERED for an offer: the caller switches «Соединение…» to «Звонит…». */
    override suspend fun delivered(peer: ByteArray, callId: ByteArray) {
        val now = clock.now()
        val r = ReceiptMessage.newBuilder().setType(ReceiptMessage.Type.DELIVERED).addMessageIds(ByteString.copyFrom(callId))
        outbox.enqueue(peer, Content.newBuilder().setReceipt(r).setSentMs(now).build(), messageLocalId = null,
            urgent = false, expiresMs = now + EXPIRY_MS)
    }

    companion object { const val EXPIRY_MS = 120_000L }
}
