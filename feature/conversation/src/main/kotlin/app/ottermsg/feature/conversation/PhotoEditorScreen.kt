package app.ottermsg.feature.conversation

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateLeft
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.ottermsg.core.data.media.CropGeometry
import app.ottermsg.core.data.media.CropGeometry.Handle
import app.ottermsg.core.data.media.PhotoEdit
import app.ottermsg.core.ui.theme.Dimens
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

const val PHOTO_EDITOR_TAG = "photo_editor"
const val PHOTO_EDITOR_CANVAS_TAG = "photo_editor_canvas"
const val PHOTO_EDITOR_FRAME_TAG = "photo_editor_frame"

private enum class Ratio(val label: Int?, val text: String?, val value: (w: Int, h: Int) -> Float?) {
    FREE(R.string.photo_ratio_free, null, { _, _ -> null }),
    ORIGINAL(R.string.photo_ratio_original, null, { w, h -> w.toFloat() / h }),
    SQUARE(null, "1:1", { _, _ -> 1f }), R4_3(null, "4:3", { _, _ -> 4f / 3f }),
    R3_4(null, "3:4", { _, _ -> 3f / 4f }), R16_9(null, "16:9", { _, _ -> 16f / 9f });
    /** After a quarter turn the frame turns with the photo: 4:3 ↔ 3:4; 16:9 has no 9:16 chip, so it becomes free. */
    fun afterTurn(): Ratio = when (this) { R4_3 -> R3_4; R3_4 -> R4_3; R16_9 -> FREE; else -> this }
}

private val Dim = Color.Black.copy(alpha = 0.55f)

/**
 * D159 editor. [preview] = the oriented preview bitmap (≤ 2048 px); [fullWidth]×[fullHeight] = the oriented full-size
 * photo (limits and ratios are computed in its pixels). The result is only a [PhotoEdit]; nothing is re-encoded here.
 * D162: [fixedRatio] locks the frame to that width/height in pixels (no ratio chips; «Сбросить» goes back to the
 * largest centred frame of that ratio); [round] draws the frame as a circle with the photo dimmed outside it.
 */
@Composable
fun PhotoEditorScreen(preview: Bitmap, fullWidth: Int, fullHeight: Int, initial: PhotoEdit,
                      onCancel: () -> Unit, onDone: (PhotoEdit) -> Unit, fixedRatio: Float? = null, round: Boolean = false) {
    // the starting point of «Сбросить»: the whole photo, or (fixed ratio) the largest centred frame of that ratio
    val base = if (fixedRatio == null) PhotoEdit() else PhotoEdit(crop = CropGeometry.forRatio(fixedRatio, fullWidth, fullHeight))
    var editCode by rememberSaveable { mutableStateOf((if (fixedRatio != null && initial.isIdentity) base else initial).encode()) }
    val edit = PhotoEdit.decode(editCode) ?: base
    val unchanged = edit.encode() == base.encode()
    var ratio by rememberSaveable { mutableStateOf(Ratio.FREE) }
    var dragging by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    val (dw, dh) = CropGeometry.displaySize(fullWidth, fullHeight, edit.rotation)
    val shown = remember(preview, edit.rotation, edit.flipH) { preview.turned(edit).asImageBitmap() }
    fun set(e: PhotoEdit) { editCode = e.encode() }
    fun rotate() {
        var e = CropGeometry.rotateCcw(edit)
        if (fixedRatio != null) {   // the frame turns with the photo; keep the locked ratio if rounding moved it
            val (tw, th) = CropGeometry.displaySize(fullWidth, fullHeight, e.rotation)
            if (abs(e.crop.width * tw / (e.crop.height * th) - fixedRatio) > 0.01f) e = e.copy(crop = CropGeometry.forRatio(fixedRatio, tw, th))
        }
        set(e); ratio = ratio.afterTurn(); zoom = 1f; pan = Offset.Zero
    }
    fun flip() { set(CropGeometry.flip(edit)); pan = Offset(-pan.x, pan.y) }
    fun reset() { set(base); ratio = Ratio.FREE; zoom = 1f; pan = Offset.Zero }

    val rotateLabel = stringResource(R.string.photo_edit_rotate)
    val flipLabel = stringResource(R.string.photo_edit_flip)
    val resetLabel = stringResource(R.string.photo_edit_reset)
    val photoLabel = stringResource(R.string.photo_edit_photo)

    BackHandler(onBack = onCancel)
    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding().testTag(PHOTO_EDITOR_TAG)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Dimens.s8, vertical = Dimens.s4),
            verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = Dimens.minTouch)) {
                Text(stringResource(R.string.photo_edit_cancel), color = Color.White)
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = ::reset, enabled = !unchanged, modifier = Modifier.heightIn(min = Dimens.minTouch)) {
                Text(resetLabel, color = if (unchanged) Color.White.copy(alpha = 0.38f) else Color.White)
            }
            Spacer(Modifier.weight(1f))
            Button(onClick = { onDone(edit) }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary),
                modifier = Modifier.heightIn(min = Dimens.minTouch)) { Text(stringResource(R.string.photo_edit_done)) }
        }

        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(24.dp)) {
            val boxW = constraints.maxWidth.toFloat(); val boxH = constraints.maxHeight.toFloat()
            val fit = min(boxW / shown.width, boxH / shown.height)
            val bw = shown.width * fit; val bh = shown.height * fit
            val img = Rect(Offset((boxW - bw * zoom) / 2f + pan.x, (boxH - bh * zoom) / 2f + pan.y), Size(bw * zoom, bh * zoom))
            val c = edit.crop
            val frame = Rect(img.left + c.left * img.width, img.top + c.top * img.height,
                img.left + c.right * img.width, img.top + c.bottom * img.height)
            val density = LocalDensity.current
            // gestures read the latest geometry and edit, not the values of the first composition
            val latestEdit by rememberUpdatedState(edit)
            val latestImg by rememberUpdatedState(img)
            val latestFrame by rememberUpdatedState(frame)
            val latestRatio by rememberUpdatedState(fixedRatio ?: ratio.value(dw, dh))
            val latestSize by rememberUpdatedState(IntSize(dw, dh))
            val latestBase by rememberUpdatedState(Size(bw, bh))

            Canvas(Modifier.fillMaxSize().testTag(PHOTO_EDITOR_CANVAS_TAG)
                .semantics {
                    contentDescription = photoLabel
                    customActions = listOf(
                        CustomAccessibilityAction(rotateLabel) { rotate(); true },
                        CustomAccessibilityAction(flipLabel) { flip(); true },
                        CustomAccessibilityAction(resetLabel) { reset(); true },
                    )
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val handle = hitHandle(down.position, latestFrame, 24.dp.toPx())
                        var last = down.position
                        var pinching = false
                        dragging = handle != null
                        do {
                            val ev = awaitPointerEvent()
                            if (ev.changes.size >= 2) {                     // pinch: zoom and pan the view only
                                pinching = true; dragging = false
                                val z = (zoom * ev.calculateZoom()).coerceIn(1f, 4f)
                                val p = pan + ev.calculatePan()
                                val maxX = latestBase.width * (z - 1f) / 2f; val maxY = latestBase.height * (z - 1f) / 2f
                                zoom = z
                                pan = if (z == 1f) Offset.Zero else Offset(p.x.coerceIn(-maxX, maxX), p.y.coerceIn(-maxY, maxY))
                                ev.changes.forEach { it.consume() }
                            } else if (handle != null && !pinching) {
                                val ch = ev.changes.first()
                                val d = ch.position - last; last = ch.position
                                val size = latestSize; val im = latestImg
                                if (d != Offset.Zero) {
                                    val e = latestEdit
                                    set(e.copy(crop = CropGeometry.drag(e.crop, handle, d.x * size.width / im.width,
                                        d.y * size.height / im.height, latestRatio, size.width, size.height)))
                                }
                                ch.consume()
                            }
                        } while (ev.changes.any { it.pressed })
                        dragging = false
                    }
                }) {
                drawImage(shown, dstOffset = androidx.compose.ui.unit.IntOffset(img.left.roundToInt(), img.top.roundToInt()),
                    dstSize = IntSize(img.width.roundToInt(), img.height.roundToInt()))
                if (round) {
                    // D162: dim everything outside the circle inscribed in the frame; a plain circle outline, no handles
                    drawPath(Path().apply { addRect(img); addOval(frame); fillType = PathFillType.EvenOdd }, Dim)
                    if (dragging) thirds(frame)
                    drawOval(Color.White, frame.topLeft, frame.size, style = Stroke(2.dp.toPx()))
                } else {
                    // dim the photo outside the frame
                    drawRect(Dim, Offset(img.left, img.top), Size(img.width, frame.top - img.top))
                    drawRect(Dim, Offset(img.left, frame.bottom), Size(img.width, img.bottom - frame.bottom))
                    drawRect(Dim, Offset(img.left, frame.top), Size(frame.left - img.left, frame.height))
                    drawRect(Dim, Offset(frame.right, frame.top), Size(img.right - frame.right, frame.height))
                    if (dragging) thirds(frame)
                    drawRect(Color.White, frame.topLeft, frame.size, style = Stroke(2.dp.toPx()))
                    corners(frame)
                }
            }
            // invisible box over the frame: its bounds are the frame on screen (tests, TalkBack ignores it)
            with(density) {
                Box(Modifier.offset(x = frame.left.toDp(), y = frame.top.toDp())
                    .size(frame.width.toDp(), frame.height.toDp()).testTag(PHOTO_EDITOR_FRAME_TAG))
            }
        }

        if (fixedRatio == null) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Dimens.s16),
            horizontalArrangement = Arrangement.spacedBy(Dimens.s8)) {
            Ratio.entries.forEach { r ->
                FilterChip(selected = r == ratio,
                    onClick = { ratio = r; set(edit.copy(crop = CropGeometry.forRatio(r.value(dw, dh), dw, dh))) },
                    label = { Text(r.text ?: stringResource(r.label!!)) },
                    colors = FilterChipDefaults.filterChipColors(
                        labelColor = Color.White, selectedLabelColor = Color.Black,
                        selectedContainerColor = Color.White, containerColor = Color.Transparent),
                    modifier = Modifier.semantics { role = Role.RadioButton; selected = r == ratio })
            }
        }

        Row(Modifier.fillMaxWidth().padding(vertical = Dimens.s8), horizontalArrangement = Arrangement.SpaceEvenly) {
            ToolButton(Icons.AutoMirrored.Outlined.RotateLeft, rotateLabel, ::rotate)
            ToolButton(Icons.Outlined.Flip, flipLabel, ::flip)
        }
    }
}

@Composable
private fun ToolButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.heightIn(min = 64.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null, tint = Color.White)
            Text(label, color = Color.White, style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** Corners first, then edges, then inside the frame (move); null outside. [touch] = half the 48 dp touch target. */
private fun hitHandle(p: Offset, f: Rect, touch: Float): Handle? {
    if (p.x < f.left - touch || p.x > f.right + touch || p.y < f.top - touch || p.y > f.bottom + touch) return null
    val l = abs(p.x - f.left) <= touch; val r = abs(p.x - f.right) <= touch
    val t = abs(p.y - f.top) <= touch; val b = abs(p.y - f.bottom) <= touch
    return when {
        l && t -> Handle.TOP_LEFT
        r && t -> Handle.TOP_RIGHT
        l && b -> Handle.BOTTOM_LEFT
        r && b -> Handle.BOTTOM_RIGHT
        l -> Handle.LEFT
        r -> Handle.RIGHT
        t -> Handle.TOP
        b -> Handle.BOTTOM
        f.contains(p) -> Handle.MOVE
        else -> null
    }
}

private fun DrawScope.thirds(f: Rect) {
    val c = Color.White.copy(alpha = 0.5f); val w = 1.dp.toPx()
    for (i in 1..2) {
        val x = f.left + f.width * i / 3f; val y = f.top + f.height * i / 3f
        drawLine(c, Offset(x, f.top), Offset(x, f.bottom), w)
        drawLine(c, Offset(f.left, y), Offset(f.right, y), w)
    }
}

/** L-shaped corner handles (22 dp long, 4 dp thick) and short edge handles at the middle of each side. */
private fun DrawScope.corners(f: Rect) {
    val len = 22.dp.toPx(); val th = 4.dp.toPx()
    val len2 = min(len, min(f.width, f.height) / 2f)
    fun l(a: Offset, b: Offset) = drawLine(Color.White, a, b, th)
    l(f.topLeft, f.topLeft + Offset(len2, 0f)); l(f.topLeft, f.topLeft + Offset(0f, len2))
    l(f.topRight, f.topRight - Offset(len2, 0f)); l(f.topRight, f.topRight + Offset(0f, len2))
    l(f.bottomLeft, f.bottomLeft + Offset(len2, 0f)); l(f.bottomLeft, f.bottomLeft - Offset(0f, len2))
    l(f.bottomRight, f.bottomRight - Offset(len2, 0f)); l(f.bottomRight, f.bottomRight - Offset(0f, len2))
    val e = len2 / 2f
    l(Offset(f.center.x - e, f.top), Offset(f.center.x + e, f.top))
    l(Offset(f.center.x - e, f.bottom), Offset(f.center.x + e, f.bottom))
    l(Offset(f.left, f.center.y - e), Offset(f.left, f.center.y + e))
    l(Offset(f.right, f.center.y - e), Offset(f.right, f.center.y + e))
}
