package app.ottermsg.feature.onboarding.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import app.ottermsg.core.ui.components.LocalViewportHeight
import app.ottermsg.core.ui.components.OtterTopBar
import app.ottermsg.core.ui.theme.Dimens

/** Common layout: top bar, scrollable content, primary action pinned above the keyboard/navigation bar. */
@Composable
internal fun OnboardingScaffold(
    title: String,
    onBack: (() -> Unit)?,
    bottom: @Composable ColumnScope.() -> Unit,
    centred: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { OtterTopBar(title = title, onBack = onBack) },
        bottomBar = {
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(Dimens.screenGutter),
                verticalArrangement = Arrangement.spacedBy(Dimens.s8),
                content = bottom,
            )
        },
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            CompositionLocalProvider(LocalViewportHeight provides maxHeight) {
                // centred (D160 item 24): the block sits in the middle of the area above the buttons; still scrolls when it
                // does not fit (large fonts)
                Column(
                    Modifier.fillMaxSize().testTag("onb_content").verticalScroll(rememberScrollState())
                        .then(if (centred) Modifier.heightIn(min = maxHeight) else Modifier)
                        .padding(horizontal = Dimens.screenGutter),
                    verticalArrangement = if (centred) Arrangement.spacedBy(Dimens.s16, Alignment.CenterVertically)
                    else Arrangement.spacedBy(Dimens.s16),
                    horizontalAlignment = if (centred) Alignment.CenterHorizontally else Alignment.Start,
                    content = content,
                )
            }
        }
    }
}

@Composable
internal fun PrimaryButton(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.minTouch)) { Text(text, textAlign = TextAlign.Center) }
}

@Composable
internal fun SecondaryButton(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    androidx.compose.material3.OutlinedButton(onClick = onClick, enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.minTouch)) { Text(text, textAlign = TextAlign.Center) }
}

@Composable
internal fun BodyText(text: String, modifier: Modifier = Modifier, textAlign: TextAlign? = null) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, modifier = modifier,
        textAlign = textAlign)
}

/** D160 item 24: spinner above its text, centred; the scaffold (`centred = true`) puts the block in the screen's middle. */
@Composable
internal fun ProgressBlock(text: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().testTag("onb_progress"), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Dimens.s16)) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    }
}
