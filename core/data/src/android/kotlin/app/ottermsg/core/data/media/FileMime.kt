package app.ottermsg.core.data.media

/** DSK1: the phone's [MimeTypes] (moved verbatim from FileNames.mimeFor). */
object AndroidMimeTypes : MimeTypes {
    override fun forName(name: String): String =
        android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(FileNames.extension(name)) ?: "application/octet-stream"
}

/** For «Открыть в…»: from the extension; unknown → octet-stream. The phone's screens keep calling it as before. */
fun FileNames.mimeFor(name: String): String = AndroidMimeTypes.forName(name)
