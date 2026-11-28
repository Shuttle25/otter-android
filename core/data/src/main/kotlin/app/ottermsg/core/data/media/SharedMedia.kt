package app.ottermsg.core.data.media

import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.proto.v1.FileShare
import app.ottermsg.proto.v1.Location
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import javax.inject.Inject

/** D149: one item of a chat's shared media (newest first everywhere). */
sealed interface SharedItem { val localId: Long; val sentMs: Long; val senderId: ByteArray; val outgoing: Boolean }

/** A photo: a compressed PHOTO message or a FILE sent «Без сжатия» (`original_photo`). */
data class MediaItem(override val localId: Long, override val sentMs: Long, override val senderId: ByteArray,
                     override val outgoing: Boolean, val kind: Kind) : SharedItem {
    enum class Kind { PHOTO, ORIGINAL }
}

/** A FILE message that is not an original photo; the UI collects [FileStore.observeFile] for its details. */
data class FileItem(override val localId: Long, override val sentMs: Long, override val senderId: ByteArray,
                    override val outgoing: Boolean) : SharedItem

/** One link occurrence: [text] as written, exactly one of [url] (scheme in lower case) / [username] set; [snippet] = the message text. */
data class LinkItem(override val localId: Long, override val sentMs: Long, override val senderId: ByteArray,
                    override val outgoing: Boolean, val text: String, val url: String?, val username: String?,
                    val snippet: String) : SharedItem

/** A pin or a live share (M11); [messageId] focuses the live map on it. */
data class PlaceItem(override val localId: Long, override val sentMs: Long, override val senderId: ByteArray,
                     override val outgoing: Boolean, val latE7: Int, val lonE7: Int, val live: Boolean,
                     val messageId: ByteArray = ByteArray(0)) : SharedItem

data class SharedCounts(val photos: Int, val files: Int, val links: Int, val places: Int) {
    val total get() = photos + files + links + places
}

data class MonthSection<T : SharedItem>(val month: YearMonth, val title: String, val items: List<T>)

/** D149: what the profile and the shared media tabs read (a fake in UI tests). */
interface SharedMediaSource {
    fun observePhotos(cid: Long): Flow<List<MediaItem>>
    fun observeFiles(cid: Long): Flow<List<FileItem>>
    fun observeLinks(cid: Long): Flow<List<LinkItem>>
    fun observePlaces(cid: Long): Flow<List<PlaceItem>>
    fun observeCounts(cid: Long): Flow<SharedCounts>
    /** The newest [n] previews: photos first, then the newest files fill the rest. */
    fun observeRecent(cid: Long, n: Int): Flow<List<SharedItem>>

    companion object {
        /** Default for screens and tests without media: every list empty. */
        val NONE: SharedMediaSource = object : SharedMediaSource {
            override fun observePhotos(cid: Long) = flowOf(emptyList<MediaItem>())
            override fun observeFiles(cid: Long) = flowOf(emptyList<FileItem>())
            override fun observeLinks(cid: Long) = flowOf(emptyList<LinkItem>())
            override fun observePlaces(cid: Long) = flowOf(emptyList<PlaceItem>())
            override fun observeCounts(cid: Long) = flowOf(SharedCounts(0, 0, 0, 0))
            override fun observeRecent(cid: Long, n: Int) = flowOf(emptyList<SharedItem>())
        }
    }
}

class SharedMedia @Inject constructor(private val db: OtterDatabase) : SharedMediaSource {
    private fun split(cid: Long): Flow<Pair<List<MediaItem>, List<FileItem>>> = db.messageDao().observeMediaAndFiles(cid).map { rows ->
        val photos = ArrayList<MediaItem>(); val files = ArrayList<FileItem>()
        for (m in rows) when {
            m.kind == MessageKind.PHOTO -> photos += MediaItem(m.localId, m.sentMs, m.senderId, m.outgoing, MediaItem.Kind.PHOTO)
            isOriginalPhoto(m) -> photos += MediaItem(m.localId, m.sentMs, m.senderId, m.outgoing, MediaItem.Kind.ORIGINAL)
            else -> files += FileItem(m.localId, m.sentMs, m.senderId, m.outgoing)
        }
        photos to files
    }.flowOn(Dispatchers.Default)

    override fun observePhotos(cid: Long) = split(cid).map { it.first }
    override fun observeFiles(cid: Long) = split(cid).map { it.second }

    override fun observeLinks(cid: Long): Flow<List<LinkItem>> = db.messageDao().observeLinkCandidates(cid).map { rows ->
        rows.flatMap { m ->
            TextLinks.findAll(m.body).map { f ->
                LinkItem(m.localId, m.sentMs, m.senderId, m.outgoing, f.value, if (f.isUrl) TextLinks.normalizeUrl(f.value) else null,
                    f.value.takeUnless { f.isUrl }, m.body)
            }
        }
    }.flowOn(Dispatchers.Default)

    override fun observePlaces(cid: Long): Flow<List<PlaceItem>> = db.messageDao().observePlaces(cid).map { rows ->
        rows.mapNotNull { m ->
            val loc = m.systemData?.let { runCatching { Location.parseFrom(it) }.getOrNull() } ?: return@mapNotNull null
            PlaceItem(m.localId, m.sentMs, m.senderId, m.outgoing, loc.latE7, loc.lonE7, loc.livePeriodS != 0, m.messageId)
        }
    }.flowOn(Dispatchers.Default)

    /** One photo/file query (split once), plus the link and place queries. */
    override fun observeCounts(cid: Long): Flow<SharedCounts> =
        combine(split(cid), observeLinks(cid), observePlaces(cid)) { (p, f), l, pl -> SharedCounts(p.size, f.size, l.size, pl.size) }
            .distinctUntilChanged()

    override fun observeRecent(cid: Long, n: Int): Flow<List<SharedItem>> = split(cid).map { (p, f) -> (p + f).take(n) }.distinctUntilChanged()

    private fun isOriginalPhoto(m: MessageEntity) =
        m.systemData?.let { runCatching { FileShare.parseFrom(it).originalPhoto }.getOrNull() } == true
}

/** Month sections («Ноябрь 2026», capitalised standalone month name) in [items]' order (newest first). */
fun <T : SharedItem> byMonth(items: List<T>, zone: ZoneId, locale: Locale): List<MonthSection<T>> {
    val out = ArrayList<MonthSection<T>>()
    var month: YearMonth? = null
    var cur = ArrayList<T>()
    for (it in items) {
        val ym = YearMonth.from(Instant.ofEpochMilli(it.sentMs).atZone(zone))
        if (ym != month) {
            if (month != null) out += section(month, cur, locale)
            month = ym; cur = ArrayList()
        }
        cur += it
    }
    if (month != null) out += section(month, cur, locale)
    return out
}

private fun <T : SharedItem> section(m: YearMonth, items: List<T>, locale: Locale) = MonthSection(m,
    m.month.getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) } + " " + m.year, items)
