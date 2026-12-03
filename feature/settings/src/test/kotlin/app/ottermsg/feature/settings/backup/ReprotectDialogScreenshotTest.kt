package app.ottermsg.feature.settings.backup

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import app.ottermsg.core.data.backup.BackupManager
import app.ottermsg.core.data.backup.BackupState
import app.ottermsg.core.network.ConnectionState
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import app.ottermsg.feature.settings.BackupControl
import app.ottermsg.feature.settings.R
import app.ottermsg.feature.settings.SettingsScreen
import app.ottermsg.feature.settings.SettingsUi
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private class FakeReprotect : BackupControl {
    override val state = MutableStateFlow<BackupState>(BackupState.On(1000, false, 0))
    override val online = MutableStateFlow(false)
    override val needsReprotect = MutableStateFlow(true)
    var result = BackupManager.OK
    val passwords = mutableListOf<String>()
    override suspend fun setPassword(password: String) = BackupManager.OK
    override suspend fun runNow() = BackupManager.OK
    override suspend fun reprotect(password: String): Int {
        passwords += password
        if (result == BackupManager.OK) needsReprotect.value = false
        return result
    }
}

/**
 * D168 «Обновите защиту копии»: the dialog at 360/411 dp, font 1.0/1.3 (Roborazzi, PNGs under build/) and the row dot
 * in Settings.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h640dp-xxhdpi")
class ReprotectDialogScreenshotTest {
    @get:Rule val compose = createComposeRule()

    /** The card as the dialog lays it out: 24 dp from the screen edges (platform dialog width), 280–560 dp wide. */
    private fun shot(name: String, ui: ReprotectViewModel.Ui, mode: ThemeMode = ThemeMode.LIGHT) {
        compose.setContent {
            OtterTheme(mode) {
                Surface(color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f)) {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        ReprotectCard(ui, {}, {}, {}, Modifier.widthIn(min = 280.dp, max = 560.dp).testTag("card"))
                    }
                }
            }
        }
        compose.onNodeWithText("Обновите защиту копии").assertIsDisplayed()
        compose.onNodeWithText("Введите пароль резервной копии ещё раз — копия будет защищена надёжнее.").assertIsDisplayed()
        compose.onNodeWithText("Позже").assertIsDisplayed()
        if (ui.pw.isEmpty()) compose.onNodeWithText("Обновить").assertIsNotEnabled()
        else compose.onNodeWithText("Обновить").assertIsEnabled()
        ui.error?.let { compose.onNodeWithText(if (it == R.string.reprotect_wrong) "Неверный пароль" else "Недостаточно памяти для защиты копии", substring = true).assertIsDisplayed() }
        // both buttons stay inside the card at every width and font size
        val card = compose.onNodeWithTag("card").getBoundsInRoot()
        for (b in listOf("Позже", "Обновить")) {
            val r = compose.onNode(hasText(b).and(hasClickAction())).getBoundsInRoot()
            assertTrue("$b inside the card", r.right <= card.right && r.left >= card.left)
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    private val empty = ReprotectViewModel.Ui(open = true)
    private val wrong = ReprotectViewModel.Ui(open = true, pw = "ёжик туман лошадь", error = R.string.reprotect_wrong)

    @Test fun w360Font10() = shot("reprotect_360_f10", empty)
    @Config(qualifiers = "ru-w360dp-h640dp-xxhdpi", fontScale = 1.3f)
    @Test fun w360Font13() = shot("reprotect_360_f13_wrong", wrong)
    @Config(qualifiers = "ru-w411dp-h800dp-xxhdpi")
    @Test fun w411Font10() = shot("reprotect_411_f10_wrong", wrong)
    @Config(qualifiers = "ru-w411dp-h800dp-xxhdpi", fontScale = 1.3f)
    @Test fun w411Font13() = shot("reprotect_411_f13", empty)
    @Test fun dark() = shot("reprotect_360_f10_dark_memory", wrong.copy(error = R.string.reprotect_memory), ThemeMode.DARK)

    @Test fun rowDotOnlyWhileNeeded() {
        var needed by mutableStateOfBool(true)
        compose.setContent { OtterTheme { SettingsScreen(SettingsUi(connection = ConnectionState.Connecting, backupNeedsUpdate = needed)) } }
        compose.onNodeWithContentDescription("Нужно обновить защиту копии").assertExists()
        needed = false
        compose.onNodeWithContentDescription("Нужно обновить защиту копии").assertDoesNotExist()
    }
}

/** D168: the view model behind the dialog (plain JVM coroutines; no Compose here). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru")
class ReprotectViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun promptOnceWhileNeededAndOnline() = runTest(dispatcher) {
        val fake = FakeReprotect()
        var shown = 0L
        val vm = ReprotectViewModel(fake, { shown }, { shown = 42 })
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.promptOnce() }
        advanceUntilIdle()
        assertFalse("offline: not yet", vm.ui.value.open)
        fake.online.value = true; advanceUntilIdle()
        assertTrue(vm.ui.value.open)
        assertEquals("marked only once the dialog is on screen", 0L, shown)
        vm.onShown(); advanceUntilIdle()
        assertEquals(42L, shown)
        shown = 7; vm.onShown(); advanceUntilIdle()
        assertEquals("marked once", 7L, shown)
        shown = 42
        vm.later(); advanceUntilIdle()
        assertFalse(vm.ui.value.open)
        // the next app start: already asked once — the Settings row keeps the dot and the action
        val next = ReprotectViewModel(fake, { shown }, { shown = 99 })
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { next.promptOnce() }
        advanceUntilIdle()
        assertFalse(next.ui.value.open); assertEquals(42L, shown)
        // not needed: never shown
        val done = FakeReprotect().apply { online.value = true; needsReprotect.value = false }
        val vm3 = ReprotectViewModel(done, { 0L }, { error("must not be marked") })
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm3.promptOnce() }
        advanceUntilIdle()
        assertFalse(vm3.ui.value.open)
        // opened from the backup screen (not the app-start prompt): does not count as the prompt
        val fromRow = ReprotectViewModel(FakeReprotect(), { 0L }, { error("must not be marked") })
        fromRow.open(); fromRow.onShown(); advanceUntilIdle()
        assertTrue(fromRow.ui.value.open)
    }

    @Test fun wrongPasswordKeepsDialogOkCloses() = runTest(dispatcher) {
        val fake = FakeReprotect()
        val vm = ReprotectViewModel(fake, { 0L }, {})
        vm.open(); vm.onPw("ёжик туман лошадь")
        fake.result = BackupManager.ERR_WRONG_PASSWORD
        vm.submit(); advanceUntilIdle()
        assertTrue(vm.ui.value.open); assertEquals(R.string.reprotect_wrong, vm.ui.value.error)
        fake.result = BackupManager.ERR_OFFLINE
        vm.submit(); advanceUntilIdle()
        assertTrue(vm.ui.value.open); assertEquals(R.string.reprotect_offline, vm.ui.value.error)
        fake.result = BackupManager.ERR_MEMORY // OutOfMemoryError in the derivation: the error state, the dialog stays
        vm.submit(); advanceUntilIdle()
        assertTrue(vm.ui.value.open); assertEquals(R.string.reprotect_memory, vm.ui.value.error)
        assertEquals(R.string.reprotect_memory, app.ottermsg.feature.settings.BackupViewModel.messageFor(BackupManager.ERR_MEMORY))
        fake.result = BackupManager.OK
        vm.onPw("корова лодка зима семь"); assertNull(vm.ui.value.error)
        vm.submit(); advanceUntilIdle()
        assertFalse(vm.ui.value.open)
        assertEquals(listOf("ёжик туман лошадь", "ёжик туман лошадь", "ёжик туман лошадь", "корова лодка зима семь"), fake.passwords)
    }
}

private fun mutableStateOfBool(v: Boolean) = androidx.compose.runtime.mutableStateOf(v)
