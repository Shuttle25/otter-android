package app.ottermsg.feature.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ottermsg.core.ui.theme.Dimens

/** Pinned-message callbacks of the conversation screen (D161). [index] = the strip's pin (newest = 0). */
class PinActions(
    val index: Int = 0,
    val onPin: (localId: Long, shared: Boolean) -> Unit = { _, _ -> },
    val onUnpin: (localId: Long, everyone: Boolean) -> Unit = { _, _ -> },
    /** A tap on the strip: focus its message and move to the next older pin. */
    val onStripTap: () -> Unit = {},
    /** The list icon / TalkBack «Все закреплённые»: the «Закреплённые сообщения» screen. */
    val onOpenList: () -> Unit = {},
)

/** At most this many bar segments on the strip's left edge. */
private const val MAX_SEGMENTS = 4

/**
 * The pin strip under the chat's top bar (D161): a teal bar (segmented when several pins), «Закреплённое сообщение» or
 * «Закреплено · 2 из 3», one line of the message and a list icon. TalkBack reads the label and the snippet as one button
 * with the custom action «Все закреплённые»; the list icon stays its own button.
 */
@Composable
fun PinStrip(pins: List<PinUi>, index: Int, onTap: () -> Unit, onOpenList: () -> Unit, modifier: Modifier = Modifier) {
    if (pins.isEmpty()) return
    val i = index.mod(pins.size)
    val pin = pins[i]
    val label = if (pins.size == 1) stringResource(R.string.pin_strip_one) else stringResource(R.string.pin_strip_n, i + 1, pins.size)
    val cdLabel = if (pins.size == 1) stringResource(R.string.pin_strip_one) else stringResource(R.string.pin_strip_cd_n, i + 1, pins.size)
    val snippet = pinSnippetText(pin.snippet)
    val description = stringResource(R.string.pin_strip_cd, cdLabel, snippet)
    val listLabel = stringResource(R.string.pin_list_open)
    Surface(modifier.fillMaxWidth(), tonalElevation = 2.dp) {
        Row(Modifier.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).heightIn(min = 56.dp).clickable(onClick = onTap)
                    .clearAndSetSemantics {
                        contentDescription = description
                        role = Role.Button
                        onClick { onTap(); true }
                        customActions = listOf(CustomAccessibilityAction(listLabel) { onOpenList(); true })
                    }
                    .padding(start = Dimens.s16, top = Dimens.s8, bottom = Dimens.s8),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PinBar(pins.size, i, Modifier.height(40.dp))
                Spacer(Modifier.width(Dimens.s12))
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Text(snippet, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                }
            }
            IconButton(onClick = onOpenList) { Icon(Icons.AutoMirrored.Outlined.List, contentDescription = listLabel) }
        }
    }
}

/** The 3 dp bar: one segment per pin up to [MAX_SEGMENTS]; the current one teal, the others outline. */
@Composable
private fun PinBar(count: Int, current: Int, modifier: Modifier) {
    val segments = count.coerceAtMost(MAX_SEGMENTS)
    val on = if (count <= MAX_SEGMENTS) current else current * segments / count
    Column(modifier.width(3.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        repeat(segments) { s ->
            Box(Modifier.weight(1f).fillMaxWidth().fillMaxHeight()
                .background(if (s == on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, RoundedCornerShape(2.dp)))
        }
    }
}
