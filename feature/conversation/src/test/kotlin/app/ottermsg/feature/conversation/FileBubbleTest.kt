package app.ottermsg.feature.conversation

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.ottermsg.core.data.media.FileKind
import app.ottermsg.core.data.media.FileState
import app.ottermsg.core.data.media.FileUi
import app.ottermsg.core.ui.components.DeliveryStatus
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import app.ottermsg.feature.media.RiskyFileDialog
import app.ottermsg.feature.media.fileKindIcon
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

/** D147: the file bubble in every state (mockup 1), the preview sheet (mockup 2), «Без сжатия» and the risky warning (8 B). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class FileBubbleTest {
    @get:Rule val compose = createComposeRule()

    private val mib = 1L shl 20

    private fun file(state: FileState, outgoing: Boolean = false, name: String = "Отчёт за ноябрь.pdf", size: Long = 2_516_582,
                     progress: Float = 0f, original: Boolean = false, thumb: ByteArray? = null, quota: Boolean = false) =
        FileUi(name, size, app.ottermsg.core.data.media.FileNames.kind(name), app.ottermsg.core.data.media.FileNames.risky(name),
            state, progress, outgoing, original, thumb, quota)

    private fun msg(outgoing: Boolean = false, caption: String = "") =
        MessageUi(1, outgoing, caption, 0, if (outgoing) DeliveryStatus.SENT else DeliveryStatus.DELIVERED, false, "Мама", file = 1L)

    private fun description(): String =
        compose.onNode(SemanticsMatcher("bubble") { it.config.getOrNull(SemanticsProperties.ContentDescription) != null })
            .fetchSemanticsNode().config[SemanticsProperties.ContentDescription].first()

    private fun jpeg(): ByteArray {
        val b = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF4F8A8B.toInt()) }
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
    }

    @Test fun remoteShowsSizeAndTypeAndDownloads() {
        var downloads = 0
        compose.setContent { OtterTheme { FileBubble(msg(), file(FileState.REMOTE), onDownload = { downloads++ }) } }
        compose.onNodeWithText("2,4 МБ · PDF", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Отчёт за ноябрь.pdf", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("Скачать", useUnmergedTree = true).performClick()
        assertEquals(1, downloads)
        val d = description()
        assertTrue(d, d.contains("Отчёт за ноябрь.pdf") && d.contains("2,4 МБ") && d.contains("Скачать"))
    }

    @Test fun movingShowsProgressAndCancels() {
        var cancels = 0
        var out by mutableStateOf(true)
        compose.setContent { OtterTheme { FileBubble(msg(out), file(FileState.MOVING, out, size = 240 * mib, progress = .35f), onCancel = { cancels++ }) } }
        compose.onNodeWithText("Отправка · 84 из 240 МБ", useUnmergedTree = true).assertExists()
        assertTrue(description().contains("Отправка · 84 из 240 МБ"))
        compose.onNodeWithContentDescription("Отменить", useUnmergedTree = true).performClick()
        assertEquals(1, cancels)
        out = false
        compose.onNodeWithText("Загрузка · 84 из 240 МБ", useUnmergedTree = true).assertExists()
    }

    @Test fun readyTapOpens() {
        var taps = 0
        compose.setContent { OtterTheme { FileBubble(msg(), file(FileState.READY), onTap = { taps++ }) } }
        compose.onNodeWithText("2,4 МБ · PDF", useUnmergedTree = true).assertExists()
        compose.onNode(SemanticsMatcher("bubble") { it.config.getOrNull(SemanticsProperties.ContentDescription) != null }).performClick()
        assertEquals(1, taps)
        assertTrue(description().contains("Открыть"))
    }

    @Test fun failedOffersRetry() {
        var retries = 0
        compose.setContent { OtterTheme { FileBubble(msg(), file(FileState.FAILED), onRetry = { retries++ }) } }
        compose.onNodeWithText("Повторить", useUnmergedTree = true).performClick()
        assertEquals(1, retries)
    }

    @Test fun outgoingFailedSaysSendFailed() {
        compose.setContent { OtterTheme { FileBubble(msg(true), file(FileState.FAILED, outgoing = true)) } }
        compose.onNodeWithText("Не удалось отправить", useUnmergedTree = true).assertExists()
        assertTrue(description().contains("Не удалось отправить"))
    }

    @Test fun quotaSaysTooManyUndelivered() {
        compose.setContent { OtterTheme { FileBubble(msg(true), file(FileState.FAILED, outgoing = true, quota = true)) } }
        val quota = "Слишком много неполученных файлов — попробуйте позже"
        compose.onNodeWithText(quota, useUnmergedTree = true).assertExists()
        assertTrue(description().contains(quota))
        compose.onNodeWithText("Повторить", useUnmergedTree = true).assertExists()
    }

    /** The 44 dp rounds and the «Повторить» link still take 48 dp touches. */
    @Test fun touchTargetsAreAtLeast48dp() {
        var state by mutableStateOf(FileState.FAILED)
        compose.setContent { OtterTheme { FileBubble(msg(), file(state)) } }
        fun touch(m: SemanticsMatcher): androidx.compose.ui.geometry.Rect = compose.onNode(m, useUnmergedTree = true).fetchSemanticsNode().touchBoundsInRoot
        val min = 48 * compose.density.density - 1
        val retry = touch(androidx.compose.ui.test.hasText("Повторить") and androidx.compose.ui.test.hasClickAction())
        assertTrue("$retry", retry.height >= min)
        state = FileState.REMOTE
        val round = touch(androidx.compose.ui.test.hasClickAction() and androidx.compose.ui.test.hasAnyChild(
            androidx.compose.ui.test.hasContentDescription("Скачать")))
        assertTrue("$round", round.height >= min && round.width >= min)
    }

    @Test fun goneNotInBackupAndInvalidSaySo() {
        var state by mutableStateOf(FileState.GONE)
        compose.setContent { OtterTheme { FileBubble(msg(), if (state == FileState.INVALID) file(state, name = "") else file(state)) } }
        compose.onNodeWithText("Файл больше недоступен — попросите отправить снова", useUnmergedTree = true).assertExists()
        state = FileState.NOT_IN_BACKUP
        compose.onNodeWithText("Файл не входит в резервную копию", useUnmergedTree = true).assertExists()
        state = FileState.INVALID
        compose.onNodeWithText("Не удалось прочитать файл", useUnmergedTree = true).assertExists()
        assertTrue(description().contains("Не удалось прочитать файл"))
    }

    @Test fun noFileYetStillABubble() {
        compose.setContent { OtterTheme { FileBubble(msg(caption = "подпись"), null) } }
        compose.onNodeWithText("подпись", useUnmergedTree = true).assertExists()
    }

    @Test fun originalPhotoShowsThumbnailAndLabel() {
        compose.setContent {
            OtterTheme { FileBubble(msg(), file(FileState.READY, name = "IMG_2041.jpg", size = 4_300_000, original = true, thumb = jpeg())) }
        }
        // decoded off the main thread
        compose.waitUntil(5_000) { compose.onAllNodesWithText("без сжатия", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("IMG_2041.jpg", useUnmergedTree = true).assertExists()
    }

    @Test fun riskyDialogNamesTheSender() {
        var opens = 0; var cancels = 0
        compose.setContent { OtterTheme { RiskyFileDialog("Мама", onOpen = { opens++ }, onCancel = { cancels++ }) } }
        compose.onNodeWithText("Открыть файл приложения?").assertExists()
        compose.onNodeWithText("доверяете отправителю — Мама", substring = true).assertExists()
        compose.onNodeWithText("Всё равно открыть").performClick()
        compose.onNodeWithText("Отмена").performClick()
        assertEquals(1, opens); assertEquals(1, cancels)
    }

    @Test fun previewSheetShowsNameSizeAndSendsOnce() {
        val sends = mutableListOf<String>(); var cancels = 0
        compose.setContent {
            OtterTheme { FilePreviewContent("Договор.docx", 1_200_000, "черновик", sending = false, onCancel = { cancels++ }, onSend = { sends += it }) }
        }
        compose.onNodeWithText("Договор.docx").assertExists()
        compose.onNodeWithText("1,1 МБ · DOCX").assertExists()
        compose.onNodeWithText("черновик").assertExists()
        compose.onNodeWithText("Отправить").performClick()
        compose.onNodeWithText("Отмена").performClick()
        assertEquals(listOf("черновик"), sends); assertEquals(1, cancels)
    }

    @Test fun photoPreviewOriginalSwitch() {
        val f = java.io.File.createTempFile("photo", ".jpg")
        var original by mutableStateOf(false)
        compose.setContent {
            OtterTheme { PhotoPreview(f.path, "", sending = false, onCancel = {}, onSend = {}, original = original, onOriginal = { original = it }) }
        }
        compose.onNodeWithText("Оригинал как файл. Геометка и данные камеры будут удалены").assertExists()
        assertEquals(false, original)
        compose.onNodeWithText("Без сжатия").performClick()
        assertEquals(true, original)
    }

    @Test fun stripChoiceDialog() {
        val picked = mutableListOf<String>()
        compose.setContent { OtterTheme { StripChoiceDialog(onCompress = { picked += "c" }, onAsIs = { picked += "a" }, onCancel = { picked += "x" }) } }
        compose.onNodeWithText("Местоположение из этого формата убрать нельзя").assertExists()
        compose.onNodeWithText("Сжать").performClick()
        compose.onNodeWithText("Отправить как есть").performClick()
        compose.onNodeWithText("Отмена").performClick()
        assertEquals(listOf("c", "a", "x"), picked)
    }

    @Test fun screenshots() {
        val thumb = jpeg()
        var mode by mutableStateOf(ThemeMode.LIGHT)
        var part by mutableStateOf(0)
        compose.setContent {
            OtterTheme(mode) {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState())) {
                    if (part == 0) {
                    FileBubble(msg(), file(FileState.REMOTE))
                    FileBubble(msg(true, "Смета на ремонт, посмотри до пятницы"),
                        file(FileState.MOVING, true, "Очень длинное название сметы на ремонт квартиры в ноябре 2026 года.xlsx", 240 * mib, .35f))
                    FileBubble(msg(), file(FileState.MOVING, name = "Фото с дачи.zip", size = 240 * mib, progress = .35f))
                    FileBubble(msg(true), file(FileState.READY, true, "Договор.docx", 1_200_000))
                    FileBubble(msg(), file(FileState.READY, name = "otter-0.15.0.apk", size = 31 * mib))
                    } else if (part == 1) {
                    FileBubble(msg(), file(FileState.FAILED, name = "Песня.mp3", size = 8 * mib))
                    FileBubble(msg(true), file(FileState.FAILED, true, "Смета.xlsx", 3 * mib))
                    FileBubble(msg(true), file(FileState.FAILED, true, "Отпуск.mov", 300 * mib, quota = true))
                    FileBubble(msg(), file(FileState.GONE, name = "Видео.mp4", size = 96 * mib))
                    FileBubble(msg(), file(FileState.NOT_IN_BACKUP, name = "Архив.7z", size = 12 * mib))
                    FileBubble(msg(), file(FileState.INVALID, name = ""))
                    } else {
                    FileBubble(msg(true, "Без сжатия"), file(FileState.READY, true, "IMG_2041.jpg", 4_300_000, original = true, thumb = thumb))
                    FileBubble(msg(), null)
                    }
                }
            }
        }
        for (p in 0..2) for (m in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
            part = p; mode = m
            compose.waitForIdle()
            if (p == 2) compose.waitUntil(5_000) {
                compose.onAllNodesWithText("без сжатия", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onRoot().captureRoboImage("build/outputs/roborazzi/file_bubble_states${p + 1}_${m.name.lowercase()}.png")
        }
    }

    @Test fun dialogAndSheetScreenshots() {
        val f = java.io.File.createTempFile("photo", ".jpg")
        Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF7A9E7E.toInt()) }
            .compress(Bitmap.CompressFormat.JPEG, 80, f.outputStream())
        var mode by mutableStateOf(ThemeMode.LIGHT)
        var screen by mutableStateOf(0)
        compose.setContent {
            OtterTheme(mode) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    when (screen) {
                        0 -> Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
                            FilePreviewContent("Очень длинное название договора аренды квартиры на 2027 год.docx", 1_200_000, "",
                                sending = false, onCancel = {}, onSend = {})
                        }
                        1 -> PhotoPreview(f.path, "", sending = false, onCancel = {}, onSend = {}, original = true, onOriginal = {})
                        2 -> RiskyFileDialog("Мама", onOpen = {}, onCancel = {})
                        else -> StripChoiceDialog(onCompress = {}, onAsIs = {}, onCancel = {})
                    }
                }
            }
        }
        val names = listOf("file_preview_sheet", "photo_preview_original", "risky_dialog", "photo_strip_dialog")
        for (s in names.indices) for (m in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
            screen = s; mode = m
            compose.waitForIdle()
            captureScreenRoboImage("build/outputs/roborazzi/${names[s]}_${m.name.lowercase()}.png")
        }
    }

    /** Every FILE message is a file bubble, also an unreadable share without parts; a risky file asks first, naming the sender. */
    @Test fun screenRendersFilesAndWarnsBeforeRiskyOpen() {
        val conv = app.ottermsg.core.database.entity.ConversationEntity(7, ByteArray(16), "Мама", 0)
        fun m(id: Long) = app.ottermsg.core.database.entity.MessageEntity(id, ByteArray(16) { id.toByte() }, 7, ByteArray(16), false,
            id * 1000, id * 1000, "", app.ottermsg.core.database.model.MessageStatus.DELIVERED,
            kind = app.ottermsg.core.database.model.MessageKind.FILE)
        val ui = conversationUi(conv, listOf(m(1), m(2)), null, emptyList(), ByteArray(16), java.time.ZoneId.of("UTC"))
        assertEquals(listOf(1L, 2L), ui.items.filterIsInstance<ConversationItem.Bubble>().map { it.message.file })
        val opened = mutableListOf<String>()
        val files = FileActions(
            observe = { id -> kotlinx.coroutines.flow.flowOf(if (id == 1L) file(FileState.INVALID, name = "")
                else file(FileState.READY, name = "otter.apk", size = 31 * mib)) },
            onOpen = { _, name -> opened += name })
        compose.setContent { OtterTheme { ConversationScreen(ui, "", false, {}, {}, {}, {}, {}, files = files) } }
        compose.onNodeWithText("Не удалось прочитать файл", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("otter.apk", useUnmergedTree = true).performClick()
        compose.onNodeWithText("доверяете отправителю — Мама", substring = true).assertExists()
        assertEquals(emptyList<String>(), opened)
        compose.onNodeWithText("Всё равно открыть").performClick()
        assertEquals(listOf("otter.apk"), opened)
    }

    private fun fileMsg(body: String, name: String, caption: String) = app.ottermsg.core.database.entity.MessageEntity(1, ByteArray(16),
        7, ByteArray(16), false, 1000, 1000, body, app.ottermsg.core.database.model.MessageStatus.DELIVERED,
        kind = app.ottermsg.core.database.model.MessageKind.FILE,
        systemData = app.ottermsg.proto.v1.FileShare.newBuilder().setName(name).setSize(3000).setCaption(caption).build().toByteArray())

    /** An older app stored the fallback line as the body: the bubble (and «Копировать») shows only the caption. */
    @Test fun fileBubbleTextIsTheCaptionNotTheFallbackLine() {
        val fallback = app.ottermsg.core.data.media.FileNames.fallbackText("a.pdf", 3000, "Договор")
        val conv = app.ottermsg.core.database.entity.ConversationEntity(7, ByteArray(16), "Мама", 0)
        fun text(m: app.ottermsg.core.database.entity.MessageEntity) = conversationUi(conv, listOf(m), null, emptyList(), ByteArray(16),
            java.time.ZoneId.of("UTC")).items.filterIsInstance<ConversationItem.Bubble>().single().message.text
        assertEquals("Договор", text(fileMsg(fallback, "a.pdf", "Договор")))
        assertEquals("", text(fileMsg(app.ottermsg.core.data.media.FileNames.fallbackText("a.pdf", 3000, ""), "a.pdf", "")))
        assertEquals("своя подпись", text(fileMsg("своя подпись", "a.pdf", "")))
    }

    /** «Информация»: a file without a caption is «📎 name», never the fallback line. */
    @Test fun messageInfoNamesAFileWithoutCaption() {
        val fallback = app.ottermsg.core.data.media.FileNames.fallbackText("a.pdf", 3000, "")
        assertEquals("📎 a.pdf", messageInfoUi(fileMsg(fallback, "a.pdf", ""), emptyList(), null).text)
        assertEquals("📎 a.pdf", messageInfoUi(fileMsg("", "a.pdf", ""), emptyList(), null).text)
        assertEquals("Договор", messageInfoUi(fileMsg("Договор", "a.pdf", "Договор"), emptyList(), null).text)
    }

    @Test fun kindsHaveIcons() {
        for (k in FileKind.entries) assertTrue(fileKindIcon(k).name.isNotEmpty())
    }
}
