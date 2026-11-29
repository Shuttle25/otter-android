package app.ottermsg.feature.media

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import app.ottermsg.core.data.media.DownloadResult
import app.ottermsg.core.data.media.FileItem
import app.ottermsg.core.data.media.FileKind
import app.ottermsg.core.data.media.FileState
import app.ottermsg.core.data.media.FileStore
import app.ottermsg.core.data.media.FileUi
import app.ottermsg.core.data.media.LinkItem
import app.ottermsg.core.data.media.MediaItem
import app.ottermsg.core.data.media.PhotoStore
import app.ottermsg.core.data.media.PlaceItem
import app.ottermsg.core.data.media.SharedCounts
import app.ottermsg.core.data.media.SharedItem
import app.ottermsg.core.data.media.SharedMediaSource
import app.ottermsg.core.data.messaging.ConversationStore
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.entity.ContactEntity
import app.ottermsg.core.database.entity.ConversationEntity
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.ui.components.MediaPreview
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import app.ottermsg.core.data.calls.CallNotice
import app.ottermsg.core.data.calls.CallStarter
import app.ottermsg.core.data.calls.CallState
import app.ottermsg.core.data.calls.Peer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** D149: the contact profile (mockup 3) — view model, screen, routes and screenshots. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class ContactProfileTest {
    @get:Rule val compose = createComposeRule()

    private val peer = ByteArray(16) { 2 }
    private fun contact(name: String, user: String) = ContactEntity(peer, user, name, ByteArray(32), ByteArray(33), false, false, false, 1)

    private class Store(conv: ConversationEntity, contacts: List<ContactEntity>, revoked: Set<String> = emptySet()) : ConversationStore {
        val conv = MutableStateFlow<ConversationEntity?>(conv)
        val contacts = MutableStateFlow(contacts)
        val revoked = MutableStateFlow(revoked)
        val muted = mutableListOf<Pair<Long, Boolean>>()
        /** A slow write: a second tap that did not wait for it would read the old flag. */
        var writeDelayMs = 0L
        override fun observeMessages(conversationId: Long) = MutableStateFlow<List<MessageEntity>>(emptyList())
        override fun observeConversation(conversationId: Long) = conv
        override fun observeContacts() = contacts
        override fun observeRevokedIds() = revoked
        override suspend fun sendText(conversationId: Long, text: String): Long? = null
        override suspend fun retry(localId: Long) = true
        override suspend fun deleteLocal(localId: Long) {}
        override suspend fun setDraft(conversationId: Long, draft: String) {}
        override suspend fun markConversationRead(conversationId: Long) {}
        override suspend fun setMuted(conversationId: Long, muted: Boolean) {
            if (writeDelayMs > 0) delay(writeDelayMs)
            this.muted += conversationId to muted
            conv.value = conv.value?.copy(muted = muted)
        }
    }

    private class Media(val counts: SharedCounts, val recent: List<SharedItem> = emptyList()) : SharedMediaSource {
        override fun observePhotos(cid: Long) = flowOf(emptyList<MediaItem>())
        override fun observeFiles(cid: Long) = flowOf(emptyList<FileItem>())
        override fun observeLinks(cid: Long) = flowOf(emptyList<LinkItem>())
        override fun observePlaces(cid: Long) = flowOf(emptyList<PlaceItem>())
        override fun observeCounts(cid: Long) = flowOf(counts)
        override fun observeRecent(cid: Long, n: Int) = flowOf(recent.take(n))
    }

    private class Photos(val thumbs: Map<Long, Bitmap> = emptyMap()) : PhotoStore {
        override fun observe(conversationId: Long) = flowOf(emptyMap<Long, AttachmentEntity>())
        override fun observeOne(localId: Long) = flowOf<AttachmentEntity?>(null)
        override suspend fun download(localId: Long) {}
        override suspend fun load(localId: Long, maxPx: Int): Bitmap? = null
        override suspend fun thumb(localId: Long): Bitmap? = thumbs[localId]
        override fun galleryNeedsPermission() = false
        override suspend fun saveToGallery(localId: Long) = true
        override suspend fun importPicked(uri: Uri): File? = null
        override fun newCameraFile() = File("camera.jpg")
        override fun discard(file: File) {}
    }

    private class Files(val files: Map<Long, FileUi>) : FileStore {
        override fun observeFile(localId: Long): Flow<FileUi?> = flowOf(files[localId])
        override suspend fun downloadFile(localId: Long) = DownloadResult.NotAvailable
        override suspend fun cancel(localId: Long) {}
        override suspend fun contentUri(localId: Long): Uri? = null
        override fun downloadsNeedPermission() = false
        override suspend fun saveToDownloads(localId: Long) = false
    }

    private class Calls(var push: Boolean = true, state: CallState = CallState.Idle) : CallStarter {
        override val state = MutableStateFlow(state)
        override val notices = MutableSharedFlow<CallNotice>()
        val dialed = mutableListOf<Peer>()
        override suspend fun peerHasPush(peer: ByteArray) = push
        override fun dial(peer: Peer) { dialed += peer }
    }

    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun direct(muted: Boolean = false) = ConversationEntity(id = 7, peerUserId = peer, title = "Анна", lastActivityMs = 1, muted = muted)
    private fun vm(store: Store, media: SharedMediaSource = Media(SharedCounts(0, 0, 0, 0)), photos: PhotoStore = Photos(),
                   files: FileStore = FileStore.NONE, calls: CallStarter = CallStarter.NONE) =
        ContactProfileViewModel(store, MediaSummary(media, photos, files), SavedStateHandle(mapOf(ContactProfileViewModel.ARG_CID to 7L)), calls)

    // ---- view model ----

    @Test fun mapsContactCountsAndCall() = runTest(dispatcher) {
        val store = Store(direct(), listOf(contact("Анна Петрова", "anna")))
        val vm = vm(store, Media(SharedCounts(3, 2, 1, 0)))
        backgroundScope.launch { vm.ui.collect {} }
        runCurrent()
        val ui = vm.ui.value
        assertTrue(ui.loaded)
        assertEquals("Анна Петрова", ui.name)
        assertEquals("anna", ui.username)
        assertTrue(ui.canCall)
        assertFalse(ui.muted)
        assertEquals(SharedCounts(3, 2, 1, 0), ui.counts)
    }

    @Test fun revokedContactCannotBeCalled() = runTest(dispatcher) {
        val store = Store(direct(), listOf(contact("Анна", "anna")), revoked = setOf(peer.joinToString("") { "%02x".format(it) }))
        val vm = vm(store)
        backgroundScope.launch { vm.ui.collect {} }
        runCurrent()
        assertFalse(vm.ui.value.canCall)
    }

    @Test fun toggleMuteWritesTheStore() = runTest(dispatcher) {
        val store = Store(direct(muted = false), listOf(contact("Анна", "anna")))
        val vm = vm(store)
        backgroundScope.launch { vm.ui.collect {} }
        runCurrent()
        vm.toggleMute(); runCurrent()
        assertEquals(listOf(7L to true), store.muted)
        assertTrue(vm.ui.value.muted)
        vm.toggleMute(); runCurrent()
        assertEquals(listOf(7L to true, 7L to false), store.muted)
    }

    @Test fun twoQuickTapsEndInTheOriginalState() = runTest(dispatcher) {
        val store = Store(direct(muted = false), listOf(contact("Анна", "anna"))).apply { writeDelayMs = 50 }
        val vm = vm(store)
        val events = mutableListOf<Boolean>()
        backgroundScope.launch { vm.muteEvents.toList(events) }
        runCurrent()
        vm.toggleMute(); vm.toggleMute() // a double tap: the second must wait for the first write
        advanceUntilIdle()
        assertEquals(listOf(7L to true, 7L to false), store.muted)
        assertEquals(listOf(true, false), events)
    }

    private fun callVm(calls: Calls, revoked: Boolean = false) = vm(
        Store(direct(), listOf(contact("Анна", "anna")),
            revoked = if (revoked) setOf(peer.joinToString("") { "%02x".format(it) }) else emptySet()),
        calls = calls)

    @Test fun callWithPushDialsOnce() = runTest(dispatcher) {
        val calls = Calls(push = true)
        val vm = callVm(calls)
        val started = mutableListOf<Unit>()
        backgroundScope.launch { vm.ui.collect {} }
        backgroundScope.launch { vm.callStarted.toList(started) }
        runCurrent()
        vm.prepareCall(); vm.prepareCall(); runCurrent()
        assertEquals(1, calls.dialed.size)
        assertEquals(peer.toList(), calls.dialed[0].userId)
        assertEquals(1, started.size)
        assertFalse(vm.callWarning.value)
    }

    @Test fun callWithoutPushWarnsFirst() = runTest(dispatcher) {
        val calls = Calls(push = false)
        val vm = callVm(calls)
        val started = mutableListOf<Unit>()
        backgroundScope.launch { vm.ui.collect {} }
        backgroundScope.launch { vm.callStarted.toList(started) }
        runCurrent()
        vm.prepareCall(); runCurrent()
        assertTrue(vm.callWarning.value)
        assertTrue(calls.dialed.isEmpty())
        vm.dismissCallWarning(); runCurrent()
        assertFalse(vm.callWarning.value)
        assertTrue(calls.dialed.isEmpty())
        vm.prepareCall(); runCurrent()
        vm.confirmCall(); runCurrent()
        assertEquals(1, calls.dialed.size)
        assertEquals(1, started.size)
        assertFalse(vm.callWarning.value)
    }

    @Test fun callInProgressOpensItWithoutDialing() = runTest(dispatcher) {
        val calls = Calls(state = CallState.Outgoing(app.ottermsg.core.data.calls.CallId("ab"), Peer.of(peer, "Анна"), false, 0))
        val vm = callVm(calls)
        val started = mutableListOf<Unit>()
        backgroundScope.launch { vm.ui.collect {} }
        backgroundScope.launch { vm.callStarted.toList(started) }
        runCurrent()
        vm.prepareCall(); runCurrent()
        assertEquals(1, started.size)
        assertTrue(calls.dialed.isEmpty())
    }

    @Test fun noCallWhenNotCallable() = runTest(dispatcher) {
        val calls = Calls(push = false)
        val vm = callVm(calls, revoked = true)
        val started = mutableListOf<Unit>()
        backgroundScope.launch { vm.ui.collect {} }
        backgroundScope.launch { vm.callStarted.toList(started) }
        runCurrent()
        vm.prepareCall(); runCurrent()
        vm.confirmCall(); runCurrent()
        assertFalse(vm.callWarning.value)
        assertTrue(calls.dialed.isEmpty())
        assertTrue(started.isEmpty())
    }

    @Test fun previewsUsePhotoThumbsAndFileTiles() = runTest(dispatcher) {
        val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val recent = listOf(
            MediaItem(10, 3, peer, false, MediaItem.Kind.PHOTO),
            FileItem(11, 2, peer, false),
        )
        val file = FileUi("отчёт.pdf", 1000, FileKind.PDF, false, FileState.READY, 1f, false, false, null)
        val vm = vm(Store(direct(), emptyList()), Media(SharedCounts(1, 1, 0, 0), recent), Photos(mapOf(10L to bmp)), Files(mapOf(11L to file)))
        // thumbnails are decoded off the main thread (Dispatchers.Default)
        val p = vm.previews.first { it.size == 2 }
        assertEquals(listOf(10L, 11L), p.map { it.key })
        assertNotNull(p[0].image); assertFalse(p[0].file)
        assertNull(p[1].image); assertTrue(p[1].file)
    }

    @Test fun routes() {
        assertEquals("profile/7", MediaRoutes.profile(7))
        assertEquals("media/7?tab=photos", MediaRoutes.media(7, MediaTab.PHOTOS))
        assertEquals("media/7?tab=files", MediaRoutes.media(7, MediaTab.FILES))
        assertEquals("media/7?tab=links", MediaRoutes.media(7, MediaTab.LINKS))
        assertEquals("media/7?tab=places", MediaRoutes.media(7, MediaTab.PLACES))
    }

    // ---- screen ----

    private val full = ContactProfileUi(loaded = true, name = "Анна Петрова", username = "anna", seed = peer, canCall = true,
        counts = SharedCounts(3, 2, 1, 0))
    private val previews = listOf(MediaPreview(1, null), MediaPreview(2, null), MediaPreview(3, null), MediaPreview(4, null, file = true))

    private fun show(ui: () -> ContactProfileUi, p: () -> List<MediaPreview> = { previews }, mode: () -> ThemeMode = { ThemeMode.LIGHT },
                     onCall: () -> Unit = {}, onMute: () -> Unit = {}, onMedia: (MediaTab) -> Unit = {}) = compose.setContent {
        OtterTheme(mode()) { ContactProfileScreen(ui(), p(), onBack = {}, onCall = onCall, onToggleMute = onMute, onOpenMedia = onMedia) }
    }

    @Test fun headerButtonsAndMute() {
        var ui by mutableStateOf(full)
        var calls = 0; var mutes = 0
        show({ ui }, onCall = { calls++ }, onMute = { mutes++ })
        compose.onNodeWithText("Профиль").assertExists()
        compose.onNodeWithText("Анна Петрова").assertExists()
        compose.onNodeWithText("@anna").assertExists()
        compose.onNodeWithText("Позвонить").performClick()
        assertEquals(1, calls)
        compose.onNodeWithText("Без звука").performClick()
        assertEquals(1, mutes)
        ui = ui.copy(muted = true, canCall = false)
        compose.onNodeWithText("Включить уведомления").assertExists()
        compose.onNodeWithText("Позвонить").assertDoesNotExist()
    }

    @Test fun cardAndRowsOpenTabs() {
        val opened = mutableListOf<MediaTab>()
        show({ full }, onMedia = { opened += it })
        compose.onNodeWithText("Медиа, файлы и ссылки · 6").performClick()
        compose.onNodeWithText("Фото").assertExists()
        compose.onNodeWithText("Ссылки").assertExists()
        compose.onNodeWithText("Места").assertDoesNotExist()
        compose.onNodeWithText("Пока нет вложений").assertDoesNotExist()
        compose.onNodeWithText("Файлы").assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).performClick()
        compose.onNodeWithText("Ссылки").performClick()
        compose.onNodeWithText("Фото").performClick()
        assertEquals(listOf(MediaTab.PHOTOS, MediaTab.FILES, MediaTab.LINKS, MediaTab.PHOTOS), opened)
    }

    @Test fun allZeroSaysNoAttachments() {
        show({ full.copy(counts = SharedCounts(0, 0, 0, 0)) }, p = { emptyList() })
        compose.onNodeWithText("Пока нет вложений").assertExists()
        compose.onNodeWithText("Фото").assertDoesNotExist()
        compose.onNodeWithText("Медиа, файлы и ссылки", substring = true).assertDoesNotExist()
    }

    @Test fun screenshots() {
        var ui by mutableStateOf(full.copy(counts = SharedCounts(12, 3, 5, 2)))
        var p by mutableStateOf(previews)
        var mode by mutableStateOf(ThemeMode.LIGHT)
        show({ ui }, { p }, { mode })
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/profile_items_light.png")
        mode = ThemeMode.DARK
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/profile_items_dark.png")
        ui = ui.copy(counts = SharedCounts(0, 0, 0, 0), canCall = false, muted = true); p = emptyList()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/profile_empty_dark.png")
        mode = ThemeMode.LIGHT
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/profile_empty_light.png")
    }
}
