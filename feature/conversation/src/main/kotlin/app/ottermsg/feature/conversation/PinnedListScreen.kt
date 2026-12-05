package app.ottermsg.feature.conversation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.hilt.navigation.compose.hiltViewModel
import app.ottermsg.core.data.messaging.ConversationStore
import app.ottermsg.core.data.pins.PinStore
import app.ottermsg.core.ui.components.OtterEmptyState
import app.ottermsg.core.ui.components.OtterTopBar
import app.ottermsg.core.ui.theme.Dimens
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject

/** «Закреплённые сообщения» (D161): the visible pins, newest first; [canShare] = shared pins ask before unpinning. */
data class PinnedListUi(val loaded: Boolean = false, val pins: List<PinUi> = emptyList(), val canShare: Boolean = false)

@HiltViewModel
class PinnedListViewModel @Inject constructor(
    store: ConversationStore, private val pinStore: PinStore, savedState: SavedStateHandle,
) : ViewModel() {
    val conversationId: Long = checkNotNull(savedState.get<Long>(ARG_CID)) { "conversation id missing" }

    /** The same mapping as the chat (names, «only on this phone» rules), so the list and the strip always agree. */
    val ui: StateFlow<PinnedListUi> = combine(
        combine(store.observeConversation(conversationId), store.observeMessages(conversationId), store.observeGroup(conversationId)) { c, m, g ->
            Triple(c, m, g)
        },
        store.observeContacts(), store.observeRevokedIds(), store.observeRekeyingIds(), pinStore.observe(conversationId),
    ) { (conv, msgs, group), contacts, revoked, rekeying, pins ->
        val u = conversationUi(conv, msgs, group, contacts, ByteArray(0), ZoneId.systemDefault(), revoked = revoked, rekeying = rekeying,
            pins = pins)
        PinnedListUi(true, u.pins, u.canSharePins)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PinnedListUi())

    fun unpin(localId: Long, everyone: Boolean) = viewModelScope.launch { pinStore.unpin(localId, everyone) }

    companion object { const val ARG_CID = "cid" }
}

@Composable
fun PinnedListRoute(onBack: () -> Unit, onOpenMessage: (Long) -> Unit, vm: PinnedListViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    PinnedListScreen(ui, onBack, onOpenMessage, onUnpin = { id, all -> vm.unpin(id, all) })
}

/**
 * Rows: sender, date (`d MMM`), two lines of the message and an «Открепить» button (a crossed pin). A tap opens the chat at
 * that message. Unpinning follows the chat's rules: a shared pin asks «Открепить у всех» / «Только у меня».
 */
@Composable
fun PinnedListScreen(
    ui: PinnedListUi, onBack: () -> Unit, onOpen: (Long) -> Unit, onUnpin: (localId: Long, everyone: Boolean) -> Unit,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    var unpinChoice by rememberSaveable { mutableStateOf<Long?>(null) }
    val locale = LocalConfiguration.current.locales[0]
    val dates = DateTimeFormatter.ofPattern("d MMM", locale)
    val you = stringResource(R.string.pins_you)
    val unpinLabel = stringResource(R.string.unpin_action)
    Scaffold(containerColor = MaterialTheme.colorScheme.background,
        topBar = { OtterTopBar(stringResource(R.string.pins_title), onBack = onBack) }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (ui.loaded && ui.pins.isEmpty()) OtterEmptyState(stringResource(R.string.pins_empty), icon = Icons.Outlined.PushPin)
            LazyColumn(Modifier.fillMaxSize()) {
                items(ui.pins, key = { it.localId }) { p ->
                    Row(Modifier.fillMaxWidth().heightIn(min = Dimens.settingsRowMin), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable { onOpen(p.localId) }.semantics(mergeDescendants = true) {}
                            .padding(start = Dimens.screenGutter, top = Dimens.s12, bottom = Dimens.s12)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(if (p.outgoing) you else p.senderName, style = MaterialTheme.typography.titleSmall, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                Spacer(Modifier.width(Dimens.s8))
                                Text(dates.format(Instant.ofEpochMilli(p.sentMs).atZone(zone)), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(pinSnippetText(p.snippet), style = MaterialTheme.typography.bodyMedium, maxLines = 2,
                                overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { if (p.shared && ui.canShare) unpinChoice = p.localId else onUnpin(p.localId, false) },
                            modifier = Modifier.padding(end = Dimens.s4)) { UnpinIcon(unpinLabel) }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
    unpinChoice?.let { id ->
        UnpinChoiceDialog(onChoice = { everyone -> unpinChoice = null; onUnpin(id, everyone) }, onDismiss = { unpinChoice = null })
    }
}

/** A push pin crossed out (material icons have no «unpin» glyph). */
@Composable
private fun UnpinIcon(contentDescription: String) {
    val color = LocalContentColor.current
    Icon(Icons.Outlined.PushPin, contentDescription, Modifier.drawWithContent {
        drawContent()
        val w = 2.dp.toPx()
        drawLine(color, Offset(size.width * 0.12f, size.height * 0.12f), Offset(size.width * 0.88f, size.height * 0.88f), w)
    })
}
