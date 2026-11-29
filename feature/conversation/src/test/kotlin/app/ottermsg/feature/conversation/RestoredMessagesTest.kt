package app.ottermsg.feature.conversation

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.entity.ContactEntity
import app.ottermsg.core.database.entity.ConversationEntity
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.model.AttachmentState
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.core.ui.theme.OtterTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import app.ottermsg.core.data.media.FileKind
import app.ottermsg.core.data.media.FileState
import app.ottermsg.core.data.media.FileUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

/** M6: a reset chip with the contact's name; restored photos show «Нет в резервной копии». */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru")
class RestoredMessagesTest {
    @get:Rule val compose = createComposeRule()
    private fun id(n: Int) = ByteArray(16) { n.toByte() }
    private val me = id(1); private val boris = id(2)
    private val t0 = 1_800_000_000_000L
    private val conv = ConversationEntity(5, boris, "Борис", t0)
    private val contacts = listOf(ContactEntity(boris, "boris", "Борис", ByteArray(32), ByteArray(33), false, false, false, 1))
    private val msgs = listOf(
        MessageEntity(1, id(11), 5, boris, false, t0, t0, "кот", MessageStatus.DELIVERED, MessageKind.PHOTO),
        MessageEntity(2, id(12), 5, boris, false, t0 + 1000, t0, "", MessageStatus.DELIVERED, MessageKind.SYSTEM_RESET),
    )
    private val att = AttachmentEntity(messageLocalId = 1, blobKey = ByteArray(32), key = ByteArray(32), digest = ByteArray(32), size = 100,
        mime = "image/jpeg", width = 640, height = 480, thumb = null, file = null, state = AttachmentState.NOT_IN_BACKUP)

    @Test fun mappingAndRendering() {
        val ui = conversationUi(conv, msgs, null, contacts, me, ZoneId.of("Etc/GMT-3"), mapOf(1L to att))
        val bubbles = ui.items.filterIsInstance<ConversationItem.Bubble>()
        assertEquals(PhotoState.NotInBackup, bubbles[0].message.photo!!.state)
        assertEquals("Борис", bubbles[1].message.resetName)
        assertTrue(bubbles[1].message.isEvent)
        compose.setContent { OtterTheme { ConversationScreen(ui, "", false, {}, {}, {}, {}, {}) } }
        compose.onNodeWithText("Борис восстановил(а) аккаунт").assertExists()
        compose.onNodeWithText("Нет в резервной копии", useUnmergedTree = true).assertExists()
    }

    /** D55/D147: a restored failed file or photo has nothing to re-send, so «Повторить» is not offered (menu or TalkBack). */
    @Test fun restoredFailedMediaIsNotRetried() {
        val failed = listOf(
            MessageEntity(1, id(21), 5, me, true, t0, t0, "", MessageStatus.FAILED, MessageKind.FILE),
            MessageEntity(2, id(22), 5, me, true, t0 + 1000, t0, "кот", MessageStatus.FAILED, MessageKind.PHOTO),
            MessageEntity(3, id(23), 5, me, true, t0 + 2000, t0, "привет", MessageStatus.FAILED),
        )
        val ui = conversationUi(conv, failed, null, contacts, me, ZoneId.of("UTC"), mapOf(2L to att.copy(messageLocalId = 2)))
        val files = FileActions(observe = { kotlinx.coroutines.flow.flowOf(
            FileUi("отчёт.pdf", 3000, FileKind.DOCUMENT, false, FileState.NOT_IN_BACKUP, 0f, true, false, null)) })
        compose.setContent { OtterTheme { ConversationScreen(ui, "", false, {}, {}, {}, {}, {}, files = files) } }
        compose.waitForIdle()
        fun retries(n: androidx.compose.ui.semantics.SemanticsNode) =
            n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString() to
                n.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.CustomActions).orEmpty().any { it.label == "Повторить" }
        val withRetry = compose.onAllNodes(SemanticsMatcher("any") { true }).fetchSemanticsNodes().map(::retries).filter { it.second }
        assertEquals(1, withRetry.size)
        assertTrue(withRetry.single().first, withRetry.single().first.contains("привет"))
        compose.onNode(SemanticsMatcher("file") { n ->
            n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty().contains("отчёт.pdf")
        }).performTouchInput { longClick() }
        compose.onNodeWithText("Удалить у меня").assertExists()
        compose.onNodeWithText("Повторить").assertDoesNotExist()
    }
}
