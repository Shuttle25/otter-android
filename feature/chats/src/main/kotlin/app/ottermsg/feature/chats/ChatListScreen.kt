package app.ottermsg.feature.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import app.ottermsg.core.ui.callLineText
import app.ottermsg.core.ui.components.DeliveryStatusIcon
import app.ottermsg.core.ui.components.OtterAvatar
import app.ottermsg.core.ui.components.OtterEmptyState
import app.ottermsg.core.ui.components.OtterTopBar
import app.ottermsg.core.ui.components.deliveryStatusLabel
import app.ottermsg.core.ui.components.groupEventText
import app.ottermsg.core.ui.theme.Dimens
import app.ottermsg.core.ui.R as UiR

@Composable
fun ChatListRoute(myName: String, mySeed: ByteArray, onOpen: (Long) -> Unit, onNewChat: () -> Unit, onSettings: () -> Unit, vm: ChatListViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val names by vm.names.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()
    val outdated by vm.outdated.collectAsStateWithLifecycle()
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column {
                val settingsLabel = stringResource(R.string.chats_settings)
                OtterTopBar(title = stringResource(R.string.chats_title), actions = {
                    IconButton(onClick = onSettings, modifier = Modifier.semantics { contentDescription = settingsLabel }) {
                        OtterAvatar(myName, mySeed, Dimens.avatarTopBar - Dimens.s8)
                    }
                })
                ConnectionBanner(connection)
                outdated?.let { o ->
                    val newsId = (state as? ChatListState.Content)?.rows?.firstOrNull { it.news }?.id
                    OutdatedBanner(onUpdate = if (o.hasUpdate && newsId != null) ({ onOpen(newsId) }) else null)
                }
            }
        },
        floatingActionButton = {
            // The empty state has its own "Написать" button: no second one.
            if (state != ChatListState.Empty) ExtendedFloatingActionButton(onClick = onNewChat, icon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                text = { Text(stringResource(R.string.chats_write)) })
        },
    ) { padding ->
        when (val s = state) {
            ChatListState.Loading -> Box(Modifier.fillMaxSize().padding(padding)) // local and fast: no skeleton
            ChatListState.Empty -> OtterEmptyState(
                title = stringResource(R.string.chats_empty_title), text = stringResource(R.string.chats_empty),
                modifier = Modifier.padding(padding), illustration = UiR.drawable.otter_no_chats, illustrationMax = 180.dp,
                action = stringResource(R.string.chats_write), onAction = onNewChat,
            )
            is ChatListState.Content -> LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                items(s.rows, key = { it.id }) { row -> ChatRowItem(row, mySeed, names, onToggleMute = vm::setMuted) { onOpen(row.id) } }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun ChatRowItem(row: ChatRow, me: ByteArray, names: Names, onToggleMute: (Long, Boolean) -> Unit = { _, _ -> }, onClick: () -> Unit) {
    val title = if (row.news) stringResource(R.string.news_title) else row.title
    val body = when {
        row.location == LocationPreview.LIVE -> stringResource(R.string.chats_preview_live_location)
        row.location == LocationPreview.PIN -> stringResource(R.string.chats_preview_location)
        row.file -> if (row.preview.isNullOrBlank()) stringResource(R.string.chats_preview_file)
            else stringResource(R.string.chats_preview_file_caption, row.preview)
        !row.photo -> row.preview
        row.preview.isNullOrBlank() -> stringResource(R.string.chats_preview_photo)
        else -> stringResource(R.string.chats_preview_photo_caption, row.preview)
    }
    val res = LocalContext.current.resources
    val preview = when {
        row.callOutcome != null -> callLineText(res, row.callOutcome, row.callDurationS)
        row.resetBy != null -> stringResource(R.string.chats_system_reset, row.resetBy)
        row.keyChangedBy != null -> stringResource(R.string.chats_system_key_changed, row.keyChangedBy)
        row.event != null -> groupEventText(row.event, me, names::of)
        row.previewIsSystem -> stringResource(R.string.chats_undecryptable)
        body == null -> ""
        row.outgoing -> stringResource(R.string.chats_you, body)
        row.authorName != null -> stringResource(R.string.chats_author, row.authorName, body)
        else -> body
    }
    val statusLabel = row.status?.let { stringResource(deliveryStatusLabel(it)) }
    val unreadLabel = if (row.unread > 0) stringResource(R.string.chats_unread, row.unread) else null
    var menu by remember { mutableStateOf(false) }
    val mutedLabel = if (row.muted) stringResource(R.string.chats_muted_label) else null
    val badgeBg = if (row.muted) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.primary
    val badgeFg = if (row.muted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimary
    Box {
    Row(
        Modifier.fillMaxWidth().heightIn(min = Dimens.settingsRowWithCaptionMin).combinedClickable(onClick = onClick, onLongClick = { menu = true },
            onLongClickLabel = stringResource(if (row.muted) R.string.chats_unmute else R.string.chats_mute))
            .padding(horizontal = Dimens.screenGutter, vertical = Dimens.s8)
            .semantics(mergeDescendants = true) {
                contentDescription = listOfNotNull(title, mutedLabel, preview.ifEmpty { null }, statusLabel, row.time, unreadLabel).joinToString(", ")
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OtterAvatar(title, row.seed, family = row.family, news = row.news)
        Spacer(Modifier.width(Dimens.s12))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (row.muted) Icon(Icons.Outlined.NotificationsOff, contentDescription = null,
                        modifier = Modifier.padding(start = Dimens.s4).size(with(LocalDensity.current) { 16.sp.toDp() }), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(row.time, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (row.status != null) { DeliveryStatusIcon(row.status, ink = MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.width(Dimens.s4)) }
                Text(preview, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontStyle = if (row.previewIsSystem || row.event != null || row.resetBy != null ||
                        row.keyChangedBy != null) FontStyle.Italic else FontStyle.Normal,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (row.unread > 0) {
                    Box(Modifier.padding(start = Dimens.s8).background(badgeBg, CircleShape)
                        .padding(horizontal = 7.dp, vertical = 1.dp)) {
                        Text(row.unread.toString(), color = badgeFg, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
        DropdownMenuItem(text = { Text(stringResource(if (row.muted) R.string.chats_unmute else R.string.chats_mute)) },
            leadingIcon = { Icon(if (row.muted) Icons.Outlined.Notifications else Icons.Outlined.NotificationsOff, null) },
            onClick = { menu = false; onToggleMute(row.id, !row.muted) })
    }
    }
}
