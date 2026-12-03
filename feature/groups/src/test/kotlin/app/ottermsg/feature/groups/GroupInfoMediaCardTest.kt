package app.ottermsg.feature.groups

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import app.ottermsg.core.data.group.GroupStore
import app.ottermsg.core.data.media.DownloadResult
import app.ottermsg.core.data.media.FileItem
import app.ottermsg.core.data.media.FileStore
import app.ottermsg.core.data.media.FileUi
import app.ottermsg.core.data.media.LinkItem
import app.ottermsg.core.data.media.MediaItem
import app.ottermsg.core.data.media.PhotoStore
import app.ottermsg.core.data.media.PlaceItem
import app.ottermsg.core.data.media.SharedCounts
import app.ottermsg.core.data.media.SharedItem
import app.ottermsg.core.data.media.SharedMediaSource
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.entity.ContactEntity
import app.ottermsg.core.database.entity.GroupEntity
import app.ottermsg.core.database.entity.GroupMemberEntity
import app.ottermsg.core.ui.components.MediaPreview
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import app.ottermsg.feature.media.MediaSummary
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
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
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** D149: group info shows «Медиа, файлы и ссылки · N» with 4 previews, opening the shared media screen (mockup 7). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class GroupInfoMediaCardTest {
    @get:Rule val compose = createComposeRule()

    private fun id(n: Int) = ByteArray(16) { n.toByte() }
    private val me = id(1); private val boris = id(2); private val gid = id(9)

    private class Store(val me: ByteArray) : GroupStore {
        val group = MutableStateFlow<GroupEntity?>(null)
        val members = MutableStateFlow<List<GroupMemberEntity>>(emptyList())
        override fun observeGroup(groupId: ByteArray) = group
        override fun observeMembers(groupId: ByteArray) = members
        override fun observeContacts() = MutableStateFlow<List<ContactEntity>>(emptyList())
        override suspend fun myId() = me
        override suspend fun myName() = "Анна"
        override suspend fun conversationOf(groupId: ByteArray) = 5L
        override suspend fun create(name: String, family: Boolean, members: List<ByteArray>) = 1L
        override suspend fun addMembers(groupId: ByteArray, users: List<ByteArray>) {}
        override suspend fun removeMember(groupId: ByteArray, user: ByteArray) {}
        override suspend fun rename(groupId: ByteArray, name: String) {}
        override suspend fun setAdmin(groupId: ByteArray, user: ByteArray, admin: Boolean) {}
        override suspend fun leave(groupId: ByteArray) {}
    }

    private class Media(val counts: SharedCounts, val recent: List<SharedItem>) : SharedMediaSource {
        val asked = mutableListOf<Long>()
        override fun observePhotos(cid: Long) = flowOf(emptyList<MediaItem>())
        override fun observeFiles(cid: Long) = flowOf(emptyList<FileItem>())
        override fun observeLinks(cid: Long) = flowOf(emptyList<LinkItem>())
        override fun observePlaces(cid: Long) = flowOf(emptyList<PlaceItem>())
        override fun observeCounts(cid: Long): Flow<SharedCounts> { asked += cid; return flowOf(counts) }
        override fun observeRecent(cid: Long, n: Int) = flowOf(recent.take(n))
    }

    private class Photos(val thumbs: Map<Long, Bitmap>) : PhotoStore {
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

    private object NoFiles : FileStore {
        override fun observeFile(localId: Long): Flow<FileUi?> = flowOf(null)
        override suspend fun downloadFile(localId: Long) = DownloadResult.NotAvailable
        override suspend fun cancel(localId: Long) {}
        override suspend fun contentUri(localId: Long): Uri? = null
        override fun downloadsNeedPermission() = false
        override suspend fun saveToDownloads(localId: Long) = false
    }

    private val dispatcher = StandardTestDispatcher()
    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun viewModelReadsTheGroupChatsMedia() = runTest(dispatcher) {
        val store = Store(me)
        store.group.value = GroupEntity(gid, "Семья", true, 3, byteArrayOf(), null, true, me)
        store.members.value = listOf(GroupMemberEntity(gid, me, true), GroupMemberEntity(gid, boris, false))
        val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val media = Media(SharedCounts(3, 2, 1, 0), listOf(MediaItem(10, 3, boris, false, MediaItem.Kind.PHOTO), FileItem(11, 2, me, true)))
        val vm = GroupInfoViewModel(store, SavedStateHandle(mapOf(GroupInfoViewModel.ARG_GROUP to gid.toHex())),
            MediaSummary(media, Photos(mapOf(10L to bmp)), NoFiles))
        backgroundScope.launch { vm.media.collect {} }
        runCurrent()
        val card = vm.media.first { it != null && it.previews.size == 2 }!!
        assertEquals(5L, card.cid)
        assertEquals(6, card.count)
        assertEquals(listOf(10L, 11L), card.previews.map { it.key })
        assertNotNull(card.previews[0].image)
        assertEquals(listOf(5L), media.asked.distinct())
    }

    private val ui = groupInfoUi(GroupEntity(gid, "Семья", true, 3, byteArrayOf(), null, true, me),
        listOf(GroupMemberEntity(gid, me, true), GroupMemberEntity(gid, boris, false)),
        listOf(ContactEntity(boris, "boris", "Борис", ByteArray(32), ByteArray(33), false, false, false, 1)), me, "Вы", "Анна")
    private val previews = listOf(MediaPreview(1, null), MediaPreview(2, null), MediaPreview(3, null, file = true), MediaPreview(4, null))

    @Test fun cardOpensTheSharedMediaScreen() {
        var opened = 0
        var card by mutableStateOf<GroupMediaCard?>(GroupMediaCard(5, 6, previews))
        compose.setContent { OtterTheme { GroupInfoScreen(ui, false, {}, {}, GroupActions(), media = card, onOpenMedia = { opened++ }) } }
        compose.onNodeWithText("6").assertExists()
        compose.onNodeWithText("Медиа, файлы и ссылки").performClick()
        assertEquals(1, opened)
        card = GroupMediaCard(5, 0, emptyList())
        compose.onNodeWithText("Медиа, файлы и ссылки", substring = true).assertDoesNotExist()
        card = null
        compose.onNodeWithText("Медиа, файлы и ссылки", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Борис", useUnmergedTree = true).assertExists()
    }

    @Test fun screenshots() {
        var mode by mutableStateOf(ThemeMode.LIGHT)
        compose.setContent {
            OtterTheme(mode) { GroupInfoScreen(ui, false, {}, {}, GroupActions(), media = GroupMediaCard(5, 12, previews)) }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/group_info_media_light.png")
        mode = ThemeMode.DARK
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/group_info_media_dark.png")
    }
}
