package app.ottermsg.feature.calls

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.outlined.DataSaverOn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ottermsg.core.data.calls.CallNotice
import app.ottermsg.core.ui.callLineText
import app.ottermsg.core.ui.components.OtterAvatar
import app.ottermsg.core.ui.theme.Dimens
import kotlin.math.roundToInt

private val HangUpRed = Color(0xFFC62828)
private val AcceptGreen = Color(0xFF2E7D32)

const val REMOTE_VIDEO_TAG = "call_remote_video"
const val LOCAL_VIDEO_TAG = "call_local_video"

/**
 * The call screen (D80, D128); [onAccept] and [onCamera] go through the activity (microphone / camera permission first).
 * [sinks] null: no renderers (the video layer stays empty).
 */
@Composable
fun CallRoute(vm: CallViewModel, sinks: VideoSinks?, pip: Boolean, onAccept: () -> Unit, onCamera: () -> Unit,
              onOpenSettings: () -> Unit, onUnlock: () -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val warn by vm.warnPeer.collectAsStateWithLifecycle()
    CallScreen(ui, onAccept = onAccept, onDecline = vm::decline, onHangUp = vm::hangUp, onMute = vm::toggleMute,
        onSpeaker = vm::toggleSpeaker, onCamera = onCamera, onSwitchCamera = vm::switchCamera, onSaver = vm::toggleSaver,
        onOpenSettings = onOpenSettings, onUnlock = onUnlock, pip = pip,
        remoteVideo = { m -> if (sinks != null) VideoView(sinks, remote = true, mirror = false, modifier = m) },
        localVideo = { m -> if (sinks != null) VideoView(sinks, remote = false, mirror = ui.video.mirrorLocal, modifier = m) })
    if (warn != null && !pip) {
        AlertDialog(
            onDismissRequest = vm::cancelCallBack,
            text = { Text(stringResource(R.string.call_no_push)) },
            confirmButton = { TextButton(onClick = vm::confirmCallBack) { Text(stringResource(R.string.call_anyway)) } },
            dismissButton = { TextButton(onClick = vm::cancelCallBack) { Text(stringResource(R.string.call_cancel)) } },
        )
    }
}

@Composable
fun statusText(s: CallStatus): String {
    val res = LocalResources.current
    return when (s) {
        CallStatus.None -> ""
        CallStatus.Dialing -> stringResource(R.string.call_status_dialing)
        CallStatus.Ringing -> stringResource(R.string.call_status_ringing)
        CallStatus.Incoming -> stringResource(R.string.call_status_incoming)
        CallStatus.Connecting -> stringResource(R.string.call_status_connecting)
        CallStatus.Reconnecting -> stringResource(R.string.call_status_reconnecting)
        is CallStatus.Timer -> timerText(s.seconds)
        is CallStatus.Ended -> callLineText(res, s.outcome.code, s.durationS)
        is CallStatus.Notice -> stringResource(if (s.notice == CallNotice.NotAvailable) R.string.call_not_available else R.string.call_offline)
    }
}

@Composable
fun CallScreen(
    ui: CallUi, onAccept: () -> Unit, onDecline: () -> Unit, onHangUp: () -> Unit, onMute: () -> Unit, onSpeaker: () -> Unit,
    onCamera: () -> Unit = {}, onSwitchCamera: () -> Unit = {}, onSaver: () -> Unit = {},
    onOpenSettings: () -> Unit = {}, onUnlock: () -> Unit = {}, pip: Boolean = false,
    remoteVideo: @Composable (Modifier) -> Unit = {}, localVideo: @Composable (Modifier) -> Unit = {},
) {
    val v = ui.video
    if (pip) { PipContent(ui, remoteVideo); return }
    val onVideo = v.showRemote
    val fg = if (onVideo) Color.White else MaterialTheme.colorScheme.onSurface
    val capColor = if (onVideo) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(Modifier.fillMaxSize(), color = if (onVideo) Color.Black else MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            if (onVideo) remoteVideo(Modifier.fillMaxSize().testTag(REMOTE_VIDEO_TAG))
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(Dimens.screenGutter), horizontalAlignment = Alignment.CenterHorizontally) {
                if (onVideo) {
                    Text(ui.name, style = MaterialTheme.typography.titleMedium, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(statusText(ui.status), style = MaterialTheme.typography.bodyMedium, color = fg,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    Spacer(Modifier.weight(1f))
                } else {
                    Spacer(Modifier.weight(1f))
                    if (ui.name.isNotEmpty()) OtterAvatar(ui.name, ui.seed, size = 96.dp)
                    Spacer(Modifier.height(Dimens.s24))
                    Text(ui.name, style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center, color = fg)
                    Spacer(Modifier.height(Dimens.s8))
                    Text(statusText(ui.status), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    Spacer(Modifier.weight(2f))
                }
                v.notice?.let { VideoNoticeRow(it, if (onVideo) Color.White else MaterialTheme.colorScheme.onSurfaceVariant, onOpenSettings, onUnlock) }
                if (ui.inCall) {
                    // D160 rule 5: the video buttons and the call buttons share one 3-column grid
                    val top = if (v.cameraButton != CameraButton.HIDDEN) videoCells(v, capColor, onVideo, onCamera, onSwitchCamera, onSaver) else emptyList()
                    ButtonGrid(top, listOf<@Composable () -> Unit>(
                        {
                            Captioned(capColor, onVideo, R.string.call_cap_mute, CAPTION_MUTE) {
                                FilledIconToggleButton(checked = ui.muted, onCheckedChange = { onMute() }, modifier = Modifier.size(64.dp)) {
                                    Icon(if (ui.muted) Icons.Filled.MicOff else Icons.Filled.Mic, stringResource(R.string.call_mute))
                                }
                            }
                        },
                        { Captioned(capColor, onVideo, R.string.call_cap_end, CAPTION_HANGUP) { RoundButton(Icons.Filled.CallEnd, stringResource(R.string.call_hang_up), HangUpRed, onHangUp) } },
                        {
                            Captioned(capColor, onVideo, R.string.call_cap_speaker, CAPTION_SPEAKER) {
                                FilledIconToggleButton(checked = ui.speaker, onCheckedChange = { onSpeaker() }, modifier = Modifier.size(64.dp)) {
                                    Icon(Icons.AutoMirrored.Filled.VolumeUp, stringResource(R.string.call_speaker))
                                }
                            }
                        },
                    ))
                } else Row(Modifier.fillMaxWidth().padding(bottom = Dimens.s32), horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically) {
                    if (ui.incoming) {
                        RoundButton(Icons.Filled.CallEnd, stringResource(R.string.call_decline), HangUpRed, onDecline)
                        RoundButton(Icons.Filled.Call, stringResource(R.string.call_accept), AcceptGreen, onAccept)
                    } else Box(Modifier.size(72.dp))
                }
            }
            if (v.showLocal) LocalTile(localVideo)
        }
    }
}

/**
 * Camera (disabled until the peer can do video, D127 + amendment A), switch (only while on) and the data saver: the top
 * row of the grid; without the switch its middle cell stays empty, so camera and saver stay over mute and speaker.
 */
private fun videoCells(v: VideoUi, capColor: Color, onVideo: Boolean, onCamera: () -> Unit, onSwitchCamera: () -> Unit, onSaver: () -> Unit): List<(@Composable () -> Unit)?> {
    val enabled = v.cameraButton != CameraButton.DISABLED
    return listOf<(@Composable () -> Unit)?>(
        {
            Captioned(capColor, onVideo, R.string.call_cap_camera, CAPTION_CAMERA) {
                FilledIconToggleButton(checked = v.cameraButton == CameraButton.ON, onCheckedChange = { onCamera() }, enabled = enabled,
                    modifier = Modifier.size(56.dp)) {
                    Icon(if (v.cameraButton == CameraButton.ON) Icons.Filled.Videocam else Icons.Filled.VideocamOff, stringResource(R.string.call_camera))
                }
            }
        },
        if (v.canSwitch) {
            {
                Captioned(capColor, onVideo, R.string.call_cap_switch, CAPTION_SWITCH) {
                    FilledIconButton(onClick = onSwitchCamera, modifier = Modifier.size(56.dp)) { Icon(Icons.Filled.Cameraswitch, stringResource(R.string.call_switch_camera)) }
                }
            }
        } else null,
        {
            Captioned(capColor, onVideo, R.string.call_cap_saver, CAPTION_SAVER) {
                FilledIconToggleButton(checked = v.saver, onCheckedChange = { onSaver() }, enabled = enabled, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Outlined.DataSaverOn, stringResource(R.string.call_saver))
                }
            }
        },
    )
}

internal const val CAPTION_CAMERA = "call_caption_camera"
internal const val CAPTION_SAVER = "call_caption_saver"
internal const val CAPTION_MUTE = "call_caption_mute"
internal const val CAPTION_HANGUP = "call_caption_hangup"
internal const val CAPTION_SPEAKER = "call_caption_speaker"
internal const val CAPTION_SWITCH = "call_caption_switch"
internal val CALL_CAPTION_TAGS = listOf(CAPTION_CAMERA, CAPTION_SAVER, CAPTION_MUTE, CAPTION_HANGUP, CAPTION_SPEAKER, CAPTION_SWITCH)

/**
 * A control with a 12 sp caption 4 dp under it (M18 F13). The button keeps its full contentDescription; the caption has
 * no semantics, so TalkBack reads one label.
 */
@Composable
private fun Captioned(color: Color, onVideo: Boolean, caption: Int, tag: String, button: @Composable () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        button()
        Spacer(Modifier.height(4.dp))
        val base = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp)
        // over video the caption is white with a soft shadow (light-theme onSurfaceVariant is <= 3.7:1 there)
        val style = if (onVideo) base.copy(shadow = Shadow(Color.Black.copy(alpha = .6f), blurRadius = 4f)) else base
        Text(stringResource(caption), style = style,
            color = color, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag(tag).clearAndSetSemantics {})
    }
}

/** D160 item 10: in a call, the buttons sit in one 3-column grid (cells `call_cell_0..5`); a hidden button leaves its cell empty. */
@Composable
private fun ButtonGrid(top: List<(@Composable () -> Unit)?>, bottom: List<@Composable () -> Unit>) {
    Column(Modifier.fillMaxWidth().padding(bottom = Dimens.s32), verticalArrangement = Arrangement.spacedBy(Dimens.s16)) {
        if (top.any { it != null }) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            top.forEachIndexed { i, c -> Box(Modifier.weight(1f).testTag("call_cell_$i"), contentAlignment = Alignment.Center) { c?.invoke() } }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            bottom.forEachIndexed { i, c -> Box(Modifier.weight(1f).testTag("call_cell_${i + 3}"), contentAlignment = Alignment.Center) { c() } }
        }
    }
}

@Composable
private fun VideoNoticeRow(n: VideoNotice, color: Color, onOpenSettings: () -> Unit, onUnlock: () -> Unit) {
    val text = when (n) {
        VideoNotice.OLD_PEER -> R.string.call_old_peer
        VideoNotice.NO_CAMERA -> R.string.call_no_camera
        VideoNotice.LOCKED -> R.string.call_video_locked
        VideoNotice.WEAK_LINK -> R.string.call_video_paused
    }
    Column(Modifier.fillMaxWidth().padding(bottom = Dimens.s8), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = color, textAlign = TextAlign.Center,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        when (n) {
            VideoNotice.NO_CAMERA -> TextButton(onClick = onOpenSettings) { Text(stringResource(R.string.call_open_settings)) }
            VideoNotice.LOCKED -> TextButton(onClick = onUnlock) { Text(stringResource(R.string.call_unlock)) }
            else -> {}
        }
    }
}

/** The local preview: 96×160 dp in the top-right corner, draggable inside the screen. */
@Composable
private fun BoxScope.LocalTile(localVideo: @Composable (Modifier) -> Unit) {
    val conf = LocalConfiguration.current
    val density = LocalDensity.current
    val maxX = with(density) { (conf.screenWidthDp.dp - 96.dp - 32.dp).toPx() }.coerceAtLeast(0f)
    val maxY = with(density) { (conf.screenHeightDp.dp - 160.dp - 32.dp).toPx() }.coerceAtLeast(0f)
    var offset by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(Dimens.s16)
        .offset { IntOffset(offset.x.roundToInt(), offset.y.roundToInt()) }
        .size(width = 96.dp, height = 160.dp).clip(RoundedCornerShape(12.dp))
        .pointerInput(Unit) {
            detectDragGestures { change, drag ->
                change.consume()
                offset = Offset((offset.x + drag.x).coerceIn(-maxX, 0f), (offset.y + drag.y).coerceIn(0f, maxY))
            }
        }
        .testTag(LOCAL_VIDEO_TAG)) { localVideo(Modifier.fillMaxSize()) }
}

/** Picture-in-picture: only the peer's video (or the avatar), no buttons (D128). */
@Composable
private fun PipContent(ui: CallUi, remoteVideo: @Composable (Modifier) -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        if (ui.video.showRemote) remoteVideo(Modifier.fillMaxSize().testTag(REMOTE_VIDEO_TAG))
        else if (ui.name.isNotEmpty()) OtterAvatar(ui.name, ui.seed, size = 56.dp)
    }
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, color: Color, onClick: () -> Unit) {
    FilledIconButton(onClick = onClick, modifier = Modifier.size(72.dp), shape = CircleShape,
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = color, contentColor = Color.White)) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(32.dp))
    }
}
