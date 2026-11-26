package app.ottermsg.notify

import app.ottermsg.core.data.security.AppLock
import app.ottermsg.core.data.security.FakeLockStore
import app.ottermsg.core.data.security.PlainHasher
import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.core.app.NotificationCompat
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.data.push.ActiveConversation
import app.ottermsg.core.data.push.AppVisibility
import app.ottermsg.core.data.settings.Settings
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.ContactEntity
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** D62 on Robolectric: what gets posted, when nothing is, and that a read cancels. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "ru") // plain Application: OtterApp would open the real (SQLCipher) graph
class MessageNotifierTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(app, OtterDatabase::class.java).allowMainThreadQueries().build()
    private val settings = Settings(db.settingsDao())
    private val active = ActiveConversation()
    private val visibility = AppVisibility()
    private val notifier = MessageNotifier(app, db, settings, active, visibility,
        AppLock(FakeLockStore(), { 0L }, PlainHasher))
    private val shadowNm get() = shadowOf(app.getSystemService(NotificationManager::class.java))
    private val mama = ByteArray(16) { 1 }
    private var cid = 0L

    @Before fun setUp() = runBlocking {
        Channels.create(app)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        db.contactDao().upsert(ContactEntity(mama, "mama", "Мама", ByteArray(32), ByteArray(33), verified = true,
            identityChanged = false, revoked = false, entryVersion = 1))
        cid = db.conversationDao().getOrCreateDirect(mama, "Мама", 1)
        for ((i, text) in listOf("Купи хлеб", "и молоко").withIndex()) {
            db.messageDao().insert(MessageEntity(messageId = ByteArray(16) { (i + 10).toByte() }, conversationId = cid, senderId = mama,
                outgoing = false, sentMs = 100L + i, receivedMs = 100L + i, body = text, status = MessageStatus.DELIVERED, kind = MessageKind.TEXT))
        }
    }

    @After fun tearDown() = db.close()

    private fun posted(): Notification? = shadowNm.getNotification(cid.toInt())

    @Test fun postsPrivateMessagingStyleWithActions() = runBlocking {
        notifier.onIncoming(cid)
        val n = posted()!!
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        assertEquals("Otter", n.publicVersion.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("Новое сообщение", n.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(2, n.actions.size)
        assertEquals(Channels.MESSAGES, n.channelId)
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)!!
        assertEquals(listOf("Купи хлеб", "и молоко"), style.messages.map { it.text.toString() })
        assertEquals("Мама", style.messages[0].person!!.name.toString())
        assertNotNull(shadowNm.getNotification(MessageNotifier.SUMMARY_ID))
        assertNotNull(n.contentIntent)
    }

    @Test fun activeChatWhileVisibleIsSilent() = runBlocking {
        active.id = cid; visibility.visible = true
        notifier.onIncoming(cid)
        assertNull(posted())
        visibility.visible = false // same chat, app in the background: notify
        notifier.onIncoming(cid)
        assertNotNull(posted())
    }

    @Test fun readCancels() = runBlocking {
        notifier.onIncoming(cid)
        assertNotNull(posted())
        notifier.onRead(cid)
        assertNull(posted())
        assertNull(shadowNm.getNotification(MessageNotifier.SUMMARY_ID))
    }

    @Test fun disabledInAppPostsNothing() = runBlocking {
        settings.setNotificationsEnabled(false)
        notifier.onIncoming(cid)
        assertTrue(shadowNm.allNotifications.isEmpty())
    }

    @Test fun missingPermissionPostsNothing() = runBlocking {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notifier.onIncoming(cid)
        assertTrue(shadowNm.allNotifications.isEmpty())
    }

    @Test fun newsUsesTheNewsChannelWithoutReply() = runBlocking {
        val news = db.conversationDao().getOrCreateNews(1)
        val now = System.currentTimeMillis()
        val old = now - 10 * 86_400_000L
        for ((i, p) in listOf(old to "старая", now to "Вышла версия 0.6.0").withIndex()) {
            db.messageDao().insert(MessageEntity(messageId = ByteArray(32) { (i + 1).toByte() }, conversationId = news,
                senderId = ByteArray(16) { 7 }, outgoing = false, sentMs = p.first, receivedMs = now, body = p.second,
                status = MessageStatus.DELIVERED, kind = MessageKind.NEWS))
            db.conversationDao().incrementUnread(news)
        }
        notifier.onIncoming(news)
        val n = shadowNm.getNotification(news.toInt())!!
        assertEquals(Channels.NEWS, n.channelId)
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        assertEquals("Новое сообщение", n.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(listOf("Прочитано"), n.actions.map { it.title.toString() })
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)!!
        assertEquals("Новости Выдры", style.conversationTitle.toString())
        assertEquals(false, style.isGroupConversation)
        assertEquals(listOf("Вышла версия 0.6.0"), style.messages.map { it.text.toString() }) // older than 3 days: no line
        assertEquals("Выдра", style.messages[0].person!!.name.toString())
        val channel = app.getSystemService(NotificationManager::class.java).getNotificationChannel(Channels.NEWS)
        assertEquals("Новости", channel.name.toString())
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
        notifier.onRead(news)
        assertNull(shadowNm.getNotification(news.toInt()))
    }

    @Test fun mutedDirectChatPostsNothing() = runBlocking {
        db.conversationDao().setMuted(cid, true)
        notifier.onIncoming(cid)
        assertNull(posted())
        assertNull(shadowNm.getNotification(MessageNotifier.SUMMARY_ID))
    }

    @Test fun unmutedAgainPosts() = runBlocking {
        db.conversationDao().setMuted(cid, true)
        notifier.onIncoming(cid)
        assertNull(posted())
        db.conversationDao().setMuted(cid, false)
        notifier.onIncoming(cid)
        assertNotNull(posted())
    }

    @Test fun mutedGroupPostsNothing() = runBlocking {
        val gid = db.conversationDao().getOrCreateGroupConversation(ByteArray(16) { 9 }, "Семья", 1)
        db.messageDao().insert(MessageEntity(messageId = ByteArray(16) { 50 }, conversationId = gid, senderId = mama,
            outgoing = false, sentMs = 200, receivedMs = 200, body = "Ужин в 7", status = MessageStatus.DELIVERED, kind = MessageKind.TEXT))
        db.conversationDao().setMuted(gid, true)
        notifier.onIncoming(gid)
        assertNull(shadowNm.getNotification(gid.toInt()))
        assertNull(shadowNm.getNotification(MessageNotifier.SUMMARY_ID))
    }

    @Test fun mutedNewsPostsNothing() = runBlocking {
        val news = db.conversationDao().getOrCreateNews(1)
        val now = System.currentTimeMillis()
        db.messageDao().insert(MessageEntity(messageId = ByteArray(32) { 1 }, conversationId = news,
            senderId = ByteArray(16) { 7 }, outgoing = false, sentMs = now, receivedMs = now, body = "Вышла версия 0.6.0",
            status = MessageStatus.DELIVERED, kind = MessageKind.NEWS))
        db.conversationDao().incrementUnread(news)
        notifier.onIncoming(news)
        assertNotNull(shadowNm.getNotification(news.toInt())) // the fixture posts unmuted
        notifier.onRead(news)
        db.conversationDao().setMuted(news, true)
        notifier.onIncoming(news)
        assertNull(shadowNm.getNotification(news.toInt()))
        assertNull(shadowNm.getNotification(MessageNotifier.SUMMARY_ID))
    }

    @Test fun mutingOneChatClearsItsNotificationAndTheSummaryWhenLast() = runBlocking {
        val b = db.conversationDao().getOrCreateDirect(ByteArray(16) { 2 }, "Папа", 1)
        db.messageDao().insert(MessageEntity(messageId = ByteArray(16) { 60 }, conversationId = b, senderId = ByteArray(16) { 2 },
            outgoing = false, sentMs = 300, receivedMs = 300, body = "Привет", status = MessageStatus.DELIVERED, kind = MessageKind.TEXT))
        notifier.onIncoming(cid)
        notifier.onIncoming(b)
        assertNotNull(posted()); assertNotNull(shadowNm.getNotification(b.toInt()))
        // exactly MessageRepository.setMuted (constructing it here needs the whole data graph)
        suspend fun mute(id: Long) { db.conversationDao().setMuted(id, true); notifier.onRead(id) }
        mute(cid)
        assertNull(posted())
        assertNotNull(shadowNm.getNotification(b.toInt()))
        assertNotNull(shadowNm.getNotification(MessageNotifier.SUMMARY_ID))
        mute(b)
        assertNull(shadowNm.getNotification(b.toInt()))
        assertNull(shadowNm.getNotification(MessageNotifier.SUMMARY_ID))
    }
}
