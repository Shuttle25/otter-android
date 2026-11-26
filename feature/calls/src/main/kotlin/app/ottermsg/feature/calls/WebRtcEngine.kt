package app.ottermsg.feature.calls

import android.content.Context
import app.ottermsg.core.data.calls.CallTimers
import app.ottermsg.core.data.calls.Candidate
import app.ottermsg.core.data.calls.IcePhase
import app.ottermsg.core.data.calls.IceServerSpec
import app.ottermsg.core.data.calls.MediaEngine
import app.ottermsg.core.data.calls.MediaListener
import app.ottermsg.core.data.calls.MediaStats
import app.ottermsg.core.data.calls.PathInfo
import app.ottermsg.core.data.calls.VideoProfile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RTCStatsReport
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer
import org.webrtc.VideoSink
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.logging.Logger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * WebRTC M150 engine (D76/D77, video D125–D128): Opus mono with DTX, unified plan, max-bundle (one ICE transport, one
 * TURN allocation), ICE policy RELAY when «Звонки только через сервер» is on. Video (amendment A): the first offer is
 * audio-only (an app before 0.12.0 crashes natively on a video section); the caller adds one track-less sendrecv video
 * transceiver with [addVideo] and re-offers once. Afterwards the camera is attached with RtpSender.setTrack and
 * detached with setTrack(null), never a new offer. One instance per call.
 */
class WebRtcEngine(
    private val context: Context,
    private val sinks: VideoSinks,
    /** false = behave like a 0.11 app (audio only, no video factories); Task 11's test plays an old peer with it. */
    private val video: Boolean = true,
    /** Tests: a frame source instead of the camera (front = which side was asked for). */
    private val capturers: ((front: Boolean) -> VideoCapturer?)? = null,
) : MediaEngine {
    private var factory: PeerConnectionFactory? = null
    private var adm: JavaAudioDeviceModule? = null
    private var source: AudioSource? = null
    @Volatile private var pc: PeerConnection? = null
    @Volatile private var track: AudioTrack? = null
    @Volatile private var listener: MediaListener? = null
    @Volatile private var trickle = false
    @Volatile private var gatheringDone: CompletableDeferred<Unit>? = null
    // ---- video (M10) ----
    @Volatile private var videoTx: RtpTransceiver? = null
    private var videoSource: VideoSource? = null
    @Volatile private var videoTrack: VideoTrack? = null
    private var capturer: VideoCapturer? = null
    private var textures: SurfaceTextureHelper? = null
    @Volatile private var remoteVideo: VideoTrack? = null
    @Volatile private var cameraOn = false
    @Volatile private var paused = false
    @Volatile private var saver = false
    @Volatile private var front = true
    @Volatile private var remoteActive = false
    @Volatile private var lastRemoteFrameNs = 0L
    private var lastSample: StatsSample? = null

    private val localSink = VideoSink { f -> sinks.local?.onFrame(f) }
    private val remoteSink = VideoSink { f ->
        lastRemoteFrameNs = System.nanoTime()
        if (!remoteActive) { remoteActive = true; listener?.onRemoteVideo(true) }
        sinks.remote?.onFrame(f)
    }
    private val cameraEvents = object : CameraVideoCapturer.CameraEventsHandler {
        override fun onCameraError(e: String?) { log.warning("camera error: $e"); if (cameraOn) listener?.onCameraError() }
        override fun onCameraDisconnected() { if (cameraOn) listener?.onCameraError() }
        override fun onCameraFreezed(e: String?) { log.warning("camera frozen: $e") }
        override fun onCameraOpening(name: String?) {}
        override fun onFirstFrameAvailable() {}
        override fun onCameraClosed() {}
    }

    override suspend fun open(servers: List<IceServerSpec>, relayOnly: Boolean, listener: MediaListener) = withContext(Dispatchers.Default) {
        init(context)
        this@WebRtcEngine.listener = listener
        val a = JavaAudioDeviceModule.builder(context)
            .setUseHardwareAcousticEchoCanceler(JavaAudioDeviceModule.isBuiltInAcousticEchoCancelerSupported())
            .setUseHardwareNoiseSuppressor(JavaAudioDeviceModule.isBuiltInNoiseSuppressorSupported())
            .setUseStereoInput(false).setUseStereoOutput(false)
            .createAudioDeviceModule().also { adm = it }
        val b = PeerConnectionFactory.builder().setAudioDeviceModule(a)
        if (video) {
            val egl = sinks.egl.eglBaseContext
            // hardware H.264/VP8 when the phone has it, software VP8 otherwise (D125); H.264 High off: baseline is safest
            b.setVideoEncoderFactory(DefaultVideoEncoderFactory(egl, true, false))
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl))
        }
        val f = b.createPeerConnectionFactory().also { factory = it }
        val ice = servers.map {
            PeerConnection.IceServer.builder(it.urls).setUsername(it.username).setPassword(it.password)
                // the node's TURN TLS certificate is not checked: media is DTLS-SRTP end to end and the
                // fingerprints travel only inside the Signal-encrypted offer/answer (D77)
                .setTlsCertPolicy(PeerConnection.TlsCertPolicy.TLS_CERT_POLICY_INSECURE_NO_CHECK)
                .createIceServer()
        }
        val cfg = PeerConnection.RTCConfiguration(ice).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            iceTransportsType = if (relayOnly) PeerConnection.IceTransportsType.RELAY else PeerConnection.IceTransportsType.ALL
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        val p = f.createPeerConnection(cfg, observer) ?: error("createPeerConnection failed")
        pc = p
        val s = f.createAudioSource(MediaConstraints()).also { source = it }
        val t = f.createAudioTrack("a0", s).also { track = it }
        p.addTrack(t, listOf("s0"))
        Unit
    }

    override suspend fun addVideo() = withContext(Dispatchers.Default) {
        val p = checkNotNull(pc)
        // the video section stays for ICE restarts (no renegotiation for the camera)
        if (video && videoTx == null) videoTx = p.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,
            RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_RECV, listOf("s0")))
        attachRemote()
    }

    override suspend fun offer(restart: Boolean): String {
        val p = checkNotNull(pc)
        if (restart) p.restartIce()
        // a re-offer within the connected call (add-video) needs no new candidates: the bundled transport exists
        val gather = restart || p.remoteDescription == null
        val sdp = suspendSdp { p.createOffer(it, MediaConstraints()) }
        return setLocalAndGather(p, SessionDescription(sdp.type, tuneOpus(sdp.description)), gather)
    }

    override suspend fun answer(remoteOffer: String): String {
        val p = checkNotNull(pc)
        // first offer, or an ICE restart (new ufrag): wait for candidates; the add-video re-offer keeps the transport
        val gather = p.remoteDescription?.description?.let { iceUfrag(it) != iceUfrag(remoteOffer) } ?: true
        suspendSet { p.setRemoteDescription(it, SessionDescription(SessionDescription.Type.OFFER, remoteOffer)) }
        // M10: the add-video re-offer's video section created its own transceiver (JSEP matches only addTrack ones):
        // make it sendrecv. A first offer never has a video section (amendment A) → no transceiver yet.
        if (video && videoTx == null) videoTx = p.transceivers.firstOrNull {
            it.mediaType == MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO && !it.isStopped
        }?.also { it.setDirection(RtpTransceiver.RtpTransceiverDirection.SEND_RECV) }
        attachRemote()
        val sdp = suspendSdp { p.createAnswer(it, MediaConstraints()) }
        val local = setLocalAndGather(p, SessionDescription(sdp.type, tuneOpus(sdp.description)), gather)
        applyCaps()
        return local
    }

    override suspend fun applyAnswer(sdp: String) {
        val p = checkNotNull(pc)
        suspendSet { p.setRemoteDescription(it, SessionDescription(SessionDescription.Type.ANSWER, sdp)) }
        attachRemote()
        applyCaps()
    }

    override fun addCandidates(c: List<Candidate>) { c.forEach { pc?.addIceCandidate(IceCandidate(it.sdpMid, it.mLineIndex, it.sdp)) } }
    override fun setMuted(muted: Boolean) { track?.setEnabled(!muted) }

    /** After the add-video exchange only sendrecv means video works (null/inactive/recvonly: it does not). */
    override fun peerVideo(): Boolean = videoTx?.currentDirection == RtpTransceiver.RtpTransceiverDirection.SEND_RECV

    override suspend fun setCamera(on: Boolean) = withContext(Dispatchers.Default) {
        if (on == cameraOn) return@withContext
        if (on) startCamera() else stopCamera()
    }

    override suspend fun setPaused(paused: Boolean) = withContext(Dispatchers.Default) {
        this@WebRtcEngine.paused = paused
        applySending()
    }

    override suspend fun setSaver(saver: Boolean) = withContext(Dispatchers.Default) {
        this@WebRtcEngine.saver = saver
        val prof = VideoProfile.of(saver)
        if (cameraOn) {
            videoSource?.adaptOutputFormat(prof.width, prof.height, prof.fps)
            runCatching { capturer?.changeCaptureFormat(prof.width, prof.height, prof.fps) }
        }
        applyCaps()
    }

    override suspend fun switchCamera(): Boolean? {
        val cap = capturer as? CameraVideoCapturer ?: return null
        return suspendCancellableCoroutine { cont ->
            cap.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
                override fun onCameraSwitchDone(isFront: Boolean) { front = isFront; if (cont.isActive) cont.resume(isFront) }
                override fun onCameraSwitchError(e: String?) { log.warning("switch failed: $e"); if (cont.isActive) cont.resume(null) }
            })
        }
    }

    override suspend fun stats(): MediaStats? {
        val p = pc ?: return null
        val report = suspendCancellableCoroutine<RTCStatsReport> { cont -> p.getStats { r -> if (cont.isActive) cont.resume(r) } }
        val (st, sample) = parseMediaStats(report.statsMap, lastSample, System.nanoTime() / 1_000_000)
        lastSample = sample
        if (remoteActive && System.nanoTime() - lastRemoteFrameNs > REMOTE_IDLE_NS) {
            remoteActive = false
            listener?.onRemoteVideo(false)
        }
        return st
    }

    override suspend fun path(): PathInfo? = suspendCancellableCoroutine { cont ->
        val p = pc ?: return@suspendCancellableCoroutine cont.resume(null)
        p.getStats { report ->
            val stats = report.statsMap
            val pair = stats.values.firstOrNull {
                it.type == "candidate-pair" && it.members["nominated"] == true && it.members["state"] == "succeeded"
            }
            val local = pair?.let { stats[it.members["localCandidateId"] as? String] }
            val path = when {
                local == null -> null
                local.members["candidateType"] == "relay" -> "relay-" + ((local.members["relayProtocol"] as? String) ?: "udp")
                else -> "direct"
            }
            val rtt = ((pair?.members?.get("currentRoundTripTime") as? Double) ?: 0.0) * 1000
            if (cont.isActive) cont.resume(path?.let { PathInfo(it, rtt.toLong()) })
        }
    }

    override fun close() {
        listener = null; trickle = false
        cameraOn = false
        val cap = capturer; capturer = null
        runCatching { cap?.stopCapture() }; runCatching { cap?.dispose() }
        runCatching { remoteVideo?.removeSink(remoteSink) }; remoteVideo = null
        runCatching { videoTrack?.removeSink(localSink) }
        runCatching { pc?.dispose() }; pc = null; videoTx = null // also disposes the audio sender's track
        track = null
        runCatching { videoTrack?.dispose() }; videoTrack = null  // ours: setTrack(…, takeOwnership = false)
        runCatching { videoSource?.dispose() }; videoSource = null
        runCatching { textures?.dispose() }; textures = null
        runCatching { source?.dispose() }; source = null
        runCatching { factory?.dispose() }; factory = null
        runCatching { adm?.release() }; adm = null
        remoteActive = false; lastSample = null
    }

    // ---- video internals ----

    private fun startCamera() {
        val f = factory ?: return
        val cap = capturers?.invoke(front) ?: cameraCapturer(front)
        if (cap == null) { listener?.onCameraError(); return }
        val src = videoSource ?: f.createVideoSource(false).also { videoSource = it }
        val tex = textures ?: SurfaceTextureHelper.create("otter-camera", sinks.egl.eglBaseContext).also { textures = it }
        cap.initialize(tex, context.applicationContext, src.capturerObserver)
        val prof = VideoProfile.of(saver)
        src.adaptOutputFormat(prof.width, prof.height, prof.fps)
        cap.startCapture(prof.width, prof.height, prof.fps)
        if (videoTrack == null) videoTrack = f.createVideoTrack("v0", src).also { it.addSink(localSink) }
        capturer = cap
        cameraOn = true
        applySending()
        applyCaps()
    }

    private fun stopCamera() {
        cameraOn = false
        applySending()
        val cap = capturer; capturer = null
        runCatching { cap?.stopCapture() }
        runCatching { cap?.dispose() }
    }

    /** The front camera (or the back one, or any) by name; null when the phone has no camera. */
    private fun cameraCapturer(wantFront: Boolean): CameraVideoCapturer? {
        val e = Camera2Enumerator(context)
        val names = e.deviceNames
        val name = names.firstOrNull { if (wantFront) e.isFrontFacing(it) else e.isBackFacing(it) } ?: names.firstOrNull() ?: return null
        front = e.isFrontFacing(name)
        return e.createCapturer(name, cameraEvents)
    }

    /** Video RTP flows only while the camera is on and not paused (D125: setTrack, no renegotiation). */
    private fun applySending() {
        val s = videoTx?.sender ?: return
        s.setTrack(if (cameraOn && !paused) videoTrack else null, false)
    }

    /** The cap (D126) on the sender's encoding; WebRTC's congestion control adapts below it. */
    private fun applyCaps() {
        val s = videoTx?.sender ?: return
        val prof = VideoProfile.of(saver)
        val params = s.parameters
        if (params.encodings.isEmpty()) return
        params.encodings.forEach { it.maxBitrateBps = prof.maxBitrateBps; it.maxFramerate = prof.fps; it.scaleResolutionDownBy = 1.0 }
        if (!s.setParameters(params)) log.warning("video caps not applied")
    }

    private fun attachRemote() {
        val t = videoTx?.receiver?.track() as? VideoTrack ?: return
        if (remoteVideo === t) return
        remoteVideo?.removeSink(remoteSink)
        t.addSink(remoteSink)
        remoteVideo = t
    }

    /** Sets the local description and waits ≤ 2 s for candidates (D81) when [gather]; later ones are trickled. */
    private suspend fun setLocalAndGather(p: PeerConnection, sdp: SessionDescription, gather: Boolean = true): String {
        trickle = false
        gatheringDone = CompletableDeferred()
        suspendSet { p.setLocalDescription(it, sdp) }
        if (gather) withTimeoutOrNull(CallTimers.GATHER_MS) { gatheringDone?.await() }
        trickle = true
        return p.localDescription.description // includes the candidates gathered so far
    }

    private val observer = object : PeerConnection.Observer {
        override fun onIceCandidate(c: IceCandidate) { if (trickle) listener?.onCandidate(Candidate(c.sdpMid, c.sdpMLineIndex, c.sdp)) }
        override fun onIceGatheringChange(s: PeerConnection.IceGatheringState) {
            if (s == PeerConnection.IceGatheringState.COMPLETE) gatheringDone?.complete(Unit)
        }
        override fun onIceConnectionChange(s: PeerConnection.IceConnectionState) {
            when (s) {
                PeerConnection.IceConnectionState.CONNECTED, PeerConnection.IceConnectionState.COMPLETED -> listener?.onIce(IcePhase.CONNECTED)
                PeerConnection.IceConnectionState.DISCONNECTED, PeerConnection.IceConnectionState.FAILED -> listener?.onIce(IcePhase.LOST)
                else -> {}
            }
        }
        override fun onSignalingChange(s: PeerConnection.SignalingState) {}
        override fun onIceConnectionReceivingChange(b: Boolean) {}
        override fun onIceCandidatesRemoved(c: Array<out IceCandidate>) {}
        override fun onAddStream(s: MediaStream) {}
        override fun onRemoveStream(s: MediaStream) {}
        override fun onDataChannel(d: DataChannel) {}
        override fun onRenegotiationNeeded() {} // setTrack never needs it; the camera never renegotiates (D125)
    }

    private suspend fun suspendSdp(block: (SdpObserver) -> Unit): SessionDescription = suspendCancellableCoroutine { cont ->
        block(object : SdpObserver {
            override fun onCreateSuccess(d: SessionDescription) { if (cont.isActive) cont.resume(d) }
            override fun onCreateFailure(e: String?) { if (cont.isActive) cont.resumeWithException(IllegalStateException(e)) }
            override fun onSetSuccess() {}
            override fun onSetFailure(e: String?) {}
        })
    }

    private suspend fun suspendSet(block: (SdpObserver) -> Unit): Unit = suspendCancellableCoroutine { cont ->
        block(object : SdpObserver {
            override fun onCreateSuccess(d: SessionDescription) {}
            override fun onCreateFailure(e: String?) {}
            override fun onSetSuccess() { if (cont.isActive) cont.resume(Unit) }
            override fun onSetFailure(e: String?) { if (cont.isActive) cont.resumeWithException(IllegalStateException(e)) }
        })
    }

    companion object {
        private fun iceUfrag(sdp: String): String? =
            sdp.lineSequence().firstOrNull { it.startsWith("a=ice-ufrag:") }?.trim()

        /** No remote frame for this long → onRemoteVideo(false) (checked in [stats], once a second). */
        private const val REMOTE_IDLE_NS = 2_000_000_000L
        private val log = Logger.getLogger("WebRtcEngine")
        @Volatile private var initialized = false
        @Synchronized fun init(context: Context) {
            if (initialized) return
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions())
            initialized = true
        }
    }
}
