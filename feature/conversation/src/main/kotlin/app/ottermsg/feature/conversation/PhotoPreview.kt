package app.ottermsg.feature.conversation

import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Switch
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.ottermsg.core.data.media.PhotoEdit
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.ottermsg.core.ui.theme.Dimens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

const val PHOTO_PREVIEW_TAG = "photo_preview"

/**
 * Full-screen preview before sending (guide §9): the photo fit, a caption (prefilled with the draft), Cancel / Send.
 * With [onEdit], the «Изменить» pill opens the D159 editor; [edit] is shown applied («Изменено»).
 * With [onOriginal], the «Без сжатия» switch (D147, default off; the state lives in the VM so rotation keeps it).
 */
@Composable
fun PhotoPreview(path: String, draft: String, sending: Boolean, onCancel: () -> Unit, onSend: (String) -> Unit,
                 original: Boolean = false, onOriginal: ((Boolean) -> Unit)? = null,
                 edit: PhotoEdit? = null, onEdit: ((PhotoEdit?) -> Unit)? = null) {
    var caption by remember(path) { mutableStateOf(draft) }
    var decoded by remember(path) { mutableStateOf<Oriented?>(null) }
    var editing by rememberSaveable(path) { mutableStateOf(false) }
    LaunchedEffect(path) { decoded = withContext(Dispatchers.IO) { decodeOriented(path) } }
    // D159: the preview shows the photo as it will be sent (edit applied to the preview bitmap)
    val image: ImageBitmap? = remember(decoded, edit) {
        decoded?.let { d -> (if (edit == null) d.bitmap else d.bitmap.edited(edit)).asImageBitmap() }
    }
    // A full-screen dialog: the chat behind it gets no touches and no TalkBack focus.
    Dialog(onDismissRequest = { if (editing) editing = false else onCancel() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
    val d = decoded
    if (editing && d != null && onEdit != null) {
        PhotoEditorScreen(d.bitmap, d.fullWidth, d.fullHeight, edit ?: PhotoEdit(),
            onCancel = { editing = false }, onDone = { onEdit(it.takeUnless { e -> e.isIdentity }); editing = false })
        return@Dialog
    }
    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding().imePadding().testTag(PHOTO_PREVIEW_TAG)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            image?.let { Image(it, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
            if (onEdit != null && d != null) {
                val cd = stringResource(R.string.photo_edit_cd)
                Surface(onClick = { editing = true }, shape = CircleShape, color = Color.White.copy(alpha = 0.16f), contentColor = Color.White,
                    modifier = Modifier.align(Alignment.TopEnd).padding(Dimens.s16).heightIn(min = Dimens.minTouch)
                        .semantics(mergeDescendants = true) { contentDescription = cd }) {
                    Row(Modifier.padding(horizontal = Dimens.s16, vertical = Dimens.s12), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Dimens.s8)) {
                        Icon(Icons.Outlined.Crop, contentDescription = null, modifier = Modifier.size(20.dp))
                        Text(stringResource(R.string.photo_edit), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            if (edit != null) Text(stringResource(R.string.photo_edited), style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFB8C5BD), modifier = Modifier.align(Alignment.BottomStart).padding(Dimens.s16))
        }
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(Dimens.s8)) {
            if (onOriginal != null) Row(Modifier.fillMaxWidth().heightIn(min = Dimens.minTouch)
                .toggleable(value = original, role = Role.Switch, onValueChange = onOriginal)
                .padding(start = Dimens.s8, end = Dimens.s8, bottom = Dimens.s8),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.s12)) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.photo_original), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                    Text(stringResource(R.string.photo_original_hint), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = original, onCheckedChange = null)
            }
            TextField(value = caption, onValueChange = { caption = it }, minLines = 1, maxLines = 5,
                placeholder = { Text(stringResource(R.string.conv_photo_caption)) },
                shape = RoundedCornerShape(Dimens.inputRadius), modifier = Modifier.fillMaxWidth(),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                ))
            Row(Modifier.fillMaxWidth().padding(top = Dimens.s8), horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = Dimens.minTouch)) { Text(stringResource(R.string.conv_photo_cancel)) }
                Button(onClick = { onSend(caption) }, enabled = !sending, modifier = Modifier.heightIn(min = Dimens.minTouch)) {
                    Text(stringResource(R.string.conv_photo_send))
                }
            }
        }
    }
    }
}

/**
 * D162: the editor alone over a picked photo file (the profile photo: [fixedRatio] 1, [round]), as a full-screen dialog.
 * [onUnreadable] if the file can't be decoded.
 */
@Composable
fun PhotoEditorDialog(path: String, onCancel: () -> Unit, onDone: (PhotoEdit) -> Unit, fixedRatio: Float? = null,
                      round: Boolean = false, onUnreadable: () -> Unit = onCancel) {
    var decoded by remember(path) { mutableStateOf<Oriented?>(null) }
    LaunchedEffect(path) { decoded = withContext(Dispatchers.IO) { decodeOriented(path) } ?: run { onUnreadable(); null } }
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val d = decoded
        if (d == null) Box(Modifier.fillMaxSize().background(Color.Black))
        else PhotoEditorScreen(d.bitmap, d.fullWidth, d.fullHeight, PhotoEdit(), onCancel = onCancel, onDone = onDone,
            fixedRatio = fixedRatio, round = round)
    }
}

/** The preview bitmap (≤ 2048 px, EXIF orientation applied) and the full-size photo's oriented size. */
private class Oriented(val bitmap: Bitmap, val fullWidth: Int, val fullHeight: Int)

private fun decodeOriented(path: String): Oriented? = runCatching {
    val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, b)
    var s = 1
    while (max(b.outWidth, b.outHeight) / (s * 2) >= 2048) s *= 2
    val raw = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = s }) ?: return@runCatching null
    // show it the way it will be sent (PhotoPrep applies the EXIF orientation)
    val deg = runCatching { ExifInterface(path).rotationDegrees }.getOrDefault(0)
    val bmp = if (deg == 0) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(deg.toFloat()) }, true)
    val turned = deg == 90 || deg == 270
    Oriented(bmp, if (turned) b.outHeight else b.outWidth, if (turned) b.outWidth else b.outHeight)
}.getOrNull()
