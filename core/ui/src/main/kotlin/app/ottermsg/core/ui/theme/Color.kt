package app.ottermsg.core.ui.theme

/** Guide §3 (normative). Raw ARGB longs so the palette is testable on the JVM without Compose. */
data class OtterPalette(
    val background: Long, val surface: Long, val surfaceVariant: Long, val onSurface: Long, val onSurfaceVariant: Long,
    val primary: Long, val onPrimary: Long, val outgoingContainer: Long, val onOutgoingContainer: Long,
    val outline: Long, val divider: Long, val error: Long, val errorContainer: Long, val warning: Long, val warningContainer: Long,
    // M18 F1 (D170): the remaining Material roles, so no baseline purple shows through
    val containerLowest: Long, val containerLow: Long, val container: Long, val containerHigh: Long, val containerHighest: Long,
    val surfaceBright: Long, val surfaceDim: Long, val inverseSurface: Long, val inverseOnSurface: Long, val inversePrimary: Long,
    val onError: Long,
) {
    companion object {
        val Light = OtterPalette(
            background = 0xFFFAF7F2, surface = 0xFFFFFFFF, surfaceVariant = 0xFFECEFEA, onSurface = 0xFF202724,
            onSurfaceVariant = 0xFF5D6963, primary = 0xFF006B60, onPrimary = 0xFFFFFFFF, outgoingContainer = 0xFFDCF1E3,
            onOutgoingContainer = 0xFF17382D, outline = 0xFF738079, divider = 0xFFDFE4DE, error = 0xFFB3261E,
            errorContainer = 0xFFFCEAE7, warning = 0xFF775800, warningContainer = 0xFFFFF2CC,
            containerLowest = 0xFFFFFFFF, containerLow = 0xFFF7F8F5, container = 0xFFF2F4F0, containerHigh = 0xFFEDF0EB,
            containerHighest = 0xFFE7EBE6, surfaceBright = 0xFFFFFFFF, surfaceDim = 0xFFE3E7E2, inverseSurface = 0xFF2E3532,
            inverseOnSurface = 0xFFF0F4F1, inversePrimary = 0xFF83D5C4, onError = 0xFFFFFFFF,
        )
        val Dark = OtterPalette(
            background = 0xFF151B19, surface = 0xFF202925, surfaceVariant = 0xFF2A3530, onSurface = 0xFFF0F4F1,
            onSurfaceVariant = 0xFFB8C5BD, primary = 0xFF83D5C4, onPrimary = 0xFF00382F, outgoingContainer = 0xFF25463A,
            onOutgoingContainer = 0xFFE0F4E7, outline = 0xFF89988F, divider = 0xFF39463F, error = 0xFFFFB4AB,
            errorContainer = 0xFF4B2522, warning = 0xFFE7C86B, warningContainer = 0xFF40371C,
            containerLowest = 0xFF111715, containerLow = 0xFF1B2320, container = 0xFF202925, containerHigh = 0xFF26302B,
            containerHighest = 0xFF2A3530, surfaceBright = 0xFF303B36, surfaceDim = 0xFF151B19, inverseSurface = 0xFFE3E9E5,
            inverseOnSurface = 0xFF202724, inversePrimary = 0xFF006B60, onError = 0xFF690005,
        )
    }
}

/** Opacity of the black backdrop under white text and ticks on photos: white stays ≥ 4.5 : 1 even over a white photo (owner 2026-11-18). */
const val PHOTO_SCRIM_ALPHA = 0.6f
