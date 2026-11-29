package app.ottermsg.core.data

import app.ottermsg.core.crypto.BlobCipher
import app.ottermsg.core.data.media.IncomingAttachments
import app.ottermsg.core.data.media.MediaFiles
import app.ottermsg.core.data.media.MimeTypes
import app.ottermsg.core.data.platform.JvmAppDirs
import app.ottermsg.core.database.JvmDatabases
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.model.AttachmentState
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.core.database.tx
import app.ottermsg.proto.v1.Attachment
import app.ottermsg.proto.v1.FileShare
import com.google.protobuf.ByteString
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** DSK1: shared engine code runs on desktop JVM against the JVM-built database. */
class JvmEngineSmokeTest {
    @get:Rule val tmp = TemporaryFolder()

    /** An incoming FILE message row, as the DAO tests insert one. */
    private suspend fun insertFileMessage(db: OtterDatabase): Long =
        db.messageDao().insert(MessageEntity(messageId = ByteArray(16) { 7 }, conversationId = 1, senderId = ByteArray(16) { 1 },
            outgoing = false, sentMs = 1, receivedMs = 1, body = "", status = MessageStatus.DELIVERED, kind = MessageKind.FILE))

    private fun part(plain: Long) = Attachment.newBuilder()
        .setBlobKey(ByteString.copyFrom(ByteArray(32) { 1 })).setKey(ByteString.copyFrom(ByteArray(32) { 2 }))
        .setDigest(ByteString.copyFrom(ByteArray(32) { 3 })).setSize(BlobCipher.ciphertextSize(plain)).build()

    @Test fun fileSharePartsAreStored() = runBlocking {
        val db = JvmDatabases.inMemory()
        try {
            val files = MediaFiles(JvmAppDirs(tmp.root))
            val localId = insertFileMessage(db)
            val share = FileShare.newBuilder().setName("a.pdf").setSize(3).addParts(part(3)).build()
            val mimes = MimeTypes { "application/pdf" }
            db.tx { IncomingAttachments.insertParts(db, files, localId, share, mimes) } // receivers call it inside their transaction
            val parts = db.attachmentDao().parts(localId)
            assertEquals(1, parts.size)
            assertEquals(AttachmentState.REMOTE, parts[0].state)
            assertEquals("application/pdf", parts[0].mime)
            assertTrue(files.file(parts[0].file!!).path.startsWith(tmp.root.path))
        } finally { db.close() }
    }
}
