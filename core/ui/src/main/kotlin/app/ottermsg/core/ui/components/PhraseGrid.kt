package app.ottermsg.core.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.ottermsg.core.ui.theme.Dimens

/**
 * D160: recovery words in two columns, 1–12 left and 13–24 right; numbers right-aligned in a fixed 28 dp column with
 * tabular digits (rule 7), so every word of a column starts on one line. TalkBack keeps one node per word reading
 * «1. слово», as the old one-text rows did.
 */
@Composable
fun PhraseGrid(words: List<String>, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.bodyLarge) {
    val half = (words.size + 1) / 2
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.s16)) {
        for (col in 0..1) Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Dimens.s8)) {
            for (i in col * half until minOf(words.size, (col + 1) * half)) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}.", modifier = Modifier.width(28.dp).clearAndSetSemantics {}, textAlign = TextAlign.End,
                    style = style.copy(fontFeatureSettings = "tnum"), softWrap = false, maxLines = 1,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(Dimens.s8))
                Text(words[i], style = style, modifier = Modifier.testTag("phrase_word_$i")
                    .clearAndSetSemantics { text = AnnotatedString("${i + 1}. ${words[i]}") })
            }
        }
    }
}
