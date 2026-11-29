package app.ottermsg.core.data.media

/** D147: true when a received thumbnail decodes as an image within the FileShareCheck limits (phone: BitmapFactory). */
fun interface ThumbDecoder { fun decodes(jpeg: ByteArray): Boolean }
