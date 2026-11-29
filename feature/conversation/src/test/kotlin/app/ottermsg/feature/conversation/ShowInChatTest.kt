package app.ottermsg.feature.conversation

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.lifecycle.SavedStateHandle
import app.ottermsg.core.data.media.PhotoStore
import app.ottermsg.core.data.messaging.ConversationStore
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.entity.ConversationEntity
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.ui.components.DeliveryStatus
import app.ottermsg.core.ui.theme.OtterTheme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** D149: «Показать в чате» in a photo viewer opened from «Вложения»; the chat opens scrolled to that message once. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class ShowInChatTest {
    @get:Rule val compose = createComposeRule()

    private val dispatcher = StandardTestDispatcher()
    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private class Photos : PhotoStore {
        override fun observe(conversationId: Long) = flowOf(emptyMap<Long, AttachmentEntity>())
        override fun observeOne(localId: Long) = flowOf<AttachmentEntity?>(null)
        override suspend fun download(localId: Long) {}
        override suspend fun load(localId: Long, maxPx: Int): Bitmap? = null
        override suspend fun thumb(localId: Long): Bitmap? = null
        override fun galleryNeedsPermission() = false
        override suspend fun saveToGallery(localId: Long) = true
        override suspend fun importPicked(uri: Uri): File? = null
        override fun newCameraFile() = File("x")
        override fun discard(file: File) {}
    }

    private class Store : ConversationStore {
        override fun observeMessages(conversationId: Long) = MutableStateFlow<List<MessageEntity>>(emptyList())
        override fun observeConversation(conversationId: Long) = MutableStateFlow<ConversationEntity?>(null)
        override suspend fun sendText(conversationId: Long, text: String): Long? = null
        override suspend fun retry(localId: Long) = true
        override suspend fun deleteLocal(localId: Long) {}
        override suspend fun setDraft(conversationId: Long, draft: String) {}
        override suspend fun markConversationRead(conversationId: Long) {}
    }

    @Test fun viewerFromMediaShowsShowInChat() {
        var showInChat by mutableStateOf<(() -> Unit)?>(null)
        var taps = 0
        val image = Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF4F8A8B.toInt()) }.asImageBitmap()
        compose.setContent { OtterTheme { PhotoViewerScreen(image, corrupt = false, onBack = {}, onSave = {}, onShowInChat = showInChat) } }
        compose.onNodeWithText("Показать в чате").assertDoesNotExist()
        showInChat = { taps++ }
        compose.onNodeWithText("Показать в чате").performClick()
        assertEquals(1, taps)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/viewer_show_in_chat.png")
    }

    @Test fun viewerViewModelKnowsTheChatOnlyFromMedia() {
        assertEquals(-1L, PhotoViewerViewModel(Photos(), SavedStateHandle(mapOf("localId" to 5L))).chatId)
        assertEquals(7L, PhotoViewerViewModel(Photos(), SavedStateHandle(mapOf("localId" to 5L, PhotoViewerViewModel.ARG_CHAT to 7L))).chatId)
    }

    @Test fun focusIsReadOnce() {
        val state = SavedStateHandle(mapOf("id" to 1L, ConversationViewModel.ARG_FOCUS to 42L))
        val vm = ConversationViewModel(Store(), Photos(), state)
        assertEquals(42L, vm.focus.value)
        vm.focusShown()
        assertEquals(-1L, vm.focus.value)
        assertEquals(-1L, state.get<Long>(ConversationViewModel.ARG_FOCUS))
        assertEquals(-1L, ConversationViewModel(Store(), Photos(), SavedStateHandle(mapOf("id" to 1L))).focus.value)
    }

    @Test fun conversationScrollsToTheFocusedMessage() {
        val items = (1..80L).map { i ->
            ConversationItem.Bubble(MessageUi(i, i % 2 == 0L, "Сообщение $i", i * 1000, DeliveryStatus.DELIVERED, false, "Анна"), true, true)
        }
        val ui = ConversationUi(loaded = true, title = "Анна", items = items, lastIncomingId = 79)
        var shown = 0
        compose.setContent { OtterTheme { ConversationScreen(ui, "", false, {}, {}, {}, {}, {}, focus = 10L, onFocusShown = { shown++ }) } }
        compose.waitForIdle()
        // a bubble is one TalkBack unit: its text is in the content description
        compose.onNodeWithContentDescription("Сообщение 10,", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Сообщение 80,", substring = true).assertDoesNotExist()
        assertEquals(1, shown)
    }

    /** A focus on a message no longer in the chat is dropped: new messages count in the pill again. */
    @Test fun missingFocusIsDroppedAndNewMessagesStillCount() {
        fun bubble(i: Long) =
            ConversationItem.Bubble(MessageUi(i, false, "Сообщение $i", i * 1000, DeliveryStatus.DELIVERED, false, "Анна"), true, true)
        var ui by mutableStateOf(ConversationUi(loaded = true, title = "Анна", items = (1..80L).map(::bubble), lastIncomingId = 80))
        var focus by mutableStateOf(999L)
        compose.setContent {
            OtterTheme { ConversationScreen(ui, "", false, {}, {}, {}, {}, {}, focus = focus, onFocusShown = { focus = -1L }) }
        }
        compose.waitForIdle()
        assertEquals(-1L, focus)
        compose.onNode(androidx.compose.ui.test.hasScrollToIndexAction()).performScrollToIndex(60)
        ui = ui.copy(items = (1..81L).map(::bubble), lastIncomingId = 81)
        compose.waitForIdle()
        compose.onNodeWithText("1", useUnmergedTree = true).assertExists() // the new-messages pill
    }
}
