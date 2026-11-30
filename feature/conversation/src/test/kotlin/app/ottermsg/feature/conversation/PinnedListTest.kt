package app.ottermsg.feature.conversation

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import app.ottermsg.core.data.messaging.ConversationStore
import app.ottermsg.core.data.pins.PinStore
import app.ottermsg.core.database.entity.ConversationEntity
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.entity.PinEntity
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.ZoneOffset

/** D161: «Закреплённые сообщения». */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class PinnedListTest {
    @get:Rule val compose = createComposeRule()

    private val day = 86_400_000L
    private val pins = listOf(
        PinUi(3, PinSnippet.Text("Код от домофона 1234"), "Анна", false, 120 * day, shared = true),
        PinUi(2, PinSnippet.Photo("Дача, вид с веранды"), "", true, 100 * day, shared = false),
        PinUi(1, PinSnippet.Text("Список покупок: хлеб, молоко, яблоки, сыр, гречка, масло, чай и ещё что-нибудь к чаю на выходные"),
            "Анна", false, 40 * day, shared = true),
    )

    private class Calls { val opened = mutableListOf<Long>(); val unpins = mutableListOf<Pair<Long, Boolean>>() }

    private fun show(ui: PinnedListUi, c: Calls) = compose.setContent {
        OtterTheme(ThemeMode.LIGHT) {
            PinnedListScreen(ui, {}, { c.opened += it }, { id, all -> c.unpins += id to all }, zone = ZoneOffset.UTC)
        }
    }

    @Test fun rowsNewestFirstWithSenderDateSnippet() {
        val c = Calls()
        show(PinnedListUi(true, pins, canShare = true), c)
        compose.onNodeWithText("Закреплённые сообщения").assertExists()
        compose.onNodeWithText("Вы").assertExists()
        compose.onNodeWithText("1 мая").assertExists() // day 120 of 1970
        compose.onNodeWithText("📷 Фото · Дача, вид с веранды").assertExists()
        val tops = listOf("Код от домофона 1234", "📷 Фото · Дача, вид с веранды", "Список покупок", ).map {
            compose.onNodeWithText(it, substring = true, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
        }
        assertEquals(tops.sorted(), tops)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m15_list.png")
        compose.onNodeWithText("📷 Фото · Дача, вид с веранды").performClick()
        assertEquals(listOf(2L), c.opened)
    }

    @Test fun unpinFollowsTheDialogRules() {
        val c = Calls()
        show(PinnedListUi(true, pins, canShare = true), c)
        val buttons = compose.onAllNodesWithContentDescription("Открепить")
        buttons[1].performClick() // local pin: at once
        assertEquals(listOf(2L to false), c.unpins)
        buttons[0].performClick() // shared: asks
        compose.onNodeWithText("Открепить сообщение?").assertExists()
        compose.onNodeWithText("Только у меня").performClick()
        assertEquals(listOf(2L to false, 3L to false), c.unpins)
        buttons[2].performClick()
        compose.onNodeWithText("Открепить у всех").performClick()
        assertEquals(3, c.unpins.size)
        assertEquals(1L to true, c.unpins.last())
    }

    @Test fun sharedPinWithoutSharingUnpinsHereAtOnce() {
        val c = Calls()
        show(PinnedListUi(true, pins.take(1), canShare = false), c)
        compose.onAllNodesWithContentDescription("Открепить")[0].performClick()
        compose.onNodeWithText("Открепить сообщение?").assertDoesNotExist()
        assertEquals(listOf(3L to false), c.unpins)
    }

    @Test fun empty() {
        show(PinnedListUi(true, emptyList()), Calls())
        compose.onNodeWithText("Нет закреплённых сообщений").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m15_list_empty.png")
    }

    @Test fun viewModelJoinsPinsWithMessages() = runTest(StandardTestDispatcher().also { Dispatchers.setMain(it) }) {
        try {
            val anna = ByteArray(16) { 0x0A }
            val msgs = (1..3L).map {
                MessageEntity(it, ByteArray(16) { _ -> it.toByte() }, 5, anna, false, it, it, "m$it", MessageStatus.READ, MessageKind.TEXT)
            }
            val store = object : ConversationStore {
                override fun observeMessages(conversationId: Long) = MutableStateFlow(msgs)
                override fun observeConversation(conversationId: Long) = MutableStateFlow<ConversationEntity?>(ConversationEntity(5, anna, "Анна", 0))
                override suspend fun sendText(conversationId: Long, text: String): Long? = null
                override suspend fun retry(localId: Long) = true
                override suspend fun deleteLocal(localId: Long) {}
                override suspend fun setDraft(conversationId: Long, draft: String) {}
                override suspend fun markConversationRead(conversationId: Long) {}
            }
            val unpinned = mutableListOf<String>()
            val pinStore = object : PinStore {
                override fun observe(cid: Long) = MutableStateFlow(listOf(3L, 1L).map {
                    PinEntity(5, ByteArray(16) { _ -> it.toByte() }, anna, shared = it == 3L, pinnedBy = anna, pinnedMs = it, updatedMs = it)
                })
                override suspend fun unpin(localId: Long, everyone: Boolean): Boolean { unpinned += "$localId $everyone"; return true }
            }
            val vm = PinnedListViewModel(store, pinStore, SavedStateHandle(mapOf(PinnedListViewModel.ARG_CID to 5L)))
            vm.ui.launchIn(backgroundScope)
            runCurrent()
            assertEquals(listOf(3L, 1L), vm.ui.value.pins.map { it.localId })
            assertEquals(listOf("Анна", "Анна"), vm.ui.value.pins.map { it.senderName })
            assertTrue(vm.ui.value.canShare)
            vm.unpin(3, true); runCurrent()
            assertEquals(listOf("3 true"), unpinned)
        } finally { Dispatchers.resetMain() }
    }
}
