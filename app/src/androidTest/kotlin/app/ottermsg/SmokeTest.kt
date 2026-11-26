package app.ottermsg

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.ottermsg.core.ui.components.ILLUSTRATION_TAG
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import app.ottermsg.feature.onboarding.R as OnboardingR

/**
 * Runs the real app on a device/emulator (what Robolectric missed in M2: a missing permission crashed the app at start).
 * Needs a fresh install: `adb uninstall app.ottermsg` first (see docs/09 "M3 notes").
 */
@RunWith(AndroidJUnit4::class)
class SmokeTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun freshInstallShowsWelcome() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        compose.waitUntil(10_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasText(ctx.getString(OnboardingR.string.onb_welcome_join))).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(ctx.getString(OnboardingR.string.onb_welcome_title)).assertExists()
        compose.onNodeWithText(ctx.getString(OnboardingR.string.onb_welcome_restore)).assertExists() // M6: restore entry
        compose.onNodeWithTag(ILLUSTRATION_TAG).assertExists()
    }

    @Test fun networkPermissionsGrantedAtInstall() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        for (p in listOf(Manifest.permission.INTERNET, Manifest.permission.ACCESS_NETWORK_STATE)) {
            assertEquals(p, PackageManager.PERMISSION_GRANTED, ctx.packageManager.checkPermission(p, ctx.packageName))
        }
    }

    /** M4: the camera FileProvider from feature:conversation is merged and serves cacheDir/camera; CAMERA is declared. */
    @Test fun cameraFileProviderAndPermissionDeclared() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val f = java.io.File(java.io.File(ctx.cacheDir, "camera").apply { mkdirs() }, "smoke.jpg").apply { writeText("x") }
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".photos", f)
        assertEquals("content", uri.scheme)
        val requested = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assert(Manifest.permission.CAMERA in requested)
        f.delete()
    }

    /** M10: the call service may hold the camera; FOREGROUND_SERVICE_CAMERA is declared (Android 14). */
    @Test fun callServiceMayUseTheCamera() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val s = ctx.packageManager.getServiceInfo(android.content.ComponentName(ctx, "app.ottermsg.calls.CallService"), 0)
        assert(s.foregroundServiceType and android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA != 0)
        val requested = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assert("android.permission.FOREGROUND_SERVICE_CAMERA" in requested)
    }
}
