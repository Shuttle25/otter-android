package app.ottermsg.core.data.media

/** DSK1: MIME type from a file name's extension; unknown → application/octet-stream (phone: MimeTypeMap). */
fun interface MimeTypes { fun forName(name: String): String }
