package app.ottermsg.feature.calls

import org.webrtc.EglBase
import org.webrtc.VideoSink
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where the call screen shows video (D128). One EGL context for the process (hardware encoders/decoders, the camera's
 * texture helper and both renderers share it); the engine writes frames to [local]/[remote], which the UI points at
 * its SurfaceViewRenderers while they exist.
 */
@Singleton
class VideoSinks @Inject constructor() {
    val egl: EglBase by lazy { EglBase.create() }
    @Volatile var local: VideoSink? = null
    @Volatile var remote: VideoSink? = null
}
