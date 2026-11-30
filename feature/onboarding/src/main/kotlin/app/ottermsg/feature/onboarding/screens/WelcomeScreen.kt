package app.ottermsg.feature.onboarding.screens

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.ottermsg.core.ui.components.OtterIllustration
import app.ottermsg.core.ui.R as UiR
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import app.ottermsg.feature.onboarding.R

@Composable
fun WelcomeScreen(onJoin: () -> Unit, onRestore: () -> Unit = {}) {
    OnboardingScaffold(title = "", onBack = null, bottom = {
        PrimaryButton(stringResource(R.string.onb_welcome_join), onJoin)
        SecondaryButton(stringResource(R.string.onb_welcome_restore), onRestore)
    }, centred = true) {
        // D160 item 24: picture, title and texts centred as one block above the buttons
        OtterIllustration(UiR.drawable.otter_welcome, maxSize = 200.dp,
            modifier = Modifier.align(Alignment.CenterHorizontally).testTag("welcome_picture"))
        Text(stringResource(R.string.onb_welcome_title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().semantics { heading() })
        BodyText(stringResource(R.string.onb_welcome_text), Modifier.fillMaxWidth(), TextAlign.Center)
        Text(stringResource(R.string.onb_welcome_privacy), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}
