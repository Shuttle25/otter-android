package app.ottermsg.notify

import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationContentTest {
    private fun msg(sender: Int, body: String, kind: Int = MessageKind.TEXT, t: Long, outgoing: Boolean = false) = MessageEntity(localId = t,
        messageId = ByteArray(16), conversationId = 7, senderId = ByteArray(16) { sender.toByte() }, outgoing = outgoing,
        sentMs = t, receivedMs = t, body = body, status = MessageStatus.DELIVERED, kind = kind)

    @Test fun directChat() {
        val c = NotificationContent.build(title = "Мама", group = false,
            messages = listOf(msg(1, "Купи хлеб", t = 1), msg(1, "", MessageKind.PHOTO, 2), msg(1, "дача", MessageKind.PHOTO, 3)),
            names = mapOf(ByteArray(16) { 1 }.toHexKey() to "Мама"), photoLabel = "Фото")
        assertEquals("Мама", c.title)
        assertEquals(listOf("Мама" to "Купи хлеб", "Мама" to "Фото", "Мама" to "Фото: дача"), c.lines.map { it.sender to it.text })
    }

    @Test fun keepsLastSix() {
        val c = NotificationContent.build("Семья", true, (1..9).map { msg(2, "m$it", t = it.toLong()) },
            mapOf(ByteArray(16) { 2 }.toHexKey() to "Папа"), "Фото")
        assertEquals((4..9).map { "m$it" }, c.lines.map { it.text })
        assertEquals("Папа", c.lines.first().sender)
    }

    @Test fun skipsOutgoingAndSystemAndSortsByTime() {
        val c = NotificationContent.build("Семья", true, listOf(msg(2, "b", t = 5), msg(3, "a", t = 4),
            msg(2, "", MessageKind.SYSTEM_GROUP, 6), msg(9, "мой", t = 7, outgoing = true)), emptyMap(), "Фото")
        assertEquals(listOf("Семья" to "a", "Семья" to "b"), c.lines.map { it.sender to it.text })
    }

    @Test fun newsLinesUseTheLocalizedSender() {
        val c = NotificationContent.build("Новости Выдры", false, listOf(msg(5, "Вышла версия 0.6.0", MessageKind.NEWS, 1)),
            emptyMap(), "Фото", newsSender = "Выдра")
        assertEquals(listOf("Выдра" to "Вышла версия 0.6.0"), c.lines.map { it.sender to it.text })
    }

    /** M11 (D140): a pin or a live start shows a fixed line, never the coordinate fallback body (lock screen). */
    @Test fun locationsShowNoCoordinates() {
        val body = "📍 Местоположение: 55.75580, 37.61730\ngeo:55.75580,37.61730"
        fun loc(period: Int, t: Long) = msg(1, body, MessageKind.LOCATION, t).copy(systemData =
            app.ottermsg.proto.v1.Location.newBuilder().setLatE7(557_558_000).setLonE7(376_173_000).setLivePeriodS(period).build().toByteArray())
        val c = NotificationContent.build("Мама", false, listOf(loc(0, 1), loc(900, 2), msg(1, body, MessageKind.LOCATION, 3)),
            emptyMap(), "Фото", locationLabel = "📍 Местоположение", liveLabel = "📍 Трансляция местоположения")
        assertEquals(listOf("📍 Местоположение", "📍 Трансляция местоположения", "📍 Местоположение"), c.lines.map { it.text })
        for (l in c.lines) { assert(!l.text.contains("55.7")); assert(!l.text.contains("geo:")) }
    }

    /** D147: a file shows its name (a caption appended); an unreadable share falls back to the label. */
    @Test fun filesShowTheirName() {
        fun file(name: String, caption: String, t: Long) = msg(1, caption, MessageKind.FILE, t).copy(systemData =
            app.ottermsg.proto.v1.FileShare.newBuilder().setName(name).setSize(10).setCaption(caption).build().toByteArray())
        val c = NotificationContent.build("Мама", false, listOf(file("отчёт.pdf", "", 1), file("отчёт.pdf", "подпись", 2),
            msg(1, "", MessageKind.FILE, 3), msg(1, "", MessageKind.FILE, 4).copy(systemData = byteArrayOf(0x0a, 0x7f))),
            emptyMap(), "Фото", fileLabel = "Файл")
        assertEquals(listOf("📎 отчёт.pdf", "📎 отчёт.pdf: подпись", "📎 Файл", "📎 Файл"), c.lines.map { it.text })
    }
}
