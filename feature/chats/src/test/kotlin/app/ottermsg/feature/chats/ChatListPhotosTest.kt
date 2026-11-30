package app.ottermsg.feature.chats

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import app.ottermsg.core.ui.components.AvatarPhotos
import app.ottermsg.core.ui.components.LocalAvatarPhotos
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** D162: the chat list draws people's profile photos (fake [AvatarPhotos]); groups and people without one keep initials. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class ChatListPhotosTest {
    @get:Rule val compose = createComposeRule()

    private fun id(n: Int) = ByteArray(16) { n.toByte() }

    private fun portrait(bg: Int, skin: Int, hair: Int): ImageBitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply {
        val c = Canvas(this); val p = Paint(Paint.ANTI_ALIAS_FLAG)
        c.drawColor(bg)
        p.color = hair; c.drawCircle(128f, 110f, 70f, p)
        p.color = skin; c.drawCircle(128f, 125f, 58f, p); c.drawOval(48f, 200f, 208f, 330f, p)
    }.asImageBitmap()

    private val photos = object : AvatarPhotos {
        val map = mapOf(
            id(1).toList() to portrait(0xFF9EC5E8.toInt(), 0xFFF1C9A5.toInt(), 0xFF5A3A22.toInt()),
            id(3).toList() to portrait(0xFFE8C59E.toInt(), 0xFFD9A47C.toInt(), 0xFF222222.toInt()),
        )
        /** Rows clear their children's semantics, so the test sees the photo lookups instead of the image nodes. */
        val drawn = mutableSetOf<List<Byte>>()
        override fun small(userId: ByteArray) = map[userId.toList()]?.also { drawn += userId.toList() }
    }

    private fun row(n: Int, title: String, preview: String, unread: Int = 0, group: Boolean = false, family: Boolean = false) =
        ChatRow(n.toLong(), title, id(n), preview = preview, previewIsSystem = false, outgoing = false, status = null,
            time = "12:0$n", unread = unread, isGroup = group, family = family)

    @Test fun chatListPhotos() {
        compose.setContent {
            OtterTheme(ThemeMode.LIGHT) {
                CompositionLocalProvider(LocalAvatarPhotos provides photos,
                    LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
                    Column(Modifier.background(MaterialTheme.colorScheme.background)) {
                        ChatRowItem(row(1, "Анна", "Фото с дачи", unread = 2), ByteArray(0), Names.Empty) {}
                        ChatRowItem(row(2, "Борис", "До встречи"), ByteArray(0), Names.Empty) {}
                        ChatRowItem(row(3, "Вера", "Позвони, когда сможешь"), ByteArray(0), Names.Empty) {}
                        ChatRowItem(row(4, "Семья", "Мама: ужин в семь", group = true, family = true), ByteArray(0), Names.Empty) {}
                        ChatRowItem(row(5, "Друзья", "Кто идёт?", group = true), ByteArray(0), Names.Empty) {}
                    }
                }
            }
        }
        compose.runOnIdle { assertEquals(photos.map.keys, photos.drawn.toSet()) }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m16_chatlist_photos.png")
    }
}
