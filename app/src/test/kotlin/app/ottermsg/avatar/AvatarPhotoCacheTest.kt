package app.ottermsg.avatar

import android.app.Application
import android.graphics.Bitmap
import app.ottermsg.core.database.entity.AvatarEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

/** D162: the decoded-photo cache behind LocalAvatarPhotos. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class AvatarPhotoCacheTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val scope = CoroutineScope(dispatcher)
    private val rows = MutableStateFlow<List<AvatarEntity>>(emptyList())
    private val cache = AvatarPhotoCache(rows, scope, dispatcher, dispatcher)

    private val anna = ByteArray(16) { 1 }
    private val boris = ByteArray(16) { 2 }

    @After fun tearDown() = scope.cancel()

    private fun jpeg(edge: Int, color: Int = android.graphics.Color.RED): ByteArray {
        val b = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }

    @Test fun decodesAtMost256AndDropsRemoved() {
        rows.value = listOf(AvatarEntity(anna, 1, jpeg(640), 1), AvatarEntity(boris, 1, jpeg(128), 1))
        val a = cache.small(anna)!!
        assertEquals(256, a.width); assertEquals(256, a.height)
        assertEquals(128, cache.small(boris)!!.width)                 // never upscaled
        assertNotNull(cache.bitmap(anna))
        rows.value = listOf(AvatarEntity(boris, 1, jpeg(128), 1))     // Anna removed (tombstones are not in the flow)
        assertNull(cache.small(anna))
        assertNotNull(cache.small(boris))
    }

    @Test fun decodesOncePerVersion() {
        rows.value = listOf(AvatarEntity(anna, 1, jpeg(200), 1))
        val first = cache.small(anna)
        rows.value = listOf(AvatarEntity(anna, 1, jpeg(200), 2), AvatarEntity(boris, 1, jpeg(100), 2))   // same version: kept
        assertSame(first, cache.small(anna))
        rows.value = listOf(AvatarEntity(anna, 2, jpeg(200, android.graphics.Color.BLUE), 3))              // new version: decoded again
        assertNotSame(first, cache.small(anna))
    }

    @Test fun undecodableIsLeftOut() {
        rows.value = listOf(AvatarEntity(anna, 1, byteArrayOf(-1, -40, -1, 0, 1, 2, 3), 1), AvatarEntity(boris, 1, null, 1))
        assertNull(cache.small(anna))
        assertNull(cache.small(boris))
    }
}
