package app.ottermsg.feature.conversation

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.SavedStateHandle
import app.ottermsg.core.data.media.PhotoStore
import app.ottermsg.core.data.messaging.ConversationStore
import app.ottermsg.core.data.pins.PinStore
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.entity.ContactEntity
import app.ottermsg.core.database.entity.ConversationEntity
import app.ottermsg.core.database.entity.ConversationType
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.entity.PinEntity
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import app.ottermsg.proto.v1.PinMessage
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.protobuf.ByteString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.time.ZoneOffset

private val ANNA = ByteArray(16) { 0x0A }
private val ME = ByteArray(16) { 0x0E }
private fun mid(n: Int) = ByteArray(16) { n.toByte() }

private fun msg(localId: Long, body: String, outgoing: Boolean = false, kind: Int = MessageKind.TEXT, sender: ByteArray = ANNA,
                data: ByteArray? = null, sentMs: Long = localId * 60_000) =
    MessageEntity(localId, mid(localId.toInt()), 7, if (outgoing) ME else sender, outgoing, sentMs, sentMs, body, MessageStatus.READ,
        kind, systemData = data)

private fun pinLineMsg(localId: Long, target: Int, pinned: Boolean, outgoing: Boolean) =
    msg(localId, "", outgoing, MessageKind.SYSTEM_PIN, data = PinMessage.newBuilder().setMessageId(ByteString.copyFrom(mid(target)))
        .setAuthor(ByteString.copyFrom(ANNA)).setPinned(pinned).build().toByteArray())

private fun pinRow(target: Int, shared: Boolean, at: Long = target * 1000L) =
    PinEntity(7, mid(target), ANNA, shared = shared, pinnedBy = ANNA, pinnedMs = at, updatedMs = at)

private val CONTACTS = listOf(ContactEntity(ANNA, "anna", "Анна", ByteArray(0), ByteArray(0), false, false, false, 1))

/** D161: pin menu items, dialogs, the strip and the silent lines. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class PinUiTest {
    @get:Rule val compose = createComposeRule()

    private val direct = ConversationEntity(7, ANNA, "Анна", 0)
    private val group = ConversationEntity(7, null, "Семья", 0, groupId = ByteArray(16) { 3 }, type = ConversationType.GROUP)
    private val news = ConversationEntity(7, null, "", 0, type = ConversationType.NEWS)

    private fun ui(conv: ConversationEntity, msgs: List<MessageEntity>, pins: List<PinEntity> = emptyList()) =
        conversationUi(conv, msgs, null, CONTACTS, ME, ZoneOffset.UTC, pins = pins).let {
            // a group chat we are a member of (no GroupView in these tests)
            if (conv.groupId != null) it.copy(canWrite = true) else it
        }

    private fun bubbles(u: ConversationUi) = u.items.filterIsInstance<ConversationItem.Bubble>().map { it.message }

    // ---- pure mapping ----

    @Test fun pinnableKinds() {
        val u = ui(direct, listOf(msg(1, "текст"), msg(2, "", kind = MessageKind.PHOTO), msg(3, "", kind = MessageKind.FILE),
            msg(4, "", kind = MessageKind.LOCATION), msg(5, "", kind = MessageKind.SYSTEM_UNDECRYPTABLE), msg(6, "", kind = MessageKind.CALL),
            msg(7, "", kind = MessageKind.SYSTEM_GROUP), msg(8, "новость", kind = MessageKind.NEWS)))
        assertEquals(listOf(true, true, true, true, false, false, false, false), bubbles(u).map { it.pinnable })
        assertTrue(bubbles(ui(news, listOf(msg(8, "новость", kind = MessageKind.NEWS)))).single().pinnable)
    }

    @Test fun pinsJoinMessagesNewestFirstAndSkipGoneTargets() {
        val u = ui(direct, listOf(msg(1, "старое"), msg(2, "моё", outgoing = true), msg(3, "", kind = MessageKind.PHOTO)),
            pins = listOf(pinRow(3, shared = true), pinRow(9, shared = true), pinRow(2, shared = false)))
        assertEquals(listOf(3L, 2L), u.pins.map { it.localId })
        assertEquals(PinSnippet.Photo(""), u.pins[0].snippet)
        assertEquals("Анна", u.pins[0].senderName)
        assertTrue(u.pins[0].shared)
        assertTrue(u.pins[1].outgoing)
        assertFalse(u.pins[1].shared)
    }

    @Test fun systemLinesAreSilentEventsWithTheTargetSnippet() {
        val u = ui(direct, listOf(msg(1, "Купить хлеб"), pinLineMsg(2, target = 1, pinned = true, outgoing = false),
            pinLineMsg(3, target = 1, pinned = false, outgoing = true), pinLineMsg(4, target = 99, pinned = true, outgoing = false)))
        val lines = bubbles(u).mapNotNull { it.pinLine }
        assertEquals(listOf(PinLineUi("Анна", true, PinSnippet.Text("Купить хлеб")), PinLineUi(null, false, PinSnippet.Text("Купить хлеб")),
            PinLineUi("Анна", true, PinSnippet.Gone)), lines)
        assertTrue(bubbles(u).filter { it.pinLine != null }.all { it.isEvent && !it.pinnable })
        assertEquals("an incoming pin line is not a new message (no read, no jump)", 1L, u.lastIncomingId)
    }

    @Test fun snippetsClipAt40() {
        assertEquals("a".repeat(40) + "…", clipSnippet("a".repeat(41), 40))
        assertEquals("a".repeat(40), clipSnippet("a".repeat(40), 40))
        assertEquals("a".repeat(39) + "…", clipSnippet("a".repeat(39) + "😀", 40)) // never half an emoji
    }

    // ---- screen ----

    private class Calls {
        val pins = mutableListOf<Pair<Long, Boolean>>(); val unpins = mutableListOf<Pair<Long, Boolean>>()
        var taps = 0; var lists = 0
        fun actions(index: Int = 0) = PinActions(index, onPin = { id, s -> pins += id to s }, onUnpin = { id, e -> unpins += id to e },
            onStripTap = { taps++ }, onOpenList = { lists++ })
    }

    private fun show(u: ConversationUi, calls: Calls, index: Int = 0) =
        compose.setContent { OtterTheme(ThemeMode.LIGHT) { ConversationScreen(u, "", false, {}, {}, {}, {}, {}, pins = calls.actions(index)) } }

    private fun longPress(text: String) = compose.onNode(SemanticsMatcher("bubble $text") { n ->
        (n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty() +
            n.config.getOrNull(SemanticsProperties.Text)?.joinToString().orEmpty() + ",").contains(text) &&
            n.config.getOrNull(SemanticsActions.OnLongClick) != null
    }).performTouchInput { longClick() }

    @Test fun directChatPinAsksWithThePeerName() {
        val calls = Calls()
        show(ui(direct, listOf(msg(1, "Купить хлеб"))), calls)
        longPress("Купить хлеб")
        compose.onNodeWithText("Закрепить").performClick()
        compose.onNodeWithText("Закрепить сообщение?").assertExists()
        compose.onNodeWithText("У меня и у Анна").assertExists()
        compose.onNodeWithText("Только у меня").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m15_dialog_1to1.png")
        compose.onNodeWithText("У меня и у Анна").performClick()
        assertEquals(listOf(1L to true), calls.pins)
        compose.onNodeWithText("Закрепить сообщение?").assertDoesNotExist()
    }

    @Test fun groupPinAsksForEveryone() {
        val calls = Calls()
        show(ui(group, listOf(msg(1, "Встречаемся в 7"))), calls)
        longPress("Встречаемся в 7")
        compose.onNodeWithText("Закрепить").performClick()
        compose.onNodeWithText("У всех").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m15_dialog_group.png")
        compose.onNodeWithText("Только у меня").performClick()
        assertEquals(listOf(1L to false), calls.pins)
    }

    @Test fun newsChatPinsLocallyWithoutDialog() {
        val calls = Calls()
        val a = app.ottermsg.proto.v1.Announcement.newBuilder().setTextRu("Новая версия").setTextEn("New version").build()
        show(ui(news, listOf(msg(1, "", kind = MessageKind.NEWS, data = a.toByteArray()))), calls)
        longPress("Новая версия")
        compose.onNodeWithText("Закрепить").performClick()
        compose.onNodeWithText("Закрепить сообщение?").assertDoesNotExist()
        assertEquals(listOf(1L to false), calls.pins)
    }

    @Test fun unpinLocalAtOnceSharedAsks() {
        val calls = Calls()
        show(ui(direct, listOf(msg(1, "Своё"), msg(2, "Общее")), pins = listOf(pinRow(2, shared = true), pinRow(1, shared = false))), calls)
        longPress("Своё,")
        compose.onNodeWithText("Открепить").performClick()
        assertEquals(listOf(1L to false), calls.unpins)
        longPress("Общее,")
        compose.onNodeWithText("Открепить").performClick()
        compose.onNodeWithText("Открепить сообщение?").assertExists()
        compose.onNodeWithText("Открепить у всех").performClick()
        assertEquals(listOf(1L to false, 2L to true), calls.unpins)
    }

    @Test fun systemLineHasNoMenu() {
        val calls = Calls()
        show(ui(direct, listOf(msg(1, "Купить хлеб"), pinLineMsg(2, target = 1, pinned = true, outgoing = false))), calls)
        compose.onNodeWithText("Анна закрепил(а) «Купить хлеб»").assertExists()
        compose.onNodeWithText("Закрепить").assertDoesNotExist()
    }

    @Test fun systemLines() {
        val long = "Не забудь взять документы на дачу и ключи от гаража"
        show(ui(group, listOf(msg(1, long), pinLineMsg(2, target = 1, pinned = true, outgoing = false),
            msg(3, "Ок", outgoing = true), pinLineMsg(4, target = 3, pinned = true, outgoing = true),
            pinLineMsg(5, target = 1, pinned = false, outgoing = false), pinLineMsg(6, target = 42, pinned = true, outgoing = false))), Calls())
        val clipped = long.take(40).trimEnd() + "…"
        compose.onNodeWithText("Анна закрепил(а) «$clipped»").assertExists()
        compose.onNodeWithText("Вы закрепили «Ок»").assertExists()
        compose.onNodeWithText("Анна открепил(а) «$clipped»").assertExists()
        compose.onNodeWithText("Анна закрепил(а) «сообщение»").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m15_system_line.png")
    }

    @Test fun stripWithOnePin() {
        val calls = Calls()
        show(ui(direct, listOf(msg(1, "Код от домофона 1234"), msg(2, "Привет")), pins = listOf(pinRow(1, shared = true))), calls)
        compose.onNodeWithText("Закреплённое сообщение", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("Закреплённое сообщение: Код от домофона 1234. Нажмите, чтобы перейти").performClick()
        assertEquals(1, calls.taps)
        compose.onNodeWithContentDescription("Все закреплённые").performClick()
        assertEquals(1, calls.lists)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m15_strip_1.png")
    }

    @Test fun stripWithThreePinsShowsTheCurrentOne() {
        val calls = Calls()
        val photo = msg(2, "Дача", kind = MessageKind.PHOTO)
        show(ui(direct, listOf(msg(1, "Код от домофона 1234"), photo, msg(3, "", kind = MessageKind.LOCATION), msg(4, "Привет")),
            pins = listOf(pinRow(3, shared = true), pinRow(2, shared = false), pinRow(1, shared = true))), calls, index = 1)
        compose.onNodeWithText("Закреплено · 2 из 3", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("📷 Фото · Дача", useUnmergedTree = true).assertExists()
        val strip = compose.onNodeWithContentDescription("Закреплённое сообщение 2 из 3: 📷 Фото · Дача. Нажмите, чтобы перейти")
        val actions = strip.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Все закреплённые"), actions.map { it.label })
        actions.single().action()
        assertEquals(1, calls.lists)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m15_strip_3.png")
    }

    @Test fun noStripWithoutPins() {
        show(ui(direct, listOf(msg(1, "Привет"))), Calls())
        compose.onNodeWithContentDescription("Все закреплённые").assertDoesNotExist()
    }
}

/** D161: the view model's pin flow, actions and strip cycling. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PinVmTest {
    private class Store(msgs: List<MessageEntity>) : ConversationStore {
        val m = MutableStateFlow(msgs)
        override fun observeMessages(conversationId: Long) = m
        override fun observeConversation(conversationId: Long) = MutableStateFlow<ConversationEntity?>(ConversationEntity(7, ANNA, "Анна", 0))
        override suspend fun sendText(conversationId: Long, text: String): Long? = null
        override suspend fun retry(localId: Long) = true
        override suspend fun deleteLocal(localId: Long) {}
        override suspend fun setDraft(conversationId: Long, draft: String) {}
        override suspend fun markConversationRead(conversationId: Long) {}
    }

    private class Pins(rows: List<PinEntity>) : PinStore {
        val rows = MutableStateFlow(rows)
        val calls = mutableListOf<String>()
        override fun observe(cid: Long) = rows
        override suspend fun pin(localId: Long, shared: Boolean): Boolean { calls += "pin $localId $shared"; return true }
        override suspend fun unpin(localId: Long, everyone: Boolean): Boolean { calls += "unpin $localId $everyone"; return true }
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
        override fun newCameraFile() = File("x")
        override fun discard(file: File) {}
    }

    private val dispatcher = StandardTestDispatcher()
    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.vm(pins: Pins, state: SavedStateHandle = SavedStateHandle(mapOf("id" to 7L))): ConversationViewModel {
        val vm = ConversationViewModel(Store((1..3L).map { msg(it, "m$it") }), Photos(), state, pinStore = pins)
        vm.ui.launchIn(backgroundScope)
        runCurrent()
        return vm
    }

    @Test fun stripTapFocusesAndCyclesToOlderPins() = runTest(dispatcher) {
        val state = SavedStateHandle(mapOf("id" to 7L))
        val vm = vm(Pins(listOf(pinRow(3, true), pinRow(2, false), pinRow(1, true))), state)
        assertEquals(listOf(3L, 2L, 1L), vm.ui.value.pins.map { it.localId })
        val seen = (1..4).map { vm.onPinStripTap(); vm.focus.value.also { vm.focusShown() } }
        assertEquals(listOf(3L, 2L, 1L, 3L), seen)
        assertEquals(1, vm.pinIndex.value)
        assertEquals(1, state.get<Int>(ConversationViewModel.KEY_PIN_INDEX))
    }

    @Test fun indexSurvivesFewerPins() = runTest(dispatcher) {
        val pins = Pins(listOf(pinRow(3, true), pinRow(2, false), pinRow(1, true)))
        val vm = vm(pins, SavedStateHandle(mapOf("id" to 7L, ConversationViewModel.KEY_PIN_INDEX to 2)))
        pins.rows.value = listOf(pinRow(3, true))
        runCurrent()
        assertEquals(3L, vm.nextPin())
        assertEquals(3L, vm.nextPin())
    }

    @Test fun noPinsNoFocus() = runTest(dispatcher) {
        val vm = vm(Pins(emptyList()))
        assertNull(vm.nextPin())
        vm.onPinStripTap()
        assertEquals(-1L, vm.focus.value)
    }

    @Test fun pinAndUnpinGoToTheStore() = runTest(dispatcher) {
        val pins = Pins(emptyList())
        val vm = vm(pins)
        vm.pin(2, shared = true); vm.unpin(3, everyone = false); runCurrent()
        assertEquals(listOf("pin 2 true", "unpin 3 false"), pins.calls)
    }
}
