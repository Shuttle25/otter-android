package app.ottermsg.feature.conversation

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import app.ottermsg.core.data.media.DownloadResult
import app.ottermsg.core.data.media.FileSender
import app.ottermsg.core.data.media.FileStore
import app.ottermsg.core.data.media.FileUi
import app.ottermsg.core.data.media.PhotoStore
import app.ottermsg.core.data.media.SendFileResult
import app.ottermsg.core.data.messaging.ConversationStore
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.entity.ConversationEntity
import app.ottermsg.core.database.entity.MessageEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** D147: picking, sending and handling files and original photos in the conversation VM. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class FileSendTest {
    private class Store : ConversationStore {
        val conv = MutableStateFlow<ConversationEntity?>(ConversationEntity(7, ByteArray(16), "Мама", 0, draft = "черновик"))
        val photos = mutableListOf<String>()
        override fun observeMessages(conversationId: Long) = MutableStateFlow<List<MessageEntity>>(emptyList())
        override fun observeConversation(conversationId: Long) = conv
        override suspend fun sendText(conversationId: Long, text: String): Long? = 1
        override suspend fun retry(localId: Long) = true
        override suspend fun deleteLocal(localId: Long) {}
        override suspend fun setDraft(conversationId: Long, draft: String) {}
        override suspend fun markConversationRead(conversationId: Long) {}
        override suspend fun sendPhoto(conversationId: Long, source: File, caption: String, edit: app.ottermsg.core.data.media.PhotoEdit?): Long? { photos += "${source.name}:$caption"; return 5 }
    }

    private class Photos : PhotoStore {
        val discarded = mutableListOf<String>()
        override fun observe(conversationId: Long) = flowOf(emptyMap<Long, AttachmentEntity>())
        override fun observeOne(localId: Long) = flowOf<AttachmentEntity?>(null)
        override suspend fun download(localId: Long) {}
        override suspend fun load(localId: Long, maxPx: Int): Bitmap? = null
        override suspend fun thumb(localId: Long): Bitmap? = null
        override fun galleryNeedsPermission() = false
        override suspend fun saveToGallery(localId: Long) = true
        override suspend fun importPicked(uri: Uri): File? = File("picked.img")
        override fun newCameraFile() = File("camera.jpg")
        override fun discard(file: File) { discarded += file.name }
    }

    private class Sender : FileSender {
        val calls = mutableListOf<String>()
        var result = SendFileResult.Ok
        var originalResults = ArrayDeque<SendFileResult>()
        var gate: CompletableDeferred<Unit>? = null
        override suspend fun sendFile(conversationId: Long, uri: Uri, caption: String): Pair<SendFileResult, Long?> {
            gate?.await(); calls += "file:$uri:$caption"
            return result to (if (result == SendFileResult.Ok) 9L else null)
        }
        override suspend fun sendOriginalPhoto(conversationId: Long, file: File, caption: String, asIs: Boolean, edit: app.ottermsg.core.data.media.PhotoEdit?): Pair<SendFileResult, Long?> {
            gate?.await(); calls += "original:${file.name}:$caption:$asIs"
            val r = originalResults.removeFirstOrNull() ?: SendFileResult.Ok
            return r to (if (r == SendFileResult.Ok) 9L else null)
        }
    }

    private class Files : FileStore {
        var download = DownloadResult.Ok
        var saved = true
        val cancelled = mutableListOf<Long>()
        override fun observeFile(localId: Long): Flow<FileUi?> = flowOf(null)
        override suspend fun downloadFile(localId: Long) = download
        override suspend fun cancel(localId: Long) { cancelled += localId }
        override suspend fun contentUri(localId: Long): Uri? = Uri.parse("content://app.filecontent/$localId/a.pdf")
        override fun downloadsNeedPermission() = false
        override suspend fun saveToDownloads(localId: Long) = saved
    }

    private val dispatcher = StandardTestDispatcher()
    private val store = Store(); private val photos = Photos(); private val sender = Sender(); private val files = Files()
    private lateinit var vm: ConversationViewModel
    private val uri = Uri.parse("content://docs/1")

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        vm = ConversationViewModel(store, photos, SavedStateHandle(mapOf("id" to 7L)), files = sender, fileStore = files)
    }
    @After fun tearDown() { Dispatchers.resetMain() }

    @Test fun pickedFileIsSentOnceAndClosesTheSheet() = runTest(dispatcher) {
        runCurrent()
        val sent = mutableListOf<Long>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.sent.collect { sent += it } }
        vm.onFilePicked(uri)
        assertEquals(uri, vm.pendingFile.value)
        sender.gate = CompletableDeferred()
        vm.sendFile("подпись"); vm.sendFile("подпись")
        runCurrent()
        assertEquals(true, vm.fileSending.value)
        sender.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("file:$uri:подпись"), sender.calls)
        assertEquals(null, vm.pendingFile.value)
        assertEquals("", vm.text.value)
        assertEquals(listOf(9L), sent)
    }

    /** D147: sealing runs in the app scope: leaving the chat mid-seal still queues the message (the snackbar is lost). */
    @Test fun sealingSurvivesLeavingTheChat() = runTest(dispatcher) {
        val app = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + dispatcher)
        val vm = ConversationViewModel(store, photos, SavedStateHandle(mapOf("id" to 7L)), files = sender, fileStore = files, appScope = app)
        runCurrent()
        vm.onFilePicked(uri)
        sender.gate = CompletableDeferred()
        vm.sendFile("подпись"); runCurrent()
        assertEquals(true, vm.fileSending.value)
        vm.onPicked(uri); runCurrent()
        vm.setPhotoOriginal(true)
        vm.sendPhoto("дача"); runCurrent()
        vm.viewModelScope.cancel() // Back: the view model is cleared
        sender.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("file:$uri:подпись", "original:picked.img:дача:false"), sender.calls.sorted())
        assertEquals(listOf("picked.img"), photos.discarded) // the sealed photo's temp copy still goes
        app.cancel()
    }

    @Test fun resultsBecomeSnackbars() = runTest(dispatcher) {
        runCurrent()
        val events = mutableListOf<FileEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.fileEvents.collect { events += it } }
        val cases = listOf(SendFileResult.TooLarge to FileEvent.TooLarge, SendFileResult.NoSpace to FileEvent.NoSpace,
            SendFileResult.Unreadable to FileEvent.Unreadable, SendFileResult.Empty to FileEvent.Unreadable,
            SendFileResult.NotAllowed to FileEvent.NotMember)
        for ((r, _) in cases) {
            vm.onFilePicked(uri); sender.result = r
            vm.sendFile(""); advanceUntilIdle()
            assertEquals(null, vm.pendingFile.value) // the sheet closes so the snackbar is seen
        }
        assertEquals(cases.map { it.second }, events)
        assertEquals("черновик", vm.text.value)
    }

    @Test fun cancelledSheetKeepsTheDraft() = runTest(dispatcher) {
        runCurrent()
        vm.onFilePicked(uri); vm.closeFileSheet()
        assertEquals(null, vm.pendingFile.value)
        assertEquals("черновик", vm.text.value)
        vm.onFilePicked(null)
        assertEquals(null, vm.pendingFile.value)
    }

    @Test fun originalPhotoGoesAsFile() = runTest(dispatcher) {
        runCurrent()
        vm.onPicked(uri); runCurrent()
        assertEquals(false, vm.photoOriginal.value)
        vm.setPhotoOriginal(true)
        vm.sendPhoto("дача"); advanceUntilIdle()
        assertEquals(listOf("original:picked.img:дача:false"), sender.calls)
        assertEquals(emptyList<String>(), store.photos)
        assertEquals(null, vm.pendingPhoto.value)
        assertEquals(listOf("picked.img"), photos.discarded) // the cleaned copy is sealed; the temp file goes
        vm.onPicked(uri); runCurrent()
        assertEquals(false, vm.photoOriginal.value) // every new photo starts compressed
    }

    @Test fun uncleanableFormatAsksAndSendsAsIs() = runTest(dispatcher) {
        runCurrent()
        vm.onPicked(uri); runCurrent()
        vm.setPhotoOriginal(true)
        sender.originalResults.add(SendFileResult.NeedsChoice)
        vm.sendPhoto("дача"); advanceUntilIdle()
        assertEquals("picked.img", vm.pendingPhoto.value)
        assertEquals(true, vm.stripChoice.value != null)
        vm.sendAsIs(); advanceUntilIdle()
        assertEquals(listOf("original:picked.img:дача:false", "original:picked.img:дача:true"), sender.calls)
        assertEquals(null, vm.stripChoice.value)
        assertEquals(null, vm.pendingPhoto.value)
    }

    @Test fun uncleanableFormatCanBeCompressedOrCancelled() = runTest(dispatcher) {
        runCurrent()
        vm.onPicked(uri); runCurrent()
        vm.setPhotoOriginal(true)
        sender.originalResults.add(SendFileResult.NeedsChoice); sender.originalResults.add(SendFileResult.NeedsChoice)
        vm.sendPhoto("дача"); advanceUntilIdle()
        vm.dismissStripChoice()
        assertEquals(null, vm.stripChoice.value)
        assertEquals("picked.img", vm.pendingPhoto.value) // back to the preview
        vm.sendPhoto("дача"); advanceUntilIdle()
        vm.compressInstead(); advanceUntilIdle()
        assertEquals(listOf("picked.img:дача"), store.photos)
        assertEquals(null, vm.stripChoice.value)
        assertEquals(null, vm.pendingPhoto.value)
        assertEquals(false, vm.photoOriginal.value)
    }

    @Test fun downloadWithoutSpaceSaysSo() = runTest(dispatcher) {
        runCurrent()
        val events = mutableListOf<FileEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.fileEvents.collect { events += it } }
        files.download = DownloadResult.NoSpace
        vm.downloadFile(3); advanceUntilIdle()
        files.download = DownloadResult.Ok
        vm.downloadFile(3); advanceUntilIdle()
        assertEquals(listOf(FileEvent.NoSpace), events)
    }

    @Test fun saveCancelAndOpen() = runTest(dispatcher) {
        runCurrent()
        val events = mutableListOf<FileEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.fileEvents.collect { events += it } }
        vm.saveFile(3); advanceUntilIdle()
        files.saved = false
        vm.saveFile(3); advanceUntilIdle()
        assertEquals(listOf(FileEvent.Saved, FileEvent.SaveFailed), events)
        vm.cancelFile(4); advanceUntilIdle()
        assertEquals(listOf(4L), files.cancelled)
        assertEquals(Uri.parse("content://app.filecontent/3/a.pdf"), vm.openFile(3))
    }
}
