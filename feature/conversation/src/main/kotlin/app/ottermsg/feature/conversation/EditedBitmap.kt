package app.ottermsg.feature.conversation

import android.graphics.Bitmap
import android.graphics.Matrix
import app.ottermsg.core.data.media.PhotoEdit
import kotlin.math.roundToInt

/** The oriented preview bitmap turned and mirrored as the edit says (D159); the crop is applied by [cropped]. */
fun Bitmap.turned(edit: PhotoEdit): Bitmap {
    if (edit.rotation % 4 == 0 && !edit.flipH) return this
    val m = Matrix().apply { postRotate(-90f * edit.rotation); if (edit.flipH) postScale(-1f, 1f) }
    return Bitmap.createBitmap(this, 0, 0, width, height, m, true)
}

/** The whole edit applied to a preview bitmap, for the preview screen. */
fun Bitmap.edited(edit: PhotoEdit): Bitmap {
    val t = turned(edit)
    val c = edit.crop
    val l = (c.left * t.width).roundToInt().coerceIn(0, t.width - 1); val tp = (c.top * t.height).roundToInt().coerceIn(0, t.height - 1)
    val w = (c.width * t.width).roundToInt().coerceIn(1, t.width - l); val h = (c.height * t.height).roundToInt().coerceIn(1, t.height - tp)
    return Bitmap.createBitmap(t, l, tp, w, h)
}
