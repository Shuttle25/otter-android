package app.ottermsg.feature.conversation

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import app.ottermsg.core.data.media.FileKind
import app.ottermsg.core.data.media.FileNames
import app.ottermsg.core.data.media.FileState
import app.ottermsg.core.data.media.FileUi
import app.ottermsg.core.ui.theme.Dimens
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.PHOTO_SCRIM_ALPHA
import app.ottermsg.feature.media.fileKindIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Round action / type tile of a file bubble (mockup 1). */
private val FILE_TILE = 44.dp
/** The leading slot holding the tile; also the round button's touch target (D160). */
private val FILE_SLOT = 48.dp
/** File bubbles keep a steady width for short names (never wider than the bubble limit). */
private val FILE_MIN_WIDTH = 240.dp
private val THUMB_INSET = 4.dp

/** The round button's actions: «Скачать», «Отменить», «Повторить». */
class FileButtons(val onDownload: () -> Unit = {}, val onCancel: () -> Unit = {}, val onRetry: () -> Unit = {})

/**
 * D147: a FILE message (mockup 1) — the usual bubble shell (author, caption, time/ticks, menu, one TalkBack unit) with
 * the file row. [file] is null until its parts are read; the bubble still shows (never a plain text bubble).
 */
@Composable
fun FileBubble(
    m: MessageUi, file: FileUi?, firstInGroup: Boolean = true,
    onTap: () -> Unit = {}, onLongPress: () -> Unit = {},
    onDownload: () -> Unit = {}, onCancel: () -> Unit = {}, onRetry: () -> Unit = {},
    actions: List<CustomAccessibilityAction> = emptyList(), menu: @Composable () -> Unit = {},
) = MessageBubble(m, firstInGroup, onLongPress = onLongPress, onTap = onTap, actions = actions, menu = menu,
    file = file, fileButtons = FileButtons(onDownload, onCancel, onRetry))

/** «2,4 МБ · PDF» (no type for names without a short extension). */
@Composable
internal fun sizeAndType(name: String, size: Long): String {
    val ext = FileNames.extension(name).uppercase().takeIf { it.isNotEmpty() && it.length <= 5 }
    return if (ext == null) FileNames.humanSize(size) else stringResource(R.string.file_download_size, FileNames.humanSize(size), ext)
}

/** «84 из 240 МБ»: the first unit is dropped when both are the same. */
internal fun movedOf(done: Long, total: Long): Pair<String, String> {
    val a = FileNames.humanSize(done); val b = FileNames.humanSize(total)
    return (if (a.substringAfterLast(' ') == b.substringAfterLast(' ')) a.substringBeforeLast(' ') else a) to b
}

@Composable
private fun progressText(f: FileUi): String {
    val (done, total) = movedOf((f.size * f.progress.coerceIn(0f, 1f).toDouble()).toLong(), f.size)
    return stringResource(if (f.outgoing) R.string.file_uploading else R.string.file_downloading, done, total)
}

/** The state line under the name; null when the name line already says it all. */
@Composable
private fun stateLine(f: FileUi): String? = when (f.state) {
    FileState.REMOTE, FileState.READY -> sizeAndType(f.name, f.size)
    FileState.MOVING -> progressText(f)
    FileState.FAILED -> failedText(f)
    FileState.GONE -> stringResource(R.string.file_gone)
    FileState.NOT_IN_BACKUP -> stringResource(R.string.file_not_in_backup)
    FileState.INVALID -> null
}

/** «Не удалось отправить» / «Не удалось загрузить», or the node's quota reason (D147). */
@Composable
private fun failedText(f: FileUi): String = stringResource(when {
    f.quota -> R.string.file_quota
    f.outgoing -> R.string.file_send_failed
    else -> R.string.file_failed
})

/** TalkBack: «Файл, name, size, state» (+ «без сжатия»). */
@Composable
internal fun fileDescription(f: FileUi?): String {
    val label = stringResource(R.string.file_label)
    if (f == null) return label
    if (f.state == FileState.INVALID) return label + ", " + stringResource(R.string.file_invalid)
    val state = when (f.state) {
        FileState.REMOTE -> stringResource(R.string.file_download)
        FileState.MOVING -> progressText(f)
        FileState.READY -> stringResource(R.string.file_open)
        FileState.FAILED -> failedText(f) + ", " + stringResource(R.string.file_retry)
        FileState.GONE -> stringResource(R.string.file_gone)
        FileState.NOT_IN_BACKUP -> stringResource(R.string.file_not_in_backup)
        FileState.INVALID -> ""
    }
    return listOfNotNull(label, f.name, FileNames.humanSize(f.size), if (f.original) stringResource(R.string.file_original) else null, state)
        .joinToString(", ")
}

/** The file part of the bubble: optional original-photo thumbnail, then the tile + name + state row. */
@Composable
internal fun FileContent(f: FileUi?, maxW: Dp, onContainer: Color, metaColor: Color, buttons: FileButtons) {
    // decoded off the main thread (once per content, not per progress update); the row shows at once
    val bytes = f?.takeIf { it.original }?.thumb
    val thumb by produceState<ImageBitmap?>(null, bytes?.contentHashCode()) { value = bytes?.let { withContext(Dispatchers.Default) { decodeThumb(it) } } }
    Column {
        thumb?.let { OriginalThumb(it, maxW - THUMB_INSET * 2) }
        Row(Modifier.widthIn(min = min(FILE_MIN_WIDTH, maxW)).padding(start = Dimens.s12, end = Dimens.s12, top = Dimens.s8),
            horizontalArrangement = Arrangement.spacedBy(Dimens.s12), verticalAlignment = Alignment.Top) {
            // D160: one 48 dp leading slot for the round button and the type tile, top-aligned with the name
            Box(Modifier.size(FILE_SLOT).testTag("file_tile"), contentAlignment = Alignment.Center) { FileTile(f, buttons) }
            Column(Modifier.weight(1f, fill = false)) {
                val invalid = f == null || f.state == FileState.INVALID
                val title = when {
                    f == null -> ""
                    invalid -> stringResource(R.string.file_invalid)
                    else -> f.name
                }
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = if (invalid) FontWeight.Normal else FontWeight.SemiBold,
                    color = onContainer, maxLines = if (invalid) 2 else 1,
                    overflow = if (invalid) TextOverflow.Ellipsis else TextOverflow.MiddleEllipsis, modifier = Modifier.testTag("file_name"))
                f?.let { stateLine(it) }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = metaColor, maxLines = 3) }
                if (f?.state == FileState.FAILED) {
                    Text(stringResource(R.string.file_retry), style = MaterialTheme.typography.labelLarge,
                        color = if (f.outgoing) onContainer else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.minimumInteractiveComponentSize().clickable(role = Role.Button, onClick = buttons.onRetry))
                }
            }
        }
    }
}

private fun decodeThumb(b: ByteArray): ImageBitmap? =
    runCatching { BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() }.getOrNull()

/** D147: an original-quality photo shows its small thumbnail with «без сжатия»; the height is clamped (aspect 1:2 … 4:3 shown). */
@Composable
private fun OriginalThumb(image: ImageBitmap, width: Dp) {
    val ratio = if (image.width > 0 && image.height > 0) (image.height.toFloat() / image.width).coerceIn(0.5f, 1.33f) else 0.75f
    val h = min(width * ratio, Dimens.photoPreviewMaxHeight)
    Box(Modifier.padding(THUMB_INSET).width(width).height(h).clip(RoundedCornerShape(Dimens.photoRadius))
        .background(MaterialTheme.colorScheme.surfaceVariant)) {
        Image(image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Text(stringResource(R.string.file_original), style = MaterialTheme.typography.labelMedium, color = Color.White,
            modifier = Modifier.align(Alignment.BottomStart).padding(Dimens.s8)
                .background(Color.Black.copy(alpha = PHOTO_SCRIM_ALPHA), RoundedCornerShape(Dimens.s8))
                .padding(horizontal = Dimens.s8, vertical = 2.dp))
    }
}

/** 44 dp inside the 48 dp slot (the round button keeps its 48 dp touch target): a round button while there is something to do (download, cancel, retry), else the type tile. */
@Composable
private fun FileTile(f: FileUi?, buttons: FileButtons) {
    val cs = MaterialTheme.colorScheme
    @Composable
    fun Round(label: String?, onClick: () -> Unit, content: @Composable () -> Unit) =
        Box(Modifier.minimumInteractiveComponentSize().size(FILE_TILE).clip(CircleShape).background(cs.primary)
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) { content() }
    when (f?.state) {
        FileState.REMOTE -> Round(null, buttons.onDownload) {
            Icon(Icons.Outlined.Download, contentDescription = stringResource(R.string.file_download), tint = cs.onPrimary)
        }
        FileState.MOVING -> Round(null, buttons.onCancel) {
            val p = f.progress.coerceIn(0f, 1f)
            if (p > 0f) CircularProgressIndicator(progress = { p }, color = cs.onPrimary, trackColor = Color.Transparent,
                strokeWidth = 3.dp, modifier = Modifier.size(FILE_TILE - 6.dp))
            else CircularProgressIndicator(color = cs.onPrimary, strokeWidth = 3.dp, modifier = Modifier.size(FILE_TILE - 6.dp))
            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.file_cancel), tint = cs.onPrimary,
                modifier = Modifier.size(20.dp))
        }
        FileState.FAILED -> Round(null, buttons.onRetry) { Icon(Icons.Outlined.Refresh, contentDescription = null, tint = cs.onPrimary) }
        else -> {
            val extra = OtterTheme.extraColors
            val risky = f?.risky == true
            val bg = if (risky) extra.warningContainer else cs.surfaceVariant
            val ink = if (risky) extra.warning else cs.primary
            Box(Modifier.size(FILE_TILE).clip(RoundedCornerShape(Dimens.s12)).background(bg), contentAlignment = Alignment.Center) {
                Icon(fileKindIcon(f?.kind ?: FileKind.OTHER), contentDescription = null, tint = ink)
            }
        }
    }
}
