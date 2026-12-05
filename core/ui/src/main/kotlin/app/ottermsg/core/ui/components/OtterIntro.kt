package app.ottermsg.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.ImageVector
import app.ottermsg.core.ui.theme.Dimens

/**
 * The «feature off» intro (D170): a 48 dp [icon] in a 96 dp circle, the [text], and a full-width [action] button on the
 * gutters, with an optional [secondary] text button under it. Used by App lock, Backup and Recovery phrase.
 */
@Composable
fun OtterIntro(
    icon: ImageVector, text: String, action: String, onAction: () -> Unit, modifier: Modifier = Modifier,
    secondary: String? = null, onSecondary: () -> Unit = {},
) {
    Column(modifier.fillMaxWidth().padding(horizontal = Dimens.screenGutter, vertical = Dimens.s24),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(96.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
        }
        Spacer(Modifier.height(Dimens.s24))
        Text(text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(Dimens.s32))
        Button(onClick = onAction, modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.minTouch)) {
            Text(action, textAlign = TextAlign.Center)
        }
        if (secondary != null) TextButton(onClick = onSecondary, modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.minTouch)) {
            Text(secondary, textAlign = TextAlign.Center)
        }
    }
}
