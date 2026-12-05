package app.ottermsg.core.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import app.ottermsg.core.ui.R
import app.ottermsg.core.ui.theme.Dimens

/** Test tag of the field's magnifier. */
const val SEARCH_ICON_TAG = "search_icon"
/** Test tag of the field's one-line label (D160 item 15). */
const val SEARCH_LABEL_TAG = "search_label"

/**
 * The one search field (M18 F12: New chat, New group): a magnifier in front, one line, the search key on the keyboard,
 * and a clear button (a 48 dp target at the trailing edge) while there is text. [onSearch] runs on the search key; without it the key closes the keyboard.
 */
@Composable
fun OtterSearchField(
    value: String, onValueChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text, onSearch: (() -> Unit)? = null,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    OutlinedTextField(value, onValueChange, singleLine = true,
        // D160 item 15: one line with an ellipsis, even at a large font on a narrow phone
        label = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag(SEARCH_LABEL_TAG)) },
        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.testTag(SEARCH_ICON_TAG)) },
        trailingIcon = if (value.isEmpty()) null else ({
            IconButton(onClick = { onValueChange("") }, modifier = Modifier.size(Dimens.minTouch)) {
                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.ui_search_clear))
            }
        }),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { if (onSearch != null) onSearch() else keyboard?.hide() }),
        modifier = modifier.fillMaxWidth().padding(horizontal = Dimens.screenGutter, vertical = Dimens.s8))
}
