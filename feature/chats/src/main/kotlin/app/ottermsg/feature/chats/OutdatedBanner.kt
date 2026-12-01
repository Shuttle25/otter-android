package app.ottermsg.feature.chats

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.ottermsg.core.ui.theme.Dimens

const val OUTDATED_TEXT_TAG = "outdated_text"
const val OUTDATED_UPDATE_TAG = "outdated_update"

/**
 * D165: the app is older than the network's minimum. A non-dismissable strip under the top bar; «Обновить» (only when the
 * news already holds a newer APK) opens the news chat. Text starts on the 16 dp gutter, the button ends on it (D160).
 */
@Composable
fun OutdatedBanner(onUpdate: (() -> Unit)?, modifier: Modifier = Modifier) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
        Row(Modifier.heightIn(min = Dimens.minTouch).padding(start = Dimens.screenGutter, end = Dimens.screenGutter, top = Dimens.s4, bottom = Dimens.s4),
            verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.outdated_banner), style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f).testTag(OUTDATED_TEXT_TAG))
            if (onUpdate != null) TextButton(onClick = onUpdate, contentPadding = PaddingValues(start = Dimens.s12, end = 0.dp),
                modifier = Modifier.heightIn(min = Dimens.minTouch).testTag(OUTDATED_UPDATE_TAG)) {
                Text(stringResource(R.string.outdated_update))
            }
        }
    }
}
