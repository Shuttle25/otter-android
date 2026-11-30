package app.ottermsg.feature.onboarding.screens

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.ottermsg.core.ui.components.PhraseGrid
import app.ottermsg.core.ui.components.SecureWindow
import app.ottermsg.core.ui.theme.Dimens
import app.ottermsg.feature.onboarding.R

@Composable
fun PhraseScreen(words: List<String>, onDone: () -> Unit, onBack: () -> Unit) {
    SecureWindow()
    OnboardingScaffold(
        title = stringResource(R.string.onb_phrase_title), onBack = onBack,
        bottom = { PrimaryButton(stringResource(R.string.onb_phrase_done), onDone) },
    ) {
        BodyText(stringResource(R.string.onb_phrase_text))
        Surface(color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.large) {
            PhraseGrid(words, Modifier.padding(Dimens.s16))
        }
    }
}
