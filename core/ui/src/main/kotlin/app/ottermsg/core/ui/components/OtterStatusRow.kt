package app.ottermsg.core.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import app.ottermsg.core.ui.theme.Dimens

/**
 * A row that reports a state («Быстрые уведомления: Работают», F6). It is read, not pressed: no click, no ripple, no
 * chevron and no Role, so TalkBack reads "title, status" and does not say "button". Title on the text line of the
 * other settings rows (D160), the status at the right end on the 16 dp gutter.
 */
@Composable
fun OtterStatusRow(title: String, status: String, icon: ImageVector? = null) {
    Row(
        Modifier.semantics(mergeDescendants = true) {}.fillMaxWidth().heightIn(min = Dimens.settingsRowMin)
            .padding(horizontal = Dimens.screenGutter, vertical = Dimens.s8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(Dimens.s16))
        }
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).testTag(ROW_TEXT_TAG))
        Spacer(Modifier.width(Dimens.s16))
        Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
    }
}
