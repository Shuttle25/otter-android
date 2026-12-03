package app.ottermsg

import android.app.Application
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D168: Argon2 profile 2 needs 128 MiB in one array; the merged manifest asks for the large heap so the derivation
 * fits on phones with a small default heap. Guards against the flag being dropped silently.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class) // plain Application: OtterApp would open the real (SQLCipher) graph
class LargeHeapTest {
    @Test fun mergedManifestAsksForLargeHeap() {
        val info = ApplicationProvider.getApplicationContext<Application>().applicationInfo
        assertTrue("android:largeHeap missing from the merged manifest", info.flags and ApplicationInfo.FLAG_LARGE_HEAP != 0)
    }
}
