package app.ottermsg.feature.conversation

import app.ottermsg.feature.media.fileKindIcon
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ottermsg.core.data.media.FileNames
import app.ottermsg.core.ui.theme.Dimens
import app.ottermsg.core.ui.theme.OtterTheme

const val FILE_PREVIEW_TAG = "file_preview"

/** D147 (mockup 2): the picked file before sending, as a bottom sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilePreviewSheet(name: String, size: Long, draft: String, sending: Boolean, onCancel: () -> Unit, onSend: (String) -> Unit) {
    ModalBottomSheet(onDismissRequest = onCancel, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        FilePreviewContent(name, size, draft, sending, onCancel, onSend, Modifier.imePadding())
    }
}

/** Type icon, name (middle ellipsis), «size · TYPE», a caption prefilled with the draft, «Отмена» / «Отправить». */
@Composable
fun FilePreviewContent(name: String, size: Long, draft: String, sending: Boolean, onCancel: () -> Unit, onSend: (String) -> Unit,
                       modifier: Modifier = Modifier) {
    var caption by rememberSaveable(name) { mutableStateOf(draft) }
    val risky = FileNames.risky(name)
    Column(modifier.fillMaxWidth().padding(horizontal = Dimens.screenGutter, vertical = Dimens.s8).testTag(FILE_PREVIEW_TAG)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.s12)) {
            val extra = OtterTheme.extraColors
            Box(Modifier.size(48.dp).background(if (risky) extra.warningContainer else MaterialTheme.colorScheme.surfaceVariant,
                RoundedCornerShape(Dimens.s12)), contentAlignment = Alignment.Center) {
                Icon(fileKindIcon(FileNames.kind(name)), contentDescription = null,
                    tint = if (risky) extra.warning else MaterialTheme.colorScheme.primary)
            }
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                val meta = if (size >= 0) sizeAndType(name, size) else FileNames.extension(name).uppercase()
                if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        TextField(value = caption, onValueChange = { caption = it }, minLines = 1, maxLines = 5,
            placeholder = { Text(stringResource(R.string.file_caption)) },
            shape = RoundedCornerShape(Dimens.inputRadius), modifier = Modifier.fillMaxWidth().padding(top = Dimens.s16),
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            ))
        Row(Modifier.fillMaxWidth().padding(top = Dimens.s8, bottom = Dimens.s8), horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = Dimens.minTouch)) { Text(stringResource(R.string.conv_photo_cancel)) }
            Button(onClick = { onSend(caption) }, enabled = !sending, modifier = Modifier.heightIn(min = Dimens.minTouch)) {
                Text(stringResource(R.string.file_send))
            }
        }
    }
}
