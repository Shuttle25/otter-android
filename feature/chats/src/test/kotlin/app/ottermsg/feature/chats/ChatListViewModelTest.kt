package app.ottermsg.feature.chats

import app.ottermsg.core.database.model.ConversationSummary
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

class ChatListViewModelTest {
    private val zone = ZoneId.of("Etc/GMT-3")
    private val now = LocalDateTime.of(2026, 11, 10, 18, 30).atZone(zone).toInstant().toEpochMilli()
    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int) = LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

    private fun summary(id: Long, ms: Long, body: String?, outgoing: Boolean?, status: Int?, kind: Int? = MessageKind.TEXT, unread: Int = 0) =
        ConversationSummary(id, "Чат $id", ByteArray(16), unread, ms, body, status, outgoing, kind)

    @Test fun mapsRows() {
        val rows = chatRows(listOf(
            summary(1, at(2026, 11, 10, 9, 5), "Привет", outgoing = true, status = MessageStatus.READ),
            summary(2, at(2026, 11, 9, 23, 59), "вчера", outgoing = false, status = MessageStatus.DELIVERED, unread = 3),
            summary(3, at(2026, 11, 10, 8, 0), "", outgoing = false, status = MessageStatus.DELIVERED, kind = MessageKind.SYSTEM_UNDECRYPTABLE),
            summary(4, at(2026, 11, 10, 7, 0), null, outgoing = null, status = null, kind = null),
        ), now, zone, Locale.forLanguageTag("ru"))

        assertEquals("09:05", rows[0].time)
        assertEquals(MessageStatus.READ, rows[0].status)
        assertTrue(rows[0].outgoing)

        assertEquals("9 нояб.", rows[1].time)
        assertNull(rows[1].status) // incoming rows never show a delivery icon
        assertEquals(3, rows[1].unread)

        assertTrue(rows[2].previewIsSystem)
        assertNull(rows[3].preview) // empty conversation
    }

    @Test fun englishDates() {
        val rows = chatRows(listOf(summary(1, at(2026, 1, 2, 3, 4), "x", false, null)), now, zone, Locale.ENGLISH)
        assertEquals("2 Jan", rows[0].time)
    }

    @Test fun emptyStateWaitsForFirstSync() {
        val connecting = app.ottermsg.core.network.ConnectionState.Connecting
        val waiting = app.ottermsg.core.network.ConnectionState.Waiting(0, "x")
        assertEquals(ChatListState.Loading, chatListState(null, directorySynced = true, connection = connecting))
        assertEquals(ChatListState.Loading, chatListState(emptyList(), directorySynced = false, connection = connecting))
        assertEquals(ChatListState.Empty, chatListState(emptyList(), directorySynced = true, connection = connecting))
        assertEquals(ChatListState.Empty, chatListState(emptyList(), directorySynced = false, connection = waiting))
        val row = chatRows(listOf(summary(1, now, "x", outgoing = true, status = MessageStatus.SENT)), now, zone, Locale.ROOT)
        assertEquals(ChatListState.Content(row), chatListState(row, directorySynced = false, connection = connecting))
    }

    @Test fun groupRowsShowAuthorAndEvents() {
        val gid = ByteArray(16) { 9 }; val boris = ByteArray(16) { 2 }
        val names = Names(mapOf(boris.joinToString("") { "%02x".format(it) } to "Борис"))
        val ev = app.ottermsg.proto.v1.GroupEvent.newBuilder().setType(app.ottermsg.proto.v1.GroupEvent.Type.LEFT)
            .setActor(com.google.protobuf.ByteString.copyFrom(boris)).build()
        val rows = chatRows(listOf(
            ConversationSummary(1, "Семья", null, 0, now, "привет", MessageStatus.DELIVERED, false, MessageKind.TEXT, gid, true, boris, null),
            ConversationSummary(2, "Дача", null, 0, now, "", MessageStatus.DELIVERED, false, MessageKind.SYSTEM_GROUP, gid, false, boris, ev.toByteArray()),
        ), now, zone, Locale.ROOT, names)
        assertEquals("Борис", rows[0].authorName); assertTrue(rows[0].isGroup); assertTrue(rows[0].family)
        assertTrue(gid.contentEquals(rows[0].seed))
        assertEquals(app.ottermsg.proto.v1.GroupEvent.Type.LEFT, rows[1].event!!.type)
        assertNull(rows[1].authorName)
    }

    @Test fun photoRowsAreMarked() {
        val now = System.currentTimeMillis()
        val rows = chatRows(listOf(
            ConversationSummary(1, "Мама", ByteArray(16), 0, now, "Дача", MessageStatus.DELIVERED, false, MessageKind.PHOTO),
            ConversationSummary(2, "Папа", ByteArray(16), 0, now, "текст", MessageStatus.DELIVERED, false, MessageKind.TEXT),
        ), now, java.time.ZoneId.of("UTC"), java.util.Locale.ROOT)
        assertEquals(true, rows[0].photo); assertEquals("Дача", rows[0].preview)
        assertEquals(false, rows[1].photo)
    }

    @Test fun newsRowPicksTextInPhoneLanguage() {
        val a = app.ottermsg.proto.v1.Announcement.newBuilder().setTextRu("Привет").setTextEn("Hello").build()
        val s = ConversationSummary(7, "", null, 1, now, "Привет", MessageStatus.DELIVERED, false, MessageKind.NEWS,
            lastSenderId = ByteArray(16), lastSystemData = a.toByteArray(), type = app.ottermsg.core.database.entity.ConversationType.NEWS)
        val en = chatRows(listOf(s), now, zone, Locale.ENGLISH).single()
        assertTrue(en.news)
        assertEquals("Hello", en.preview)
        assertNull(en.authorName)
        assertEquals("Привет", chatRows(listOf(s), now, zone, Locale.forLanguageTag("ru")).single().preview)
    }
    @Test fun callLinePreviewCarriesOutcomeAndNoStatus() {
        val call = ConversationSummary(5, "Анна", ByteArray(16), 1, at(2026, 11, 10, 9, 0), "", MessageStatus.READ, true, MessageKind.CALL,
            lastCallOutcome = 1, lastCallDurationS = 192)
        val text = summary(6, at(2026, 11, 10, 9, 0), "hi", outgoing = true, status = MessageStatus.READ)
        val rows = chatRows(listOf(call, text), now, zone, Locale.forLanguageTag("ru"))
        assertEquals(1, rows[0].callOutcome); assertEquals(192L, rows[0].callDurationS)
        assertNull(rows[0].status) // a call line shows no delivery ticks
        assertNull(rows[1].callOutcome)
    }

    /** M11 (D140): never the coordinate fallback body; pin vs live from the stored Location. */
    @Test fun locationRowsShowNoCoordinates() {
        val now = System.currentTimeMillis()
        val body = "📍 Местоположение: 55.75580, 37.61730\ngeo:55.75580,37.61730"
        fun loc(period: Int) = app.ottermsg.proto.v1.Location.newBuilder().setLatE7(557_558_000).setLonE7(376_173_000)
            .setLivePeriodS(period).build().toByteArray()
        val rows = chatRows(listOf(
            ConversationSummary(1, "Мама", ByteArray(16), 0, now, body, MessageStatus.DELIVERED, false, MessageKind.LOCATION,
                lastSystemData = loc(0)),
            ConversationSummary(2, "Семья", ByteArray(16), 0, now, body, MessageStatus.DELIVERED, false, MessageKind.LOCATION,
                groupId = ByteArray(16), lastSenderId = ByteArray(16) { 2 }, lastSystemData = loc(900)),
            ConversationSummary(3, "Папа", ByteArray(16), 0, now, body, MessageStatus.SENT, true, MessageKind.LOCATION,
                lastSystemData = byteArrayOf(-1, -1)), // unreadable: still a pin, still no coordinates
        ), now, ZoneId.of("UTC"), Locale.ROOT, Names(mapOf("02".repeat(16) to "Папа")))
        assertEquals(listOf(LocationPreview.PIN, LocationPreview.LIVE, LocationPreview.PIN), rows.map { it.location })
        for (r in rows) assertNull(r.preview)
        assertEquals("Папа", rows[1].authorName)
        assertEquals(MessageStatus.SENT, rows[2].status)
    }
}
