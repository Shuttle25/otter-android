package app.ottermsg.core.data.media

import java.io.InputStream

/** DSK1: a file the user picked to send. Phone: a content Uri; desktop: a path. */
interface PickedFile {
    /** Display name and size in bytes; size -1 when unknown (the engine then measures while copying, as before). */
    fun nameAndSize(): Pair<String, Long>
    /** Opens the content, or null when it can't be read. */
    fun open(): InputStream?
}
