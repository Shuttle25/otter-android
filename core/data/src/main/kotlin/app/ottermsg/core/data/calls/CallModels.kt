package app.ottermsg.core.data.calls

/** 16-byte call id as lowercase hex; hex order == unsigned bytewise order (glare rule, D78). */
@JvmInline
value class CallId(val hex: String) : Comparable<CallId> {
    override fun compareTo(other: CallId): Int = hex.compareTo(other.hex)
    fun bytes(): ByteArray = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    companion object {
        fun of(b: ByteArray) = CallId(b.joinToString("") { "%02x".format(it) })
        fun random(): CallId = of(ByteArray(16).also(java.security.SecureRandom()::nextBytes))
    }
}

data class Peer(val userId: List<Byte>, val name: String) {
    val id: ByteArray get() = userId.toByteArray()
    companion object { fun of(id: ByteArray, name: String) = Peer(id.toList(), name) }
}

enum class HangupReason { NORMAL, BUSY, DECLINED, TIMEOUT, FAILED }

/** Stored in messages.call_outcome (kind CALL); codes are persisted — never renumber. */
enum class CallOutcome(val code: Int) {
    OUTGOING(1), INCOMING(2), MISSED(3), DECLINED(4), NO_ANSWER(5), BUSY(6), FAILED(7);
    companion object { fun of(code: Int) = entries.firstOrNull { it.code == code } }
}

object CallTimers { // D81
    const val RING_MS = 45_000L
    const val ICE_CONNECT_MS = 15_000L
    const val ICE_RESTART_MS = 20_000L
    const val GATHER_MS = 2_000L
    /** Caller: no answer to the add-video re-offer within this → the peer cannot do video (amendment A). The callee
     *  waits twice as long for that re-offer after answering (it starts only when the caller has our answer). */
    const val ADD_VIDEO_MS = 10_000L
    /** Login allows ±5 min (D52); an offer dated further ahead is not trusted to be fresh (D108). */
    const val MAX_SKEW_MS = 5 * 60_000L
}

/** Video caps (D126): set with the RtpSender encoding and the capture format; WebRTC adapts down from there. */
data class VideoProfile(val width: Int, val height: Int, val fps: Int, val maxBitrateBps: Int) {
    companion object {
        val NORMAL = VideoProfile(1280, 720, 30, 1_500_000)
        val SAVER = VideoProfile(640, 360, 20, 500_000)
        fun of(saver: Boolean) = if (saver) SAVER else NORMAL
    }
}

/** One second of measurements from the engine (bit rates are deltas since the previous call). */
data class MediaStats(
    /** Congestion controller's estimate for this connection; null before ICE has a selected pair. */
    val availableOutgoingKbps: Long?,
    val sentVideoKbps: Long, val receivedVideoKbps: Long,
    val sentWidth: Int, val sentHeight: Int, val receivedWidth: Int, val receivedHeight: Int,
)

/** The peer's last CallMedia of this call. */
data class RemoteMedia(val cameraOn: Boolean, val paused: Boolean)

/** Camera and video of the current call (D125–D127). Reset when the call ends (only [hidden] survives). */
data class VideoState(
    /** null until the add-video exchange shows it (amendment A); false: the peer's app is older than 0.12.0, or the
     *  exchange did not finish in time. */
    val peerVideo: Boolean? = null,
    val cameraOn: Boolean = false,
    val front: Boolean = true,
    val saver: Boolean = false,
    /** Sending stopped by the weak-link watchdog; the camera and the local preview stay on. */
    val netPaused: Boolean = false,
    /** The call screen is not visible (screen off, background without PiP, lock screen): sending stopped. */
    val hidden: Boolean = false,
    val cameraDenied: Boolean = false,
    val remote: RemoteMedia? = null,
    /** Video frames from the peer are arriving (MediaListener.onRemoteVideo). */
    val remoteFrames: Boolean = false,
) {
    val sending: Boolean get() = cameraOn && !netPaused && !hidden
    /** Frames arrive and the peer's last CallMedia (if any yet — it may be late) says on and not paused. */
    val showRemote: Boolean get() = remoteFrames && (remote?.let { it.cameraOn && !it.paused } ?: true)
    /** «Видео приостановлено: слабая связь» on both screens. */
    val weakLink: Boolean get() = netPaused || remote?.paused == true
}

sealed interface CallState {
    data object Idle : CallState
    data class Outgoing(val id: CallId, val peer: Peer, val ringing: Boolean, val sinceMs: Long) : CallState
    data class Incoming(val id: CallId, val peer: Peer, val offerSdp: String, val sinceMs: Long) : CallState
    data class Connecting(val id: CallId, val peer: Peer, val outgoing: Boolean, val sinceMs: Long) : CallState
    data class Active(val id: CallId, val peer: Peer, val outgoing: Boolean, val startMs: Long,
                      val lostSinceMs: Long? = null, val restarted: Boolean = false) : CallState
}

sealed interface CallEvent {
    val nowMs: Long
    data class Dial(val id: CallId, val peer: Peer, override val nowMs: Long) : CallEvent
    data class OfferDelivered(val id: CallId, override val nowMs: Long) : CallEvent
    /** [video]: the caller's app can do video (0.12+); [addVideo]: the re-offer that adds the video section (amendment A). */
    data class RemoteOffer(val id: CallId, val peer: Peer, val sdp: String, val restart: Boolean, val createdMs: Long,
                           val systemBusy: Boolean, override val nowMs: Long,
                           val video: Boolean = false, val addVideo: Boolean = false) : CallEvent
    /** [video]: the answerer's app can do video (0.12+). */
    data class RemoteAnswer(val id: CallId, val sdp: String, override val nowMs: Long, val video: Boolean = false) : CallEvent
    data class RemoteHangup(val id: CallId, val reason: HangupReason, override val nowMs: Long) : CallEvent
    data class Accept(override val nowMs: Long) : CallEvent
    data class Decline(override val nowMs: Long) : CallEvent
    data class HangUp(override val nowMs: Long) : CallEvent
    data class IceConnected(override val nowMs: Long) : CallEvent
    data class IceLost(override val nowMs: Long) : CallEvent
    data class Tick(override val nowMs: Long) : CallEvent
    /** The local user tapped the camera button. The ONLY event that may start the camera (D127). */
    data class UserCamera(val on: Boolean, override val nowMs: Long) : CallEvent
    data class UserSwitchCamera(override val nowMs: Long) : CallEvent
    /** «Экономить трафик»: the Settings default at call start, or the in-call button. */
    data class SaverChanged(val on: Boolean, override val nowMs: Long) : CallEvent
    data class CameraDenied(override val nowMs: Long) : CallEvent
    /** The open camera failed or Android took it away. */
    data class CameraFailed(override val nowMs: Long) : CallEvent
    data class CameraSwitched(val front: Boolean, override val nowMs: Long) : CallEvent
    /** After the offer/answer exchange: can the peer do video (app 0.12.0+)? */
    data class PeerVideo(val capable: Boolean, override val nowMs: Long) : CallEvent
    /** CallMedia from the peer. */
    data class RemoteCamera(val id: CallId, val cameraOn: Boolean, val paused: Boolean, override val nowMs: Long) : CallEvent
    data class RemoteVideo(val active: Boolean, override val nowMs: Long) : CallEvent
    /** Call screen visible and unlocked (PiP counts as visible). */
    data class ScreenVisible(val visible: Boolean, override val nowMs: Long) : CallEvent
    /** Once a second while the camera is on: the engine's available outgoing bit rate (null = unknown). */
    data class Bandwidth(val availableKbps: Long?, override val nowMs: Long) : CallEvent
}

sealed interface CallEffect {
    /** [addVideo]: add the video transceiver, then re-offer (caller only, once, after the first answer). */
    data class SendOffer(val id: CallId, val peer: Peer, val restart: Boolean, val addVideo: Boolean = false) : CallEffect
    /** [addVideo]: answers the add-video re-offer; afterwards the engine tells whether video was negotiated. */
    data class SendAnswer(val id: CallId, val peer: Peer, val offerSdp: String, val addVideo: Boolean = false) : CallEffect
    /** [addVideo]: the answer to our add-video re-offer; afterwards the engine tells whether video was negotiated. */
    data class ApplyAnswer(val sdp: String, val addVideo: Boolean = false) : CallEffect
    data class SendHangup(val id: CallId, val peer: Peer, val reason: HangupReason) : CallEffect
    data class Line(val peer: Peer, val outcome: CallOutcome, val durationS: Long, val atMs: Long) : CallEffect
    data class Missed(val peer: Peer, val atMs: Long) : CallEffect
    data class Ended(val outcome: CallOutcome) : CallEffect
    data object Release : CallEffect
    /** Open the camera. Emitted ONLY for CallEvent.UserCamera(on = true) (D127; VideoPrivacyTest). */
    data object StartCamera : CallEffect
    data object StopCamera : CallEffect
    data object SwitchCamera : CallEffect
    /** Stop (true) or resume (false) sending video; the camera stays open. */
    data class SetVideoPaused(val paused: Boolean) : CallEffect
    data class ApplySaver(val saver: Boolean) : CallEffect
    data class SendMedia(val id: CallId, val peer: Peer, val cameraOn: Boolean, val paused: Boolean) : CallEffect
}
