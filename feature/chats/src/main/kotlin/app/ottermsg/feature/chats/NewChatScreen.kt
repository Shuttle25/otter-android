package app.ottermsg.feature.chats

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.PersonSearch
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ottermsg.core.data.directory.UsernameLookup
import app.ottermsg.core.database.entity.ContactEntity
import app.ottermsg.core.ui.components.OtterAvatar
import app.ottermsg.core.ui.components.PersonCard
import app.ottermsg.core.ui.components.LeadingSlot
import app.ottermsg.core.ui.components.OtterEmptyState
import app.ottermsg.core.ui.components.OtterTopBar
import app.ottermsg.core.ui.theme.Dimens

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewChatRoute(onBack: () -> Unit, onOpen: (Long) -> Unit, onInvite: () -> Unit, onNewGroup: () -> Unit = {}, vm: NewChatViewModel = hiltViewModel()) {
    val shown by vm.shown.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val failed by vm.failed.collectAsStateWithLifecycle()
    val searching by vm.searching.collectAsStateWithLifecycle()
    val person by vm.person.collectAsStateWithLifecycle()
    NewChatScreen(shown, query, vm::onQuery, onFind = vm::find, searching = searching, failed = failed,
        onPick = { vm.open(it, onOpen) }, onBack = onBack, onInvite = onInvite, onNewGroup = onNewGroup)
    person?.let { p ->
        ModalBottomSheet(onDismissRequest = vm::dismissPerson) {
            PersonCard(p.contact.displayName, p.contact.username, p.contact.userId, p.hasChat,
                onWrite = { vm.dismissPerson(); vm.open(p.contact.userId, onOpen) })
        }
    }
}

/**
 * «Написать»: a search field over the catalog (name or `@username`, D136) and, for a valid username nobody in the list
 * has exactly, the row «Найти @name» (exact lookup, D137).
 */
@Composable
internal fun NewChatScreen(
    contacts: List<ContactEntity>?, query: String, onQuery: (String) -> Unit, onFind: () -> Unit, searching: Boolean,
    failed: UsernameLookup.Result?, onPick: (ByteArray) -> Unit, onBack: () -> Unit, onInvite: () -> Unit, onNewGroup: () -> Unit,
) {
    val offer = contacts?.let { findOffer(it, query) }
    Scaffold(containerColor = MaterialTheme.colorScheme.background,
        topBar = { OtterTopBar(stringResource(R.string.newchat_title), onBack = onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(query, onQuery, singleLine = true,
                // D160 item 15: one line with an ellipsis, even at a large font on a narrow phone
                label = { Text(stringResource(R.string.newchat_search), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("newchat_search_label")) },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { if (offer != null && !searching) onFind() }),
                modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.screenGutter, vertical = Dimens.s8))
            lookupMessage(failed)?.let {
                Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = Dimens.screenGutter).semantics { liveRegion = LiveRegionMode.Polite })
            }
            val list = contacts.orEmpty()
            val empty = contacts != null && list.isEmpty() && query.isBlank()
            // an empty catalog: the list keeps only its action rows and the empty state is centred in the space below
            LazyColumn(Modifier.fillMaxWidth().let { if (empty) it else it.weight(1f) }) {
                if (query.isBlank()) {
                    item { ActionRow(stringResource(R.string.newchat_group), Icons.Outlined.GroupAdd, onNewGroup) }
                    item { ActionRow(stringResource(R.string.newchat_invite), Icons.Outlined.PersonAdd, onInvite) }
                    item { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant) }
                }
                if (offer != null) item {
                    ActionRow(stringResource(R.string.newchat_find, offer), Icons.Outlined.PersonSearch) { if (!searching) onFind() }
                }
                items(list, key = { it.userId.contentHashCode() }) { c ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = Dimens.settingsRowWithCaptionMin).clickable { onPick(c.userId) }
                            .padding(horizontal = Dimens.screenGutter, vertical = Dimens.s8).semantics(mergeDescendants = true) {},
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OtterAvatar(c.displayName, c.userId)
                        Spacer(Modifier.width(Dimens.s12))
                        Column {
                            Text(c.displayName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("row_text"))
                            if (c.username.isNotEmpty()) Text("@" + c.username, style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (empty) OtterEmptyState(stringResource(R.string.newchat_empty), Modifier.weight(1f))
        }
    }
}

/**
 * D160 item 13: «Новая группа», «Пригласить в семью» (and «Найти @name») get a tinted circle as wide as the contacts'
 * avatars + the same 12 dp gap and row height, so every text in the list starts on one line (76 dp).
 */
@Composable
private fun ActionRow(text: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = Dimens.settingsRowWithCaptionMin).clickable(onClick = onClick)
            .padding(horizontal = Dimens.screenGutter, vertical = Dimens.s8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LeadingSlot(Dimens.avatarList, tint = MaterialTheme.colorScheme.primaryContainer) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.width(Dimens.s12))
        Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).testTag("row_text"))
    }
}
