package app.ottermsg.feature.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.SavedStateHandle
import app.ottermsg.core.data.avatar.AvatarRules
import app.ottermsg.core.data.media.NRect
import app.ottermsg.core.data.media.PhotoEdit
import app.ottermsg.core.data.media.PhotoPrep
import app.ottermsg.core.ui.components.AvatarPhotos
import app.ottermsg.core.ui.components.LocalAvatarPhotos
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

/** D162: my profile photo — making it (85 → 75 → 65), the view model's flow, the badge sheet and removal. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class ProfilePhotoTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()
    private val dispatcher = UnconfinedTestDispatcher()
    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun jpeg(edge: Int): ByteArray {
        val b = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.GREEN) }
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
    }

    // ---- makeAvatar ----

    @Test fun makeAvatar_triesLowerQualitiesUntilItFits() {
        val asked = mutableListOf<Int>()
        val good = jpeg(640)
        val tooBig = good + ByteArray(AvatarRules.MAX_BYTES)
        val out = makeAvatar { q -> asked += q; if (q == 85) tooBig else good }
        assertArrayEquals(good, out)
        assertEquals(listOf(85, 75), asked)
    }

    @Test fun makeAvatar_nullWhenNothingFitsOrUnreadable() {
        val asked = mutableListOf<Int>()
        assertNull(makeAvatar { q -> asked += q; ByteArray(AvatarRules.MAX_BYTES + 1) })
        assertEquals(listOf(85, 75, 65), asked)
        assertNull(makeAvatar { throw PhotoPrep.Unreadable() })
        assertNull(makeAvatar { jpeg(32) })                                   // smaller than 64 px
    }

    // ---- view model ----

    @Test fun pickEditSave_deletesTheTempFile() = runTest(dispatcher) {
        val store = FakeProfileStore("Мама")
        val vm = ProfileViewModel(store, SavedStateHandle())
        val results = mutableListOf<PhotoResult>()
        backgroundScope.launch { vm.results.collect { results += it } }
        val f = tmp.newFile("p.jpg").apply { writeBytes(jpeg(800)) }
        store.picked = f
        vm.onPicked(Uri.parse("content://x/1"))
        assertEquals(f.path, vm.editing.value)
        val edit = PhotoEdit(crop = NRect(0.1f, 0f, 0.9f, 1f))
        vm.save(edit)
        assertNull(vm.editing.value)
        assertEquals(listOf(f to edit), store.setPhotoCalls)
        assertEquals(listOf(PhotoResult.Saved), results)
        assertEquals(listOf(f), store.discarded)
        assertFalse(f.exists())
        assertTrue(vm.hasPhoto.first { it })

        store.setPhotoResult = false                                           // too big at every quality
        store.picked = tmp.newFile("q.jpg")
        vm.onPicked(Uri.parse("content://x/2"))
        vm.save(PhotoEdit())
        assertEquals(PhotoResult.Failed, results.last())
        assertFalse(store.picked!!.exists())
    }

    @Test fun cameraAndCancel() = runTest(dispatcher) {
        val store = FakeProfileStore("Мама")
        val vm = ProfileViewModel(store, SavedStateHandle())
        val results = mutableListOf<PhotoResult>()
        backgroundScope.launch { vm.results.collect { results += it } }
        store.cameraFile = tmp.newFile("cam.jpg")
        vm.newCameraFile()
        vm.onCameraResult(false)                                               // nothing taken: the file goes
        assertNull(vm.editing.value)
        assertEquals(listOf(store.cameraFile), store.discarded)
        store.cameraFile = tmp.newFile("cam2.jpg").apply { writeBytes(jpeg(100)) }
        vm.newCameraFile()
        vm.onCameraResult(true)
        assertEquals(store.cameraFile.path, vm.editing.value)
        vm.cancelEdit()                                                        // «Отмена» in the editor
        assertNull(vm.editing.value)
        assertFalse(store.cameraFile.exists())
        assertTrue(results.isEmpty())
        store.picked = null
        vm.onPicked(Uri.parse("content://x/3"))                                // unreadable pick
        assertEquals(listOf(PhotoResult.Failed), results)
    }

    @Test fun removeAsksFirst() = runTest(dispatcher) {
        val store = FakeProfileStore("Мама").apply { photo.value = byteArrayOf(1) }
        val vm = ProfileViewModel(store, SavedStateHandle())
        assertTrue(vm.hasPhoto.value)
        vm.removePhoto()
        assertEquals(1, store.removed)
        assertFalse(vm.hasPhoto.value)
    }

    // ---- screen ----

    private val me = ProfileInfo(ByteArray(16) { 1 }, "anna", "Анна Петрова")

    private fun portrait(): ImageBitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply {
        val c = Canvas(this); val p = Paint(Paint.ANTI_ALIAS_FLAG)
        c.drawColor(0xFF9EC5E8.toInt())
        p.color = 0xFF5A3A22.toInt(); c.drawCircle(128f, 110f, 70f, p)
        p.color = 0xFFF1C9A5.toInt(); c.drawCircle(128f, 125f, 58f, p); c.drawOval(48f, 200f, 208f, 330f, p)
    }.asImageBitmap()

    private val photos = object : AvatarPhotos {
        val p = portrait()
        override fun small(userId: ByteArray) = if (userId.contentEquals(me.userId)) p else null
    }

    @Test fun badgeSheetWithoutPhoto_noRemove_avatarOpensTheSheet() {
        var chosen = 0; var viewed = 0
        compose.setContent { OtterTheme(ThemeMode.LIGHT) {
            ProfileScreen(me, false, {}, {}, hasPhoto = false, photo = ProfilePhotoActions(onChoose = { chosen++ }, onView = { viewed++ }))
        } }
        compose.onNodeWithTag(PROFILE_AVATAR_TAG).performClick()
        compose.onNodeWithText("Сделать фото").assertExists()
        compose.onNodeWithText("Удалить фото").assertDoesNotExist()
        compose.onNodeWithText("Выбрать фото").performClick()
        assertEquals(1, chosen); assertEquals(0, viewed)
        compose.onNodeWithText("Выбрать фото").assertDoesNotExist()           // the sheet closed
    }

    @Test fun withPhoto_avatarOpensTheViewer_removeIsConfirmed() {
        var viewed = 0; var removed = 0
        compose.setContent { OtterTheme(ThemeMode.LIGHT) {
            CompositionLocalProvider(LocalAvatarPhotos provides photos) {
                ProfileScreen(me, false, {}, {}, hasPhoto = true,
                    photo = ProfilePhotoActions(onView = { viewed++ }, onRemove = { removed++ }))
            }
        } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m16_profile_photo.png")
        compose.onNodeWithTag(PROFILE_AVATAR_TAG).performClick()
        assertEquals(1, viewed)
        compose.onNodeWithTag(PROFILE_PHOTO_BADGE_TAG).performClick()
        compose.waitUntil(3000) { compose.onAllNodesWithText("Удалить фото").fetchSemanticsNodes().isNotEmpty() }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m16_profile_sheet.png")
        compose.onNodeWithText("Удалить фото").performClick()
        compose.onNodeWithText("Удалить фото профиля?").assertExists()
        assertEquals(0, removed)
        compose.onNode(isDialog()).assertExists()
        compose.onNodeWithText("Удалить фото").performClick()                 // the dialog's confirm button
        assertEquals(1, removed)
        compose.onNodeWithText("Удалить фото профиля?").assertDoesNotExist()
    }

    @Test fun talkBackHasTheChoicesAsActions() {
        compose.setContent { OtterTheme(ThemeMode.LIGHT) { ProfileScreen(me, false, {}, {}, hasPhoto = true) } }
        val actions = compose.onNodeWithContentDescription("Фото профиля").fetchSemanticsNode()
            .config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.CustomActions)!!.map { it.label }
        assertEquals(listOf("Выбрать фото", "Сделать фото", "Удалить фото"), actions)
    }
}
