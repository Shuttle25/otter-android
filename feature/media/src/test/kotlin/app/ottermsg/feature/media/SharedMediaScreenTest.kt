package app.ottermsg.feature.media

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import app.ottermsg.core.data.directory.FoundPerson
import app.ottermsg.core.data.directory.PersonFinder
import app.ottermsg.core.data.directory.UsernameLookup
import app.ottermsg.core.data.media.DownloadResult
import app.ottermsg.core.data.media.FileItem
import app.ottermsg.core.data.media.FileKind
import app.ottermsg.core.data.media.FileNames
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
import app.ottermsg.core.database.entity.LiveLocationEntity
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.model.AttachmentState
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale

/** D149: «Вложения» — tabs Фото · Файлы · Ссылки · Места (mockups 4–6): view model, screen and screenshots. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class SharedMediaScreenTest {
    @get:Rule val compose = createComposeRule()

    private val me = ByteArray(16) { 1 }
    private val boris = ByteArray(16) { 2 }
    private val vera = ByteArray(16) { 3 }
    private fun contact(id: ByteArray, name: String, user: String) = ContactEntity(id, user, name, ByteArray(32), ByteArray(33), false, false, false, 1)
    private fun ms(month: Int, day: Int) = LocalDateTime.of(2026, month, day, 10, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    // ---- fakes ----

    private class Store(conv: ConversationEntity, contacts: List<ContactEntity>, live: List<LiveLocationEntity> = emptyList()) : ConversationStore {
        val conv = MutableStateFlow<ConversationEntity?>(conv)
        val contacts = MutableStateFlow(contacts)
        val live = MutableStateFlow(live)
        val retried = mutableListOf<Long>()
        override fun observeMessages(conversationId: Long) = MutableStateFlow<List<MessageEntity>>(emptyList())
        override fun observeConversation(conversationId: Long) = conv
        override fun observeContacts() = contacts
        override fun observeLiveLocations(conversationId: Long) = live
        override suspend fun sendText(conversationId: Long, text: String): Long? = null
        override suspend fun retry(localId: Long): Boolean { retried += localId; return true }
        override suspend fun deleteLocal(localId: Long) {}
        override suspend fun setDraft(conversationId: Long, draft: String) {}
        override suspend fun markConversationRead(conversationId: Long) {}
    }

    private class Media(
        val photos: List<MediaItem> = emptyList(), val files: List<FileItem> = emptyList(),
        val links: List<LinkItem> = emptyList(), val places: List<PlaceItem> = emptyList(),
    ) : SharedMediaSource {
        override fun observePhotos(cid: Long) = flowOf(photos)
        override fun observeFiles(cid: Long) = flowOf(files)
        override fun observeLinks(cid: Long) = flowOf(links)
        override fun observePlaces(cid: Long) = flowOf(places)
        override fun observeCounts(cid: Long) = flowOf(SharedCounts(photos.size, files.size, links.size, places.size))
        override fun observeRecent(cid: Long, n: Int) = flowOf((photos + files).take(n) as List<SharedItem>)
    }

    private class Photos(val atts: Map<Long, AttachmentEntity> = emptyMap(), val thumbs: Map<Long, Bitmap> = emptyMap()) : PhotoStore {
        val downloads = mutableListOf<Long>()
        override fun observe(conversationId: Long) = flowOf(atts)
        override fun observeOne(localId: Long) = flowOf(atts[localId])
        override suspend fun download(localId: Long) { downloads += localId }
        override suspend fun load(localId: Long, maxPx: Int): Bitmap? = null
        override suspend fun thumb(localId: Long): Bitmap? = thumbs[localId]
        override fun galleryNeedsPermission() = false
        override suspend fun saveToGallery(localId: Long) = true
        override suspend fun importPicked(uri: Uri): File? = null
        override fun newCameraFile() = File("camera.jpg")
        override fun discard(file: File) {}
    }

    private class Files(val files: Map<Long, FileUi>, val result: DownloadResult = DownloadResult.Ok) : FileStore {
        val downloads = mutableListOf<Long>()
        val cancels = mutableListOf<Long>()
        /** Per-file flows: only a tile's thumbnail may ask; the lists use one flow per chat. */
        val perFile = mutableListOf<Long>()
        val perChat = mutableListOf<Long>()
        override fun observeFile(localId: Long): Flow<FileUi?> { perFile += localId; return flowOf(files[localId]) }
        override fun observeFiles(conversationId: Long): Flow<Map<Long, FileUi>> { perChat += conversationId; return flowOf(files) }
        override suspend fun downloadFile(localId: Long): DownloadResult { downloads += localId; return result }
        override suspend fun cancel(localId: Long) { cancels += localId }
        override suspend fun contentUri(localId: Long): Uri? = null
        override fun downloadsNeedPermission() = false
        override suspend fun saveToDownloads(localId: Long) = false
    }

    private class People(val found: FoundPerson?) : PersonFinder {
        val asked = mutableListOf<String>()
        override suspend fun find(typed: String): Pair<FoundPerson?, UsernameLookup.Result> {
            asked += typed
            return found to (if (found != null) UsernameLookup.Result.Found(found.contact) else UsernameLookup.Result.NotFound)
        }
        override suspend fun chatWith(userId: ByteArray) = 99L
    }

    private fun att(id: Long, state: Int) = AttachmentEntity(messageLocalId = id, blobKey = ByteArray(32), key = ByteArray(32),
        digest = ByteArray(32), size = 1000, mime = "image/jpeg", width = 4, height = 3, thumb = null, file = null, state = state)

    private fun file(name: String, state: FileState, outgoing: Boolean = false, size: Long = 2_516_582, progress: Float = 0f,
                     original: Boolean = false, thumb: ByteArray? = null, quota: Boolean = false) =
        FileUi(name, size, FileNames.kind(name), FileNames.risky(name), state, progress, outgoing, original, thumb, quota)

    private fun jpeg(color: Int = 0xFF4F8A8B.toInt()): ByteArray {
        val b = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
    }

    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private val group = ConversationEntity(id = 7, title = "Семья", lastActivityMs = 1, groupId = ByteArray(16) { 9 })
    private fun vm(media: SharedMediaSource = Media(), photos: PhotoStore = Photos(), files: FileStore = Files(emptyMap()),
                   store: Store = Store(group, listOf(contact(boris, "Борис", "boris"), contact(vera, "Вера", "vera"))),
                   people: PersonFinder = PersonFinder.NONE, tab: String? = null) =
        SharedMediaViewModel(store, media, photos, files,
            SavedStateHandle(buildMap { put(ContactProfileViewModel.ARG_CID, 7L); if (tab != null) put(MediaRoutes.ARG_TAB, tab) }), people)
            .apply { zone = ZoneOffset.UTC; locale = Locale.forLanguageTag("ru") }

    // ---- view model ----

    @Test fun startTabComesFromTheRoute() {
        assertEquals(MediaTab.LINKS, vm(tab = "links").startTab)
        assertEquals(MediaTab.PLACES, vm(tab = "places").startTab)
        assertEquals(MediaTab.PHOTOS, vm().startTab)
        assertEquals(MediaTab.PHOTOS, vm(tab = "junk").startTab)
    }

    @Test fun titleIsTheChatName() = runTest(dispatcher) {
        val vm = vm()
        backgroundScope.launch { vm.title.collect {} }
        runCurrent()
        assertEquals("Семья", vm.title.value)
    }

    @Test fun photosByMonthWithStatesAndSenders() = runTest(dispatcher) {
        val media = Media(photos = listOf(
            MediaItem(1, ms(11, 20), boris, false, MediaItem.Kind.PHOTO),
            MediaItem(2, ms(11, 12), me, true, MediaItem.Kind.ORIGINAL),
            MediaItem(3, ms(10, 3), vera, false, MediaItem.Kind.PHOTO),
            MediaItem(4, ms(10, 2), vera, false, MediaItem.Kind.PHOTO),
        ))
        val photos = Photos(mapOf(1L to att(1, AttachmentState.REMOTE), 3L to att(3, AttachmentState.NOT_IN_BACKUP),
            4L to att(4, AttachmentState.QUEUED)))
        val files = Files(mapOf(2L to file("IMG_1.jpg", FileState.READY, outgoing = true, original = true)))
        val vm = vm(media, photos, files)
        val sections = vm.photos.first { it != null }!!
        assertEquals(listOf("Ноябрь 2026", "Октябрь 2026"), sections.map { it.title })
        assertEquals(listOf(listOf(1L, 2L), listOf(3L, 4L)), sections.map { s -> s.items.map { it.item.localId } })
        assertEquals(listOf(FileState.REMOTE, FileState.READY, FileState.NOT_IN_BACKUP, FileState.MOVING),
            sections.flatMap { s -> s.items.map { it.state } })
        assertEquals(listOf("Борис", null, "Вера", "Вера"), sections.flatMap { s -> s.items.map { it.sender } })
        assertEquals("20 нояб.", sections[0].items[0].date)
    }

    @Test fun thumbnailsDecodeOffTheMainThread() = runTest(dispatcher) {
        val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val files = Files(mapOf(2L to file("IMG_1.jpg", FileState.READY, original = true, thumb = jpeg())))
        val vm = vm(photos = Photos(thumbs = mapOf(1L to bmp)), files = files)
        // Dispatchers.Main is the paused test dispatcher: a decode on Main would never finish here
        val photo = kotlinx.coroutines.withContext(Dispatchers.Default) { vm.thumb(MediaItem(1, 1, boris, false, MediaItem.Kind.PHOTO)) }
        val original = kotlinx.coroutines.withContext(Dispatchers.Default) { vm.thumb(MediaItem(2, 1, boris, false, MediaItem.Kind.ORIGINAL)) }
        assertNotNull(photo); assertNotNull(original)
        assertEquals(64, original!!.width)
        assertNull(kotlinx.coroutines.withContext(Dispatchers.Default) { vm.thumb(MediaItem(5, 1, boris, false, MediaItem.Kind.PHOTO)) })
    }

    @Test fun filesFilterByNameLocallyAndCaseInsensitive() = runTest(dispatcher) {
        val media = Media(files = listOf(FileItem(1, ms(11, 20), boris, false), FileItem(2, ms(11, 19), me, true), FileItem(3, ms(10, 1), vera, false)))
        val files = Files(mapOf(1L to file("Отчёт за ноябрь.PDF", FileState.REMOTE), 2L to file("photos.zip", FileState.READY, outgoing = true),
            3L to file("installer.apk", FileState.READY)))
        val vm = vm(media, files = files)
        // the rows are built on Dispatchers.Default: wait for each expected list
        suspend fun ids(q: String, expected: List<Long>) {
            vm.onQuery(q)
            vm.files.first { it != null && it.flatMap { s -> s.items.map { r -> r.item.localId } } == expected }
        }
        val all = vm.files.first { it != null }!!
        assertEquals(listOf("Ноябрь 2026", "Октябрь 2026"), all.map { it.title })
        assertEquals(listOf("Борис", null, "Вера"), all.flatMap { s -> s.items.map { it.sender } })
        ids("ОТЧЁТ", listOf(1L))
        ids("p", listOf(1L, 2L, 3L))
        ids("нет такого", emptyList())
        assertTrue(vm.files.value!!.isEmpty())
        ids("", listOf(1L, 2L, 3L))
    }

    /** D149: the lists read every file of the chat from one flow, not one per row. */
    @Test fun fileDetailsComeFromOneFlowPerChat() = runTest(dispatcher) {
        val media = Media(files = (1L..20L).map { FileItem(it, ms(11, 20), boris, false) },
            photos = listOf(MediaItem(30, ms(11, 12), me, true, MediaItem.Kind.ORIGINAL)))
        val files = Files((1L..20L).associateWith { file("f$it.pdf", FileState.REMOTE) } +
            (30L to file("IMG_1.jpg", FileState.READY, outgoing = true, original = true)))
        val vm = vm(media, files = files)
        val rows = vm.files.first { it != null }!!.flatMap { it.items }
        assertEquals((1L..20L).map { "f$it.pdf" }, rows.map { it.file?.name })
        assertEquals("IMG_1.jpg", vm.photos.first { it != null }!!.single().items.single().name)
        assertEquals(emptyList<Long>(), files.perFile)
        assertTrue(files.perChat.toString(), files.perChat.all { it == 7L } && files.perChat.size <= 2)
    }

    @Test fun fileTapsDownloadCancelRetryAndSayNoSpace() = runTest(dispatcher) {
        val store = Store(group, emptyList())
        val files = Files(emptyMap(), result = DownloadResult.NoSpace)
        val vm = vm(files = files, store = store)
        val events = mutableListOf<MediaEvent>()
        backgroundScope.launch { vm.events.toList(events) }
        runCurrent()
        vm.downloadFile(5); runCurrent()
        assertEquals(listOf(5L), files.downloads)
        assertEquals(listOf(MediaEvent.NoSpace), events)
        vm.cancelFile(5); runCurrent()
        assertEquals(listOf(5L), files.cancels)
        vm.retryFile(6, outgoing = true); runCurrent()
        assertEquals(listOf(6L), store.retried)
        vm.retryFile(7, outgoing = false); runCurrent()
        assertEquals(listOf(5L, 7L), files.downloads)
    }

    @Test fun photoDownloadGoesToThePhotoStore() = runTest(dispatcher) {
        val photos = Photos()
        val vm = vm(photos = photos)
        vm.downloadPhoto(3); runCurrent()
        assertEquals(listOf(3L), photos.downloads)
    }

    @Test fun linksShowDomainSenderAndDate() = runTest(dispatcher) {
        val media = Media(links = listOf(
            LinkItem(1, ms(11, 20), boris, false, "HTTPS://WWW.Example.org/a?b=1", "https://WWW.Example.org/a?b=1", null, "см. HTTPS://WWW.Example.org/a?b=1"),
            LinkItem(2, ms(11, 19), me, true, "@vera_k", null, "@vera_k", "спроси @vera_k"),
        ))
        val vm = vm(media)
        val rows = vm.links.first { it != null }!!.flatMap { it.items }
        assertEquals(listOf("example.org", "@vera_k"), rows.map { it.domain })
        assertEquals(listOf("Борис", null), rows.map { it.sender })
        assertEquals("19 нояб.", rows[1].date)
    }

    @Test fun placesShowCoordinatesAndLiveState() = runTest(dispatcher) {
        val now = ms(11, 20) + 60_000
        val liveId = ByteArray(16) { 0x0a }; val endedId = ByteArray(16) { 0x0b }; val pinId = ByteArray(16) { 0x0c }
        fun row(id: ByteArray, until: Long, stopped: Boolean = false) =
            LiveLocationEntity(id, 7, boris, false, 1, 1, 10, fixMs = 1, liveUntilMs = until, stopped = stopped, updatedMs = 1)
        val store = Store(group, listOf(contact(boris, "Борис", "boris")),
            live = listOf(row(liveId, Long.MAX_VALUE), row(endedId, Long.MAX_VALUE, stopped = true)))
        val media = Media(places = listOf(
            PlaceItem(1, ms(11, 20), boris, false, 557_558_000, 376_173_000, live = true, messageId = liveId),
            PlaceItem(2, ms(11, 10), boris, false, -337_000_000, -706_000_123, live = true, messageId = endedId),
            PlaceItem(3, ms(10, 1), me, true, 0, 0, live = false, messageId = pinId),
        ))
        val vm = vm(media, store = store).apply { this.now = { now } }
        val rows = vm.places.first { it != null }!!.flatMap { it.items }
        assertEquals(listOf("55.75580, 37.61730", "-33.70000, -70.60001", "0.00000, 0.00000"), rows.map { it.coords })
        assertEquals(listOf(PlaceStatus.LIVE, PlaceStatus.ENDED, PlaceStatus.PIN), rows.map { it.status })
        assertEquals("0a".repeat(16), rows[0].focus)
        assertEquals(listOf("Борис", "Борис", null), rows.map { it.sender })
    }

    @Test fun liveLabelTicksWhileAShareIsLive() = runTest(dispatcher) {
        var t = ms(11, 20)
        val id = ByteArray(16) { 0x0a }
        val row = LiveLocationEntity(id, 7, boris, false, 1, 1, 10, fixMs = 1, liveUntilMs = t + 60_000, updatedMs = 1)
        val store = Store(group, emptyList(), live = listOf(row))
        val media = Media(places = listOf(PlaceItem(1, t, boris, false, 1, 1, live = true, messageId = id)))
        val vm = vm(media, store = store).apply { now = { t } }
        backgroundScope.launch { vm.places.collect {} }
        vm.places.first { it?.firstOrNull()?.items?.firstOrNull()?.status == PlaceStatus.LIVE }
        t += 61_000 // the share ran out; no new row arrives
        advanceTimeBy(SharedMediaViewModel.LIVE_TICK_MS + 1); runCurrent()
        vm.places.first { it?.firstOrNull()?.items?.firstOrNull()?.status == PlaceStatus.ENDED }
    }

    @Test fun failedPhotosRetryTheSendOrTheDownload() = runTest(dispatcher) {
        assertEquals(FileState.FAILED, photoState(att(1, AttachmentState.UPLOAD_FAILED)))
        assertEquals(FileState.FAILED, photoState(att(1, AttachmentState.UPLOAD_QUOTA)))
        assertEquals(FileState.FAILED, photoState(att(1, AttachmentState.FAILED)))
        assertEquals(FileState.READY, photoState(att(1, AttachmentState.UPLOADING)))
    }

    @Test fun onlyHttpLinksAreBrowsable() {
        assertEquals("https://example.org/a?b=1", browsableUri("https://example.org/a?b=1").toString())
        assertNotNull(browsableUri("http://x.y/z"))
        assertNull(browsableUri("intent://x#Intent;scheme=http;package=evil;end"))
        assertNull(browsableUri("intent:#Intent;action=android.intent.action.VIEW;end"))
        assertNull(browsableUri("javascript:alert(1)"))
        assertNull(browsableUri("file:///etc/passwd"))
        assertNull(browsableUri("content://x/y"))
        assertNull(browsableUri("@vera_k"))
    }

    @Test fun usernameOpensThePersonCardOrSaysWhyNot() = runTest(dispatcher) {
        val found = FoundPerson(contact(vera, "Вера", "vera_k"), hasChat = true)
        val people = People(found)
        val vm = vm(people = people)
        vm.openUsername("@vera_k"); runCurrent()
        assertEquals(listOf("@vera_k"), people.asked)
        assertEquals(found, vm.person.value)
        var opened = -1L
        vm.writeTo(vera) { opened = it }; runCurrent()
        assertNull(vm.person.value)
        assertEquals(99L, opened)

        val none = vm(people = People(null))
        val failed = mutableListOf<UsernameLookup.Result>()
        backgroundScope.launch { none.lookupFailed.toList(failed) }
        runCurrent()
        none.openUsername("@nobody"); runCurrent()
        assertNull(none.person.value)
        assertEquals(listOf<UsernameLookup.Result>(UsernameLookup.Result.NotFound), failed)
    }

    // ---- screen ----

    private val nov = "Ноябрь 2026"
    private fun photoCells(n: Int = 5) = List(n) { i ->
        val kind = if (i == 1) MediaItem.Kind.ORIGINAL else MediaItem.Kind.PHOTO
        val state = when (i) { 2 -> FileState.REMOTE; 3 -> FileState.NOT_IN_BACKUP; else -> FileState.READY }
        PhotoCell(MediaItem(100L + i, ms(11, 20 - i), boris, false, kind), state, "Борис", "${20 - i} нояб.",
            name = if (kind == MediaItem.Kind.ORIGINAL) "IMG_2041.jpg" else null)
    }
    private val photoSections = listOf(Section(nov, photoCells()), Section("Октябрь 2026", photoCells(4).map {
        it.copy(item = it.item.copy(localId = it.item.localId + 50, kind = MediaItem.Kind.PHOTO), state = FileState.READY, name = null) }))

    private val fileSections = listOf(
        Section(nov, listOf(
            FileRow(FileItem(1, ms(11, 20), boris, false), file("Отчёт за ноябрь.pdf", FileState.REMOTE), "Борис", "20 нояб."),
            FileRow(FileItem(2, ms(11, 19), me, true), file("Фотографии с дачи и очень длинное название архива.zip", FileState.MOVING,
                outgoing = true, size = 240L shl 20, progress = .35f), null, "19 нояб."),
            FileRow(FileItem(3, ms(11, 18), vera, false), file("installer.apk", FileState.READY, size = 48L shl 20), "Вера", "18 нояб."),
        )),
        Section("Октябрь 2026", listOf(
            FileRow(FileItem(4, ms(10, 2), vera, false), file("смета.xlsx", FileState.READY, size = 18_000), "Вера", "2 окт."),
            FileRow(FileItem(5, ms(10, 1), boris, false), file("видео.mp4", FileState.GONE, size = 90L shl 20), "Борис", "1 окт."),
            FileRow(FileItem(6, ms(10, 1), me, true), file("Отпуск.mov", FileState.FAILED, outgoing = true, size = 300L shl 20,
                quota = true), null, "1 окт."),
        )),
    )

    private val linkSections = listOf(Section(nov, listOf(
        LinkRow(LinkItem(1, ms(11, 20), boris, false, "https://example.org/dacha?id=1", "https://example.org/dacha?id=1", null,
            "Вот объявление про дачу https://example.org/dacha?id=1 — посмотри до выходных, пожалуйста, там много фото"),
            "example.org", "Борис", "20 нояб."),
        LinkRow(LinkItem(2, ms(11, 19), me, true, "@vera_k", null, "@vera_k", "спроси @vera_k"), "@vera_k", null, "19 нояб."),
    )))

    private val placeSections = listOf(Section(nov, listOf(
        PlaceRow(PlaceItem(1, ms(11, 20), boris, false, 557_558_000, 376_173_000, true, ByteArray(16) { 0x0a }), "55.75580, 37.61730", "Борис", "20 нояб.",
            PlaceStatus.LIVE, "0a".repeat(16)),
        PlaceRow(PlaceItem(2, ms(11, 19), me, true, 557_558_000, 376_173_000, true, ByteArray(16) { 0x0b }), "55.75580, 37.61730", null, "19 нояб.",
            PlaceStatus.ENDED, "0b".repeat(16)),
        PlaceRow(PlaceItem(3, ms(11, 18), vera, false, 597_558_000, 306_173_000, false, ByteArray(16) { 0x0c }), "59.75580, 30.61730", "Вера", "18 нояб.",
            PlaceStatus.PIN, "0c".repeat(16)),
    )))

    private fun thumbs() = ThumbLoader { item ->
        Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(if (item.localId % 2 == 0L) 0xFF4F8A8B.toInt() else 0xFFB98552.toInt()) }
            .asImageBitmap()
    }

    private fun show(tab: MediaTab = MediaTab.PHOTOS, mode: () -> ThemeMode = { ThemeMode.LIGHT }, query: () -> String = { "" },
                     actions: SharedMediaActions = SharedMediaActions(), photos: List<Section<PhotoCell>>? = photoSections,
                     files: List<Section<FileRow>>? = fileSections) = compose.setContent {
        OtterTheme(mode()) {
            SharedMediaScreen("Семья", tab, photos, files, query(), linkSections, placeSections, onBack = {}, actions = actions, thumbs = thumbs())
        }
    }

    @Test fun startTabAndSwitching() {
        show(MediaTab.FILES)
        compose.onNodeWithText("Медиа, файлы и ссылки").assertExists()
        compose.onNodeWithText("Семья").assertExists()
        compose.onNodeWithText("Поиск по названию").assertExists()
        compose.onNodeWithText("Ссылки").performClick()
        compose.onNodeWithText("example.org").assertExists()
        compose.onNodeWithText("Поиск по названию").assertDoesNotExist()
        compose.onNodeWithText("Места").performClick()
        compose.onNodeWithText("59.75580, 30.61730").assertExists()
        compose.onNodeWithText("Фото").performClick()
        compose.onNodeWithTag("media_photos").assertExists()
    }

    @Test fun tabsKeepTheirOwnScroll() {
        val many = listOf(Section(nov, List(60) { i ->
            PhotoCell(MediaItem(1000L + i, ms(11, 20), boris, false, MediaItem.Kind.PHOTO), FileState.READY, "Борис", "20 нояб.")
        }))
        show(MediaTab.PHOTOS, photos = many)
        compose.onNodeWithTag("media_photos").performScrollToIndex(55)
        compose.onNodeWithTag("photo_1054").assertIsDisplayed()
        compose.onNodeWithText("Файлы").performClick()
        compose.onNodeWithText("Отчёт за ноябрь.pdf").assertIsDisplayed()
        compose.onNodeWithText("Фото").performClick()
        compose.onNodeWithTag("photo_1054").assertIsDisplayed()
        compose.onNodeWithTag("photo_1000").assertDoesNotExist()
    }

    @Test fun photoTilesBadgesAndTaps() {
        val opened = mutableListOf<Long>(); val downloads = mutableListOf<Long>(); val files = mutableListOf<Pair<Long, String>>()
        show(actions = SharedMediaActions(onOpenPhoto = { opened += it }, onDownloadPhoto = { downloads += it },
            onOpenFile = { id, name -> files += id to name }))
        compose.onNodeWithText(nov).assertExists()
        compose.onNodeWithText("ОРИГ", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Нет в копии", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("Скачать", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("photo_100").performClick()
        compose.onNodeWithTag("photo_101").performClick()
        compose.onNodeWithTag("photo_102").performClick()
        compose.onNodeWithTag("photo_103").performClick() // not in the backup: nothing to open
        assertEquals(listOf(100L), opened)
        assertEquals(listOf(101L to "IMG_2041.jpg"), files)
        assertEquals(listOf(102L), downloads)
    }

    @Test fun failedPhotoTilesRetryAsTheBubble() {
        val downloads = mutableListOf<Long>(); val retries = mutableListOf<Pair<Long, Boolean>>()
        val cells = listOf(
            PhotoCell(MediaItem(1, ms(11, 20), me, true, MediaItem.Kind.PHOTO), FileState.FAILED, null, "20 нояб."),
            PhotoCell(MediaItem(2, ms(11, 19), boris, false, MediaItem.Kind.PHOTO), FileState.FAILED, "Борис", "19 нояб."),
        )
        show(photos = listOf(Section(nov, cells)),
            actions = SharedMediaActions(onDownloadPhoto = { downloads += it }, onRetryFile = { id, out -> retries += id to out }))
        compose.onNodeWithTag("photo_1").performClick()
        compose.onNodeWithTag("photo_2").performClick()
        assertEquals(listOf(1L to true), retries)
        assertEquals(listOf(2L), downloads)
    }

    @Test fun filesRowsSearchRiskyWarningAndTaps() {
        var query by mutableStateOf("")
        val opened = mutableListOf<Pair<Long, String>>(); val downloads = mutableListOf<Long>(); val cancels = mutableListOf<Long>()
        show(MediaTab.FILES, query = { query }, actions = SharedMediaActions(onQuery = { query = it },
            onOpenFile = { id, name -> opened += id to name }, onDownloadFile = { downloads += it }, onCancelFile = { cancels += it }))
        compose.onNodeWithText("2,4 МБ · 20 нояб. · Борис").assertExists()
        compose.onNodeWithText("240 МБ · 19 нояб. · Вы").assertExists()
        compose.onNodeWithText("Может установить приложение").assertExists()
        compose.onNodeWithText("35 %", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Недоступен", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Слишком много неполученных файлов — попробуйте позже").assertExists()
        compose.onNodeWithText("Отчёт за ноябрь.pdf").performClick()
        assertEquals(listOf(1L), downloads)
        compose.onNodeWithText("Фотографии с дачи и очень длинное название архива.zip").performClick()
        assertEquals(listOf(2L), cancels)
        compose.onNodeWithText("смета.xlsx").performClick()
        assertEquals(listOf(4L to "смета.xlsx"), opened)
        // a risky file asks first and names the sender
        compose.onNodeWithText("installer.apk").performClick()
        compose.onNodeWithText("Открыть файл приложения?").assertExists()
        compose.onNodeWithText("отправителю — Вера", substring = true).assertExists()
        compose.onNodeWithText("Всё равно открыть").performClick()
        assertEquals(listOf(4L to "смета.xlsx", 3L to "installer.apk"), opened)
        compose.onNodeWithText("Поиск по названию").performTextInput("отч")
        assertEquals("отч", query)
    }

    @Test fun linksOpenUrlsAndUsernames() {
        val urls = mutableListOf<String>(); val names = mutableListOf<String>()
        show(MediaTab.LINKS, actions = SharedMediaActions(onOpenUrl = { urls += it }, onUsername = { names += it }))
        compose.onNodeWithText("Борис · 20 нояб.").assertExists()
        compose.onNodeWithText("Вы · 19 нояб.").assertExists()
        compose.onNodeWithText("«Вот объявление", substring = true).assertExists()
        compose.onNodeWithText("example.org").performClick()
        compose.onNodeWithText("@vera_k").performClick()
        assertEquals(listOf("https://example.org/dacha?id=1"), urls)
        assertEquals(listOf("@vera_k"), names)
    }

    @Test fun placesOpenTheMap() {
        val focus = mutableListOf<String>()
        show(MediaTab.PLACES, actions = SharedMediaActions(onOpenPlace = { focus += it }))
        compose.onNodeWithText("Трансляция", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Трансляция завершена", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Метка", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("59.75580, 30.61730").performClick()
        assertEquals(listOf("0c".repeat(16)), focus)
    }

    @Test fun emptyTabsSaySo() {
        show(MediaTab.FILES, photos = emptyList(), files = emptyList())
        compose.onNodeWithText("Файлов пока нет").assertExists()
        compose.onNodeWithText("Фото").performClick()
        compose.onNodeWithText("Фото пока нет").assertExists()
    }

    @Test fun screenshots() {
        var mode by mutableStateOf(ThemeMode.LIGHT)
        var tab by mutableStateOf(MediaTab.PHOTOS)
        compose.setContent {
            OtterTheme(mode) {
                androidx.compose.runtime.key(tab) {
                    SharedMediaScreen("Семья", tab, photoSections, fileSections, "", linkSections, placeSections, onBack = {}, thumbs = thumbs())
                }
            }
        }
        for (t in MediaTab.entries) {
            tab = t
            for (m in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
                mode = m
                compose.waitForIdle()
                compose.onRoot().captureRoboImage("build/outputs/roborazzi/media_${t.arg}_${m.name.lowercase()}.png")
            }
        }
    }
}
