package app.ottermsg.feature.conversation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.ottermsg.core.ui.theme.OtterTheme

/**
 * D147 (mockup 8 B): before opening a received file that can install an app or change the phone (`.apk`, `.exe`, …).
 * Names the [sender]; Otter's own updates come only through «Новости Выдры».
 */
@Composable
fun RiskyFileDialog(sender: String, onOpen: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        icon = { Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = OtterTheme.extraColors.warning) },
        title = { Text(stringResource(R.string.risky_title)) },
        text = { Text(stringResource(R.string.risky_text, sender)) },
        confirmButton = { TextButton(onClick = onOpen) { Text(stringResource(R.string.risky_open)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.risky_cancel)) } },
        containerColor = MaterialTheme.colorScheme.surface,
    )
}

/** D147: an original photo in a format whose location can't be removed (HEIC, DNG…). */
@Composable
fun StripChoiceDialog(onCompress: () -> Unit, onAsIs: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.photo_strip_unsupported_title)) },
        // three choices stacked at the end, in the order «Сжать» / «Отправить как есть» / «Отмена»
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = onCompress) { Text(stringResource(R.string.photo_strip_compress)) }
                TextButton(onClick = onAsIs) { Text(stringResource(R.string.photo_strip_send_as_is)) }
                TextButton(onClick = onCancel) { Text(stringResource(R.string.risky_cancel)) }
            }
        },
        containerColor = MaterialTheme.colorScheme.surface,
    )
}
