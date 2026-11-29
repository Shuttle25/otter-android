package app.ottermsg.core.data.media

enum class FileKind { DOCUMENT, PDF, TABLE, ARCHIVE, AUDIO, VIDEO, APP, IMAGE, OTHER }

/** D147: everything the UI shows or decides about a received file comes from its sanitized name, never its mime. */
object FileNames {
    private val REMOVE = Regex("[\\u0000-\\u001F\\u007F-\\u009F/\\\\:\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]")
    private val RISKY = setOf("apk", "apks", "xapk", "exe", "msi", "bat", "cmd", "sh", "js", "jar", "vbs", "scr", "com", "ps1", "reg")
    private val KINDS = mapOf(
        FileKind.PDF to setOf("pdf"),
        FileKind.DOCUMENT to setOf("doc", "docx", "odt", "rtf", "txt", "md", "pages", "epub", "fb2"),
        FileKind.TABLE to setOf("xls", "xlsx", "ods", "csv", "numbers"),
        FileKind.ARCHIVE to setOf("zip", "rar", "7z", "tar", "gz", "xz", "bz2"),
        FileKind.AUDIO to setOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac", "amr"),
        FileKind.VIDEO to setOf("mp4", "m4v", "mov", "mkv", "webm", "3gp", "avi"),
        FileKind.APP to setOf("apk", "apks", "xapk", "exe", "msi"),
        FileKind.IMAGE to setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "dng", "bmp"),
    )

    private fun invisible(c: Char): Boolean = when (Character.getType(c).toByte()) {
        Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> true
        else -> false
    }

    fun sanitize(raw: String): String {
        var s = REMOVE.replace(raw, "").filterNot { invisible(it) }
            .trimStart { it == '.' || it.isWhitespace() }.trimEnd { it == '.' || it.isWhitespace() }
        if (s.length > FileLimits.MAX_NAME) {
            val ext = s.substringAfterLast('.', "").let { if (it.isEmpty() || it.length > 10) "" else ".$it" }
            var cut = FileLimits.MAX_NAME - ext.length
            if (s[cut - 1].isHighSurrogate()) cut--
            s = s.take(cut).trimEnd('.', ' ') + ext
        }
        return s.ifBlank { "файл" }
    }

    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase()
    fun kind(name: String): FileKind = extension(name).let { e -> KINDS.entries.firstOrNull { e in it.value }?.key ?: FileKind.OTHER }
    fun risky(name: String): Boolean = extension(name) in RISKY

    /** For «Открыть в…»: from the extension; unknown → octet-stream. */
    fun mimeFor(name: String): String =
        android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension(name)) ?: "application/octet-stream"

    /** D147: the text older apps show for a file (DataMessage.text, and a FILE message's body in a backup). */
    fun fallbackText(name: String, size: Long, caption: String): String =
        "📎 Файл: $name (${humanSize(size)}) — обновите Otter, чтобы открыть" + if (caption.isBlank()) "" else "\n${caption.trim()}"

    /** «2,9 КБ», «2,3 МБ», «1 ГБ»: 1024 base, one decimal under 10 (dropped when ,0), comma separator. */
    fun humanSize(bytes: Long): String {
        val units = arrayOf("Б", "КБ", "МБ", "ГБ")
        var v = bytes.toDouble()
        var u = 0
        // rounded first, so 1023,96 КБ becomes «1 МБ», not «1024 КБ»
        fun shown(x: Double): Double = if (x < 10) Math.round(x * 10) / 10.0 else Math.round(x).toDouble()
        while (u < units.size - 1 && shown(v) >= 1024) { v /= 1024; u++ }
        val tenths = Math.round(v * 10)
        val text = if (u > 0 && tenths < 100 && tenths % 10 != 0L) "${tenths / 10},${tenths % 10}"
            else if (tenths < 100) (tenths / 10).toString() else Math.round(v).toString()
        return "$text ${units[u]}"
    }
}
