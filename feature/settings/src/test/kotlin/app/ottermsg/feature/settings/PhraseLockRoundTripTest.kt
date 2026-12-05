package app.ottermsg.feature.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.ottermsg.core.data.security.PinResult
import app.ottermsg.core.ui.theme.OtterTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** M18 Task 5 (F9, Review Focus 4): the phrase screen offers the Otter lock, and notices when it comes back with it on. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru")
class PhraseLockRoundTripTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val needLock = "Сначала включите блокировку экрана телефона или блокировку Otter"

    @Test fun phraseNeedsLockOffersLock() {
        var opened = 0
        compose.setContent { OtterTheme {
            RecoveryPhraseContent(null, canAuthenticate = false, pinPad = false, check = { PinResult.Ok }, onPinOk = {}, onAuthenticate = {},
                onOpenLock = { opened++ })
        } }
        compose.onNodeWithText(needLock).assertExists()
        compose.onNodeWithText("Включить блокировку Otter").performClick()
        assertEquals(1, opened)
    }

    @Test fun phraseRereadsLockStateOnResume() {
        val lockOn = MutableStateFlow(false)
        val vm = RecoveryPhraseViewModel({ ByteArray(32) }, lockOn) { PinResult.Ok }
        compose.setContent { OtterTheme { RecoveryPhraseRoute(onBack = {}, onOpenLock = {}, vm = vm) } }
        compose.onNodeWithText(needLock).assertExists()
        // the member turns the lock on in its screen and comes back
        lockOn.value = true
        compose.waitForIdle()
        compose.onNodeWithText(needLock).assertDoesNotExist()
        compose.onNodeWithText("Включить блокировку Otter").assertDoesNotExist()
        // the existing gate: the app-lock PIN (the phone has no screen lock in this test)
        compose.onNodeWithText("OK").assertExists()
    }
}
