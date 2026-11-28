package app.ottermsg.core.data.media

/** `@name` or `@name#1a2b3c4d` not preceded by a letter, digit, `_` or `@` (so e-mail addresses are skipped). */
val usernameRegex = Regex("""(?<![\p{L}\p{N}_@])@[A-Za-z0-9_]{3,32}(?:#[0-9a-fA-F]{8})?(?![\p{L}\p{N}_])""")

/** D149: links of a message text: `http(s)://` URLs (no other schemes) and `@username` mentions. */
object TextLinks {
    val url = Regex("""\bhttps?://[^\s<>"«»]+""", RegexOption.IGNORE_CASE)

    /** One link as written; [isUrl] false = a mention. */
    data class Found(val value: String, val start: Int, val isUrl: Boolean) {
        val range get() = start until start + value.length
    }

    /**
     * Every link in text order; a URL's trailing `.,!?;:` is not part of it, nor a `)` it didn't open
     * (`…/Foo_(bar)` keeps its own); a mention inside a URL is not a mention.
     */
    fun findAll(text: String): List<Found> {
        val urls = url.findAll(text).map { m -> Found(trimTail(m.value), m.range.first, true) }
            .filter { it.value.length > it.value.indexOf("://") + 3 }.toList()
        val names = usernameRegex.findAll(text).filter { n -> urls.none { n.range.first in it.range } }
            .map { Found(it.value, it.range.first, false) }
        return (urls + names).sortedBy { it.start }
    }

    private fun trimTail(v: String): String {
        var s = v
        while (s.isNotEmpty()) {
            val c = s.last()
            s = when {
                c in ".,!?;:" -> s.dropLast(1)
                c == ')' && s.count { it == ')' } > s.count { it == '(' } -> s.dropLast(1)
                else -> return s
            }
        }
        return s
    }

    /** [value] with its scheme in lower case, for opening (`HTTPS://Example.org` → `https://Example.org`). */
    fun normalizeUrl(value: String): String {
        val i = value.indexOf("://")
        return if (i < 0) value else value.substring(0, i).lowercase() + value.substring(i)
    }

    fun find(text: String): List<String> = findAll(text).map { it.value }
}
