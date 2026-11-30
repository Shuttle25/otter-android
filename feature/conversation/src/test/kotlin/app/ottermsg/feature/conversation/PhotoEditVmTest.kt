package app.ottermsg.feature.conversation

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import app.ottermsg.core.data.media.FileSender
import app.ottermsg.core.data.media.NRect
import app.ottermsg.core.data.media.PhotoEdit
import app.ottermsg.core.data.media.PhotoStore
import app.ottermsg.core.data.media.SendFileResult
import app.ottermsg.core.data.messaging.ConversationStore
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.entity.ConversationEntity
import app.ottermsg.core.database.entity.MessageEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** D159: the photo editor's result in the conversation view model and on both send paths. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PhotoEditVmTest {
    private class Store : ConversationStore {
        val conv = MutableStateFlow<ConversationEntity?>(ConversationEntity(7, ByteArray(16), "Мама", 0))
        val sent = mutableListOf<PhotoEdit?>()
        override fun observeMessages(conversationId: Long) = MutableStateFlow<List<MessageEntity>>(emptyList())
        override fun observeConversation(conversationId: Long) = conv
        override suspend fun sendText(conversationId: Long, text: String): Long? = 1
        override suspend fun sendPhoto(conversationId: Long, source: File, caption: String, edit: PhotoEdit?): Long? { sent += edit; return 5 }
        override suspend fun retry(localId: Long) = true
        override suspend fun deleteLocal(localId: Long) {}
        override suspend fun setDraft(conversationId: Long, draft: String) {}
        override suspend fun markConversationRead(conversationId: Long) {}
    }

    private class Photos : PhotoStore {
        override fun observe(conversationId: Long) = flowOf(emptyMap<Long, AttachmentEntity>())
        override fun observeOne(localId: Long) = flowOf<AttachmentEntity?>(null)
        override suspend fun download(localId: Long) {}
        override suspend fun load(localId: Long, maxPx: Int): Bitmap? = null
        override suspend fun thumb(localId: Long): Bitmap? = null
        override fun galleryNeedsPermission() = false
        override suspend fun saveToGallery(localId: Long) = true
        override suspend fun importPicked(uri: Uri): File? = File("picked.img")
        override fun newCameraFile() = File("camera.jpg")
        override fun discard(file: File) {}
    }

    /** Like the repository: a format that can't be cleaned asks, unless an edit re-encodes it. */
    private class Sender : FileSender {
        var lastEdit: PhotoEdit? = null
        override suspend fun sendFile(conversationId: Long, uri: Uri, caption: String) = SendFileResult.NotAllowed to null
        override suspend fun sendOriginalPhoto(conversationId: Long, file: File, caption: String, asIs: Boolean, edit: PhotoEdit?): Pair<SendFileResult, Long?> {
            lastEdit = edit
            return if (edit == null && !asIs) SendFileResult.NeedsChoice to null else SendFileResult.Ok to 9L
        }
    }

    private val dispatcher = StandardTestDispatcher()
    private val store = Store(); private val sender = Sender()
    private lateinit var saved: SavedStateHandle
    private lateinit var vm: ConversationViewModel

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        saved = SavedStateHandle(mapOf("id" to 7L, ConversationViewModel.KEY_PENDING to "/tmp/photo.jpg"))
        vm = ConversationViewModel(store, Photos(), saved, files = sender)
    }
    @After fun tearDown() { Dispatchers.resetMain() }

    @Test fun editIsKeptAndSentThenCleared() = runTest(dispatcher) {
        runCurrent()
        val e = PhotoEdit(1, false, NRect(0f, 0f, 0.5f, 0.5f))
        vm.setPhotoEdit(e)
        assertEquals(e.encode(), saved.get<String>(ConversationViewModel.KEY_EDIT))
        runCurrent(); assertEquals(e, vm.photoEdit.value)
        vm.sendPhoto("hi"); advanceUntilIdle()
        assertEquals(listOf<PhotoEdit?>(e), store.sent)
        assertNull(saved.get<String>(ConversationViewModel.KEY_EDIT))
    }

    @Test fun identityEditStoresNothing() = runTest(dispatcher) {
        vm.setPhotoEdit(PhotoEdit())
        assertNull(saved.get<String>(ConversationViewModel.KEY_EDIT))
        vm.setPhotoEdit(PhotoEdit(flipH = true)); vm.setPhotoEdit(null)
        assertNull(saved.get<String>(ConversationViewModel.KEY_EDIT))
    }

    @Test fun cancelDropsTheEdit() = runTest(dispatcher) {
        vm.setPhotoEdit(PhotoEdit(rotation = 2)); vm.cancelPhoto()
        assertNull(saved.get<String>(ConversationViewModel.KEY_EDIT))
    }

    @Test fun originalWithEdit_neverAsksTheStripQuestion() = runTest(dispatcher) {
        runCurrent()
        vm.setPhotoOriginal(true); vm.setPhotoEdit(PhotoEdit(rotation = 1))
        vm.sendPhoto("x"); advanceUntilIdle()
        assertNull(vm.stripChoice.value)
        assertEquals(PhotoEdit(rotation = 1), sender.lastEdit)
        assertNull(vm.pendingPhoto.value)
    }

    @Test fun originalWithoutEdit_stillAsks() = runTest(dispatcher) {
        runCurrent()
        vm.setPhotoOriginal(true)
        vm.sendPhoto("x"); advanceUntilIdle()
        assertEquals("x", vm.stripChoice.value)
        assertNull(sender.lastEdit)
    }
}
