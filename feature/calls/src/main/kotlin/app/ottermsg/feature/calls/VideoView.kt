package app.ottermsg.feature.calls

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer

/** A WebRTC renderer for the peer's video ([remote]) or the local preview; registers itself in [sinks] while shown. */
@Composable
fun VideoView(sinks: VideoSinks, remote: Boolean, mirror: Boolean, modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            SurfaceViewRenderer(ctx).apply {
                init(sinks.egl.eglBaseContext, null)
                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                setEnableHardwareScaler(true)
                if (!remote) setZOrderMediaOverlay(true) // the tile is drawn above the full-screen remote surface
                if (remote) sinks.remote = this else sinks.local = this
            }
        },
        update = { it.setMirror(mirror) },
        onRelease = { r ->
            if (remote) { if (sinks.remote === r) sinks.remote = null } else if (sinks.local === r) sinks.local = null
            r.release()
        },
    )
}
