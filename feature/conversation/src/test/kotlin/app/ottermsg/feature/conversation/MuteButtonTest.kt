package app.ottermsg.feature.conversation

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import app.ottermsg.core.data.media.PhotoStore
import app.ottermsg.core.data.messaging.ConversationStore
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.entity.ConversationEntity
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.ZoneId

/** D146: the bell in every chat's top bar (1:1, group, news) and its view-model side. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class MuteButtonTest {
    @get:Rule val compose = createComposeRule()

    private class Store(conv: ConversationEntity) : ConversationStore {
        val conv = MutableStateFlow<ConversationEntity?>(conv)
        val muted = mutableListOf<Pair<Long, Boolean>>()
        override fun observeMessages(conversationId: Long) = MutableStateFlow<List<MessageEntity>>(emptyList())
        override fun observeConversation(conversationId: Long) = conv
        override suspend fun sendText(conversationId: Long, text: String): Long? = null
        override suspend fun retry(localId: Long) = true
        override suspend fun deleteLocal(localId: Long) {}
        override suspend fun setDraft(conversationId: Long, draft: String) {}
        override suspend fun markConversationRead(conversationId: Long) {}
        override suspend fun sendPhoto(conversationId: Long, source: File, caption: String, edit: app.ottermsg.core.data.media.PhotoEdit?): Long? = null
        override suspend fun setMuted(conversationId: Long, muted: Boolean) {
            this.muted += conversationId to muted
            conv.value = conv.value?.copy(muted = muted)
        }
    }

    private class Photos : PhotoStore {
        override fun observe(conversationId: Long) = flowOf(emptyMap<Long, AttachmentEntity>())
        override fun observeOne(localId: Long) = flowOf<AttachmentEntity?>(null)
        override suspend fun download(localId: Long) {}
        override suspend fun load(localId: Long, maxPx: Int): Bitmap? = null
        override suspend fun thumb(localId: Long): Bitmap? = null
        override fun galleryNeedsPermission() = false
        override suspend fun saveToGallery(localId: Long) = true
        override suspend fun importPicked(uri: Uri): File? = null
        override fun newCameraFile() = File("camera.jpg")
        override fun discard(file: File) {}
    }

    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun mappingCarriesMute() {
        val conv = ConversationEntity(id = 1, peerUserId = ByteArray(16) { 2 }, title = "Анна", lastActivityMs = 1, muted = true)
        assertTrue(conversationUi(conv, emptyList(), null, emptyList(), ByteArray(0), ZoneId.of("UTC")).muted)
    }

    private fun show(ui: () -> ConversationUi, mode: ThemeMode = ThemeMode.LIGHT, onToggle: () -> Unit = {}) = compose.setContent {
        OtterTheme(mode) { ConversationScreen(ui(), "", false, {}, {}, {}, {}, {}, onToggleMute = onToggle) }
    }

    @Test fun bellInEveryChatAndToggles() {
        var taps = 0
        var ui by mutableStateOf(ConversationUi(loaded = true, title = "Анна", canCall = true, muted = false))
        show({ ui }, onToggle = { taps++ })
        compose.onNodeWithContentDescription("Выключить уведомления").performClick()
        assertEquals(1, taps)
        ui = ui.copy(muted = true)
        compose.onNodeWithContentDescription("Включить уведомления").assertExists()
        ui = ConversationUi(loaded = true, title = "Семья", isGroup = true, memberCount = 3, muted = false)
        compose.onNodeWithContentDescription("Выключить уведомления").assertExists()
        ui = ConversationUi(loaded = true, isNews = true, canWrite = false, muted = true)
        compose.onNodeWithContentDescription("Включить уведомления").assertExists()
        compose.onNodeWithContentDescription("Позвонить").assertDoesNotExist()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/conv_mute_news_light.png")
    }

    @Test fun screenshots() {
        var ui by mutableStateOf(ConversationUi(loaded = true, title = "Анна", canCall = true, muted = false))
        var mode by mutableStateOf(ThemeMode.LIGHT)
        compose.setContent { OtterTheme(mode) { ConversationScreen(ui, "", false, {}, {}, {}, {}, {}) } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/conv_mute_direct_unmuted_light.png")
        ui = ui.copy(muted = true)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/conv_mute_direct_light.png")
        mode = ThemeMode.DARK
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/conv_mute_direct_dark.png")
        ui = ui.copy(muted = false)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/conv_mute_direct_unmuted_dark.png")
    }

    @Test fun toggleCallsStoreAndEmits() = runTest(dispatcher) {
        val store = Store(ConversationEntity(1, ByteArray(16) { 2 }, "Анна", 0, muted = false))
        val vm = ConversationViewModel(store, Photos(), SavedStateHandle(mapOf("id" to 1L)))
        val events = mutableListOf<Boolean>()
        backgroundScope.launch { vm.muteEvents.toList(events) }
        backgroundScope.launch { vm.ui.collect {} }
        runCurrent()
        vm.toggleMute(); runCurrent()
        assertEquals(listOf(1L to true), store.muted)
        assertEquals(listOf(true), events)
    }

    @Test fun twoQuickTapsEndInTheOriginalState() = runTest(dispatcher) {
        val store = Store(ConversationEntity(1, ByteArray(16) { 2 }, "Анна", 0, muted = false))
        val vm = ConversationViewModel(store, Photos(), SavedStateHandle(mapOf("id" to 1L)))
        val events = mutableListOf<Boolean>()
        backgroundScope.launch { vm.muteEvents.toList(events) }
        runCurrent()
        vm.toggleMute(); vm.toggleMute(); runCurrent() // a double tap: no tap sees the state before the other's write
        assertEquals(listOf(1L to true, 1L to false), store.muted)
        assertEquals(listOf(true, false), events)
    }
}
