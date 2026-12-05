package app.ottermsg.core.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/** M18 F1 / D170: no Material baseline (purple) role survives in Otter's scheme. */
class ColorSchemeTest {
    /** Roles where Otter's value equals Material's default by design (pure white / black: on-colours on primary, light surfaceBright, scrim). */
    private val allowedSame = setOf("scrim", "surfaceContainerLowest", "onSecondary", "onTertiary", "onError", "surfaceBright", "error", "onPrimary")

    private fun roles(cs: ColorScheme): Map<String, Color> =
        ColorScheme::class.java.methods
            .filter { it.parameterCount == 0 && it.returnType == Long::class.javaPrimitiveType && it.name.startsWith("get") && it.name.endsWith("-0d7_KjU") }
            .associate { it.name.removePrefix("get").removeSuffix("-0d7_KjU").replaceFirstChar { c -> c.lowercase() } to Color((it.invoke(cs) as Long).toULong()) }

    @Test fun noBaselinePurpleLeft() {
        for (dark in listOf(false, true)) {
            val ours = roles(otterColorScheme(dark))
            val base = roles(if (dark) darkColorScheme() else lightColorScheme())
            assertTrue("reflection found only ${ours.size} roles", ours.size >= 40)
            // *Fixed* roles are not in the binding mapping and nothing in the app reads them; excluded on purpose
            for ((name, c) in ours) if (name !in allowedSame && !name.contains("Fixed"))
                assertTrue("dark=$dark $name is still Material baseline $c", c != base.getValue(name))
        }
    }

    private fun ratio(a: Color, b: Color): Double {
        val (x, y) = listOf(a.luminance().toDouble(), b.luminance().toDouble()).sortedDescending(); return (x + 0.05) / (y + 0.05)
    }

    @Test fun contrastPairs() {
        for (dark in listOf(false, true)) {
            val s = otterColorScheme(dark)
            val pairs = mapOf(
                "surfaceContainerLowest" to (s.surfaceContainerLowest to s.onSurface), "surfaceContainerLow" to (s.surfaceContainerLow to s.onSurface),
                "surfaceContainer" to (s.surfaceContainer to s.onSurface), "surfaceContainerHigh" to (s.surfaceContainerHigh to s.onSurface),
                "surfaceContainerHighest" to (s.surfaceContainerHighest to s.onSurface), "surfaceBright" to (s.surfaceBright to s.onSurface),
                "surfaceDim" to (s.surfaceDim to s.onSurface),
                "secondaryContainer" to (s.secondaryContainer to s.onSecondaryContainer), "tertiaryContainer" to (s.tertiaryContainer to s.onTertiaryContainer),
                "inverseSurface" to (s.inverseSurface to s.inverseOnSurface), "errorContainer" to (s.errorContainer to s.onErrorContainer),
                "secondary" to (s.secondary to s.onSecondary), "tertiary" to (s.tertiary to s.onTertiary), "error" to (s.error to s.onError),
            )
            for ((n, p) in pairs) { val r = ratio(p.first, p.second); assertTrue("dark=$dark $n = $r", r >= 4.5) }
        }
    }
}
