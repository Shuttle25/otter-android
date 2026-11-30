package app.ottermsg.feature.conversation

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource

/**
 * «Закрепить сообщение?» (D161): 1:1 «У обоих» (a name can't be declined: «у Анна») / group «У всех», then «Только у меня» and «Отмена», stacked
 * (long labels). [onChoice] gets shared = true for the first choice.
 */
@Composable
fun PinChoiceDialog(peerName: String?, isGroup: Boolean, onChoice: (shared: Boolean) -> Unit, onDismiss: () -> Unit) {
    val everyone = if (isGroup || peerName == null) stringResource(R.string.pin_for_all) else stringResource(R.string.pin_for_both)
    ChoiceDialog(stringResource(R.string.pin_title), everyone, onFirst = { onChoice(true) }, onSecond = { onChoice(false) }, onDismiss)
}

/** «Открепить сообщение?» for a shared pin: «Открепить у всех» / «Только у меня» / «Отмена». */
@Composable
fun UnpinChoiceDialog(onChoice: (everyone: Boolean) -> Unit, onDismiss: () -> Unit) {
    ChoiceDialog(stringResource(R.string.unpin_title), stringResource(R.string.unpin_for_all),
        onFirst = { onChoice(true) }, onSecond = { onChoice(false) }, onDismiss)
}

@Composable
private fun ChoiceDialog(title: String, first: String, onFirst: () -> Unit, onSecond: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = onFirst) { Text(first) }
                TextButton(onClick = onSecond) { Text(stringResource(R.string.pin_only_me)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.conv_cancel)) }
            }
        },
    )
}
