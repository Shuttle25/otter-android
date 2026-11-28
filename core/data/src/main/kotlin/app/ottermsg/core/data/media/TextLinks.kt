package app.ottermsg.core.data.media

/** `@name` or `@name#1a2b3c4d` not preceded by a letter, digit, `_` or `@` (so e-mail addresses are skipped). */
val usernameRegex = Regex("""(?<![\p{L}\p{N}_@])@[A-Za-z0-9_]{3,32}(?:#[0-9a-fA-F]{8})?(?![\p{L}\p{N}_])""")

/** D149: links of a message text: `http(s)://` URLs (no other schemes) and `@username` mentions. */
object TextLinks {
    val url = Regex("""\bhttps?://[^\s<>"«»]+""", RegexOption.IGNORE_CASE)

    /** One link as written; [isUrl] false = a mention. */
    data class Found(val value: String, val start: Int, val isUrl: Boolean)

    /** Every link in text order; a URL's trailing `.,)!?;:` is not part of it; a mention inside a URL is not a mention. */
    fun findAll(text: String): List<Found> {
        val urls = url.findAll(text).map { m ->
            Found(m.value.trimEnd('.', ',', ')', '!', '?', ';', ':'), m.range.first, true) to m.range
        }.filter { it.first.value.length > it.first.value.indexOf("://") + 3 }.toList()
        val names = usernameRegex.findAll(text).filter { n -> urls.none { n.range.first in it.second } }
            .map { Found(it.value, it.range.first, false) }
        return (urls.map { it.first } + names).sortedBy { it.start }
    }

    fun find(text: String): List<String> = findAll(text).map { it.value }
}
