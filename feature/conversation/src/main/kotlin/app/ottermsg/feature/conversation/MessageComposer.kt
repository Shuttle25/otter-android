package app.ottermsg.feature.conversation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.ottermsg.core.ui.theme.Dimens

/**
 * Guide §7: attach button (📎, D143) at the start with «Фото» (gallery), «Файл» (D147) and «Местоположение» (the picker), a growing 1–5 line field (Enter = new line) with the camera as its trailing
 * icon, and a round 48 dp send button, disabled when blank or while sending. Photo buttons work with an empty field.
 */
@Composable
fun MessageComposer(
    text: String, sending: Boolean, onText: (String) -> Unit, onSend: () -> Unit, modifier: Modifier = Modifier,
    onPickPhoto: () -> Unit = {}, onTakePhoto: () -> Unit = {}, onPickLocation: () -> Unit = {},
    /** 📎 → «Файл» (D147): the system document picker. */
    onPickFile: () -> Unit = {},
) {
    var attach by remember { mutableStateOf(false) }
    Row(modifier.fillMaxWidth().padding(horizontal = Dimens.s8, vertical = Dimens.s8),
        verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Dimens.s4)) {
        Box {
            IconButton(onClick = { attach = true }, modifier = Modifier.size(Dimens.minTouch)) {
                Icon(Icons.Outlined.AttachFile, contentDescription = stringResource(R.string.conv_attach),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenu(expanded = attach, onDismissRequest = { attach = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.conv_attach_photo)) },
                    leadingIcon = { Icon(Icons.Outlined.PhotoLibrary, contentDescription = null) },
                    onClick = { attach = false; onPickPhoto() })
                DropdownMenuItem(text = { Text(stringResource(R.string.conv_attach_file)) },
                    leadingIcon = { Icon(Icons.Outlined.Description, contentDescription = null) },
                    onClick = { attach = false; onPickFile() })
                DropdownMenuItem(text = { Text(stringResource(R.string.conv_attach_location)) },
                    leadingIcon = { Icon(Icons.Outlined.LocationOn, contentDescription = null) },
                    onClick = { attach = false; onPickLocation() })
            }
        }
        TextField(
            value = text, onValueChange = onText,
            placeholder = { Text(stringResource(R.string.conv_message_hint)) },
            minLines = 1, maxLines = 5,
            shape = RoundedCornerShape(Dimens.inputRadius),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            trailingIcon = {
                IconButton(onClick = onTakePhoto) {
                    Icon(Icons.Outlined.PhotoCamera, contentDescription = stringResource(R.string.conv_take_photo),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surface, unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            ),
            modifier = Modifier.weight(1f),
        )
        FilledIconButton(onClick = onSend, enabled = text.isNotBlank() && !sending, shape = CircleShape,
            modifier = Modifier.size(Dimens.minTouch)) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.conv_send))
        }
    }
}
