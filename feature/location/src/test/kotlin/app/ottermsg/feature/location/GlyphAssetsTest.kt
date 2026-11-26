package app.ottermsg.feature.location

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.log.Logger
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog
import java.io.File

/** Bundled assets as MapLibre will see them through the bridge (D144), and MapLibre's silenced log. */
@RunWith(RobolectricTestRunner::class)
class GlyphAssetsTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val dir = File("src/main/assets/map")

    @Test fun everyBundledRangeIsServedFromAssets() {
        val read = MapInit.assetGlyphs(ctx.assets)
        for (font in TileBridge.GLYPH_FONTS) for (r in listOf("0-255", "256-511", "1024-1279", "8192-8447", "8448-8703")) {
            assertArrayEquals("$font $r", File(dir, "glyphs/$font/$r.pbf").readBytes(), read(font, r))
        }
        assertNull(read("Noto Sans Regular", "19968-20223"))
    }

    @Test fun styleNamesOnlyTheBridgeHostAndBundledFonts() {
        val text = File(dir, "style.json").readText()
        assertEquals(setOf("https://${TileBridge.HOST}"), Regex("""https?://[^/"]+""").findAll(text).map { it.value }.toSet())
        val style = JSONObject(text)
        assertEquals("https://${TileBridge.HOST}/glyphs/{fontstack}/{range}.pbf", style.getString("glyphs"))
        val fonts = Regex(""""(Noto Sans [A-Za-z]+)"""").findAll(text).map { it.groupValues[1] }.toSet()
        assertTrue(fonts.isNotEmpty() && TileBridge.GLYPH_FONTS.containsAll(fonts))
        val total = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        assertTrue("assets $total bytes", total < 3_000_000)
    }

    @Test fun mapLibreLogsNothing() {
        ShadowLog.clear()
        Logger.w("Mbgl-x", "probe before") // MapLibre's default logger writes to logcat
        assertTrue(ShadowLog.getLogs().any { it.msg == "probe before" })
        MapInit.quietLogs()
        ShadowLog.clear()
        Logger.e("Mbgl-HttpRequest", "Failed to load tile 14/9904/5122")
        Logger.log(Logger.ERROR, "Mbgl", "Failed to load glyph range 8704-8959")
        assertEquals(emptyList<Any>(), ShadowLog.getLogs())
    }
}
