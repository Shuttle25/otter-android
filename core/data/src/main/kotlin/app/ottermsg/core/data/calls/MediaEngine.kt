package app.ottermsg.core.data.calls

data class IceServerSpec(val urls: List<String>, val username: String, val password: String)
data class Candidate(val sdpMid: String, val mLineIndex: Int, val sdp: String)
enum class IcePhase { CONNECTED, LOST }
/** path: "relay-udp", "relay-tcp", "relay-tls" or "direct". */
data class PathInfo(val path: String, val rttMs: Long)

interface MediaListener {
    fun onIce(phase: IcePhase)
    fun onCandidate(c: Candidate) // only candidates found after the SDP was returned (trickle)
    /** Video frames from the peer started (true) or have stopped for ~2 s (false). */
    fun onRemoteVideo(active: Boolean)
    /** The open camera failed or Android took it away; the engine has stopped using it. */
    fun onCameraError()
}

/** WebRTC behind an interface so CallManager stays testable on the JVM (D76). One instance per call. */
interface MediaEngine {
    suspend fun open(servers: List<IceServerSpec>, relayOnly: Boolean, listener: MediaListener)
    suspend fun offer(restart: Boolean): String
    suspend fun answer(remoteOffer: String): String
    suspend fun applyAnswer(sdp: String)
    /** Only after the remote description is set (CallManager buffers until then). */
    fun addCandidates(c: List<Candidate>)
    fun setMuted(muted: Boolean)
    suspend fun path(): PathInfo?
    /** Caller, once, after the first answer: adds the track-less send-receive video transceiver; the next [offer] is
     *  the add-video re-offer (amendment A: the first offer never has a video section, old apps crash on one). */
    suspend fun addVideo()
    /** Opens (true) or closes (false) the camera; video is sent while it is on and not paused. CallManager calls
     *  it only for a StartCamera/StopCamera effect (D127). */
    suspend fun setCamera(on: Boolean)
    /** Stops (true) or resumes (false) sending video (`RtpSender.setTrack(null)` / the camera track). */
    suspend fun setPaused(paused: Boolean)
    /** Front ↔ back; the new side (true = front), or null when there is no camera to switch. */
    suspend fun switchCamera(): Boolean?
    /** The saver cap (true) or the normal cap (false), D126. */
    suspend fun setSaver(saver: Boolean)
    /** The last second's measurements; null before ICE connects. Also notices that remote frames stopped. */
    suspend fun stats(): MediaStats?
    /** After the add-video exchange: the peer negotiated a send-receive video section (app 0.12.0+). */
    fun peerVideo(): Boolean
    fun close()
    fun interface Factory { fun create(): MediaEngine }
}
