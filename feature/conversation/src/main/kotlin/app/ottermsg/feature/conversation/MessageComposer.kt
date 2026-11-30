package app.ottermsg.feature.conversation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.ottermsg.core.ui.theme.Dimens

/** 24 dp line + 2 × 12 dp = a 48 dp one-line field at font 1.0. */
private val FIELD_PAD_V = 12.dp

/**
 * Guide §7: attach button (📎, D143) at the start with «Фото» (gallery), «Файл» (D147) and «Местоположение» (the picker), a growing 1–5 line field (Enter = new line, 48 dp for one
 * line), the camera beside it and a round 48 dp send button — all 48 dp, bottom-aligned on one axis (D160), disabled when blank or while sending. Photo buttons work with an empty field.
 */
@Composable
fun MessageComposer(
    text: String, sending: Boolean, onText: (String) -> Unit, onSend: () -> Unit, modifier: Modifier = Modifier,
    onPickPhoto: () -> Unit = {}, onTakePhoto: () -> Unit = {}, onPickLocation: () -> Unit = {},
    /** 📎 → «Файл» (D147): the system document picker. */
    onPickFile: () -> Unit = {},
) {
    var attach by remember { mutableStateOf(false) }
    // The 48 dp buttons sit on the centre line of the field's last line: at font 1.0 the one-line field is 48 dp (lift 0);
    // with larger fonts the field grows and the buttons are lifted by half of the extra height (D160). The line height is
    // read from the laid-out text (font scaling may be non-linear).
    val textStyle = LocalTextStyle.current.merge(TextStyle(color = MaterialTheme.colorScheme.onSurface))
    val density = LocalDensity.current
    var lineHeight by remember { mutableStateOf(0.dp) }
    val lift = ((lineHeight + FIELD_PAD_V * 2 - Dimens.minTouch) / 2).coerceAtLeast(0.dp)
    Row(modifier.fillMaxWidth().padding(horizontal = Dimens.s8, vertical = Dimens.s8),
        verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Dimens.s4)) {
        Box {
            IconButton(onClick = { attach = true }, modifier = Modifier.padding(bottom = lift).size(Dimens.minTouch).testTag("composer_attach")) {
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
        // BasicTextField + the M3 decoration: the M3 TextField keeps a 56 dp minimum; one line here is 48 dp (D160)
        val interaction = remember { MutableInteractionSource() }
        val colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent,
            focusedContainerColor = MaterialTheme.colorScheme.surface, unfocusedContainerColor = MaterialTheme.colorScheme.surface,
        )
        val shape = RoundedCornerShape(Dimens.inputRadius)
        BasicTextField(
            value = text, onValueChange = onText,
            textStyle = textStyle, minLines = 1, maxLines = 5,
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            interactionSource = interaction,
            onTextLayout = { l -> if (l.lineCount > 0) lineHeight = with(density) { (l.getLineBottom(0) - l.getLineTop(0)).toDp() } },
            modifier = Modifier.weight(1f).heightIn(min = Dimens.minTouch).testTag("composer_field"),
            decorationBox = { inner ->
                TextFieldDefaults.DecorationBox(
                    value = text, innerTextField = inner, enabled = true, singleLine = false,
                    visualTransformation = VisualTransformation.None, interactionSource = interaction,
                    placeholder = { Text(stringResource(R.string.conv_message_hint)) },
                    shape = shape, colors = colors,
                    contentPadding = PaddingValues(horizontal = Dimens.s16, vertical = FIELD_PAD_V),
                )
            },
        )
        IconButton(onClick = onTakePhoto, modifier = Modifier.padding(bottom = lift).size(Dimens.minTouch).testTag("composer_camera")) {
            Icon(Icons.Outlined.PhotoCamera, contentDescription = stringResource(R.string.conv_take_photo),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        FilledIconButton(onClick = onSend, enabled = text.isNotBlank() && !sending, shape = CircleShape,
            modifier = Modifier.padding(bottom = lift).size(Dimens.minTouch).testTag("composer_send")) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.conv_send))
        }
    }
}
