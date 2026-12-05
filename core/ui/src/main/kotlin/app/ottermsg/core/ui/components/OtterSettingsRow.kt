package app.ottermsg.core.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.ottermsg.core.ui.theme.Dimens

/**
 * Settings row (guide §5/§10): min 56 dp, 72 dp with a caption; the whole row is one target. [dot]: a small badge on
 * the icon that asks for attention, announced with that description (e.g. «Нужно обновить защиту копии», D168).
 * [role]: announced role of a clickable row (none by default). [trailing]: a short text (a count) before the chevron, M18 F11.
 */
@Composable
fun OtterSettingsRow(title: String, subtitle: String? = null, icon: ImageVector? = null, onClick: (() -> Unit)? = null,
                     dot: String? = null, trailing: String? = null, role: Role? = null) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = if (subtitle == null) Dimens.settingsRowMin else Dimens.settingsRowWithCaptionMin)
            .let { if (onClick != null) it.clickable(role = role, onClick = onClick) else it }
            .padding(horizontal = Dimens.screenGutter, vertical = Dimens.s8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            if (dot != null) BadgedBox(badge = { Badge(Modifier.semantics { contentDescription = dot }) }) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            } else Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(Dimens.s16))
        }
        Column(Modifier.weight(1f).testTag(ROW_TEXT_TAG), verticalArrangement = Arrangement.Center) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (trailing != null) {
            Text(trailing, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(Dimens.s4))
        }
        if (onClick != null) TrailingChevron()
    }
}

/** Test tag of a settings row's title column (D160: one text start line per screen). */
const val ROW_TEXT_TAG = "row_text"
/** Test tag of a settings row's trailing chevron slot or switch (D160: they end on the 16 dp gutter). */
const val ROW_TRAILING_TAG = "row_trailing"

/**
 * The «opens a screen» chevron of a row. The Material glyph ends 8 dp inside its 24 dp box, so the box is shifted by
 * that much: the glyph then ends on the row's 16 dp gutter, like a switch next to it (D160).
 */
@Composable
fun TrailingChevron() {
    Box(Modifier.size(24.dp).offset(x = 8.dp).testTag(ROW_TRAILING_TAG), contentAlignment = Alignment.CenterEnd) {
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
