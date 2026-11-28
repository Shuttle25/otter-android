package app.ottermsg.feature.conversation

import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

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
