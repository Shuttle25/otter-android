package app.ottermsg.feature.groups

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import app.ottermsg.core.database.entity.ContactEntity
import app.ottermsg.core.database.entity.GroupEntity
import app.ottermsg.core.database.entity.GroupMemberEntity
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

/** D162: group members show their profile photos (fake [AvatarPhotos]); the family group keeps its otter picture. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class GroupMemberPhotosTest {
    @get:Rule val compose = createComposeRule()

    private fun id(n: Int) = ByteArray(16) { n.toByte() }
    private val me = id(1); private val boris = id(2); private val vera = id(3); private val gid = id(9)

    private fun portrait(bg: Int, skin: Int, hair: Int): ImageBitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply {
        val c = Canvas(this); val p = Paint(Paint.ANTI_ALIAS_FLAG)
        c.drawColor(bg)
        p.color = hair; c.drawCircle(128f, 110f, 70f, p)
        p.color = skin; c.drawCircle(128f, 125f, 58f, p); c.drawOval(48f, 200f, 208f, 330f, p)
    }.asImageBitmap()

    private val photos = object : AvatarPhotos {
        val map = mapOf(
            me.toList() to portrait(0xFF9EC5E8.toInt(), 0xFFF1C9A5.toInt(), 0xFF5A3A22.toInt()),
            vera.toList() to portrait(0xFFE8C59E.toInt(), 0xFFD9A47C.toInt(), 0xFF222222.toInt()),
        )
        /** Rows clear their children's semantics, so the test sees the photo lookups instead of the image nodes. */
        val drawn = mutableSetOf<List<Byte>>()
        override fun small(userId: ByteArray) = map[userId.toList()]?.also { drawn += userId.toList() }
    }

    private val ui = groupInfoUi(GroupEntity(gid, "Семья", true, 3, byteArrayOf(), null, true, me),
        listOf(GroupMemberEntity(gid, me, true), GroupMemberEntity(gid, boris, false), GroupMemberEntity(gid, vera, false)),
        listOf(ContactEntity(boris, "boris", "Борис", ByteArray(32), ByteArray(33), false, false, false, 1),
            ContactEntity(vera, "vera", "Вера", ByteArray(32), ByteArray(33), false, false, false, 1)), me, "Вы", "Анна")

    @Test fun groupMembers() {
        compose.setContent {
            OtterTheme(ThemeMode.LIGHT) {
                CompositionLocalProvider(LocalAvatarPhotos provides photos) { GroupInfoScreen(ui, false, {}, {}, GroupActions()) }
            }
        }
        compose.runOnIdle { assertEquals(photos.map.keys, photos.drawn.toSet()) }          // me and Вера; the family avatar and Борис not
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m16_group_members.png")
    }
}
