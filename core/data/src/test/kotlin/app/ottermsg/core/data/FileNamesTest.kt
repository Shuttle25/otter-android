package app.ottermsg.core.data

import app.ottermsg.core.data.media.FileKind
import app.ottermsg.core.data.media.FileNames
import app.ottermsg.core.data.media.mimeFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FileNamesTest {
    @Test fun humanSizes() {
        assertEquals("0 Б", FileNames.humanSize(0))
        assertEquals("900 Б", FileNames.humanSize(900))
        assertEquals("2,9 КБ", FileNames.humanSize(3000))
        assertEquals("2,3 МБ", FileNames.humanSize(2_400_000))
        assertEquals("15 МБ", FileNames.humanSize(15L shl 20))
        assertEquals("1 ГБ", FileNames.humanSize(1_073_741_824))
        assertEquals("1 МБ", FileNames.humanSize(1_048_575))
        assertEquals("1023 Б", FileNames.humanSize(1023))
        assertEquals("10 КБ", FileNames.humanSize(10_200))
    }
    @Test fun pathTraversalRemoved() = assertEquals("x", FileNames.sanitize("../../x"))
    @Test fun backslashAndColonRemoved() = assertEquals("abc.txt", FileNames.sanitize("a\\b:c.txt"))
    @Test fun bidiOverrideRemoved() {
        val raw = "счёт\u202Efdp.exe"
        assertTrue(raw.contains('\u202E'))
        assertEquals("счётfdp.exe", FileNames.sanitize(raw))
    }
    @Test fun isolatesAndZeroWidthRemoved() =
        assertEquals("abc", FileNames.sanitize("\u2066a\u2069\u200Bb\u200F\uFEFFc"))
    @Test fun controlsOnlyBecomesDefault() = assertEquals("файл", FileNames.sanitize("\u0000\u0001"))
    @Test fun c1ControlsRemoved() = assertEquals("ab", FileNames.sanitize("a\u0085b\u007F"))
    @Test fun leadingDotsRemoved() = assertEquals("a.pdf", FileNames.sanitize("...a.pdf"))
    @Test fun emptyBecomesDefault() = assertEquals("файл", FileNames.sanitize(""))
    @Test fun longNameKeepsExtension() {
        FileNames.sanitize("я".repeat(500) + ".docx").let { assertEquals(120, it.length); assertTrue(it.endsWith(".docx")) }
    }
    @Test fun longNameWithoutExtensionCut() = assertEquals(120, FileNames.sanitize("я".repeat(500)).length)
    @Test fun kinds() {
        assertEquals(FileKind.APP, FileNames.kind("Setup.APK"))
        assertEquals(FileKind.PDF, FileNames.kind("отчёт.pdf"))
        assertEquals(FileKind.DOCUMENT, FileNames.kind("a.docx"))
        assertEquals(FileKind.TABLE, FileNames.kind("a.xlsx"))
        assertEquals(FileKind.ARCHIVE, FileNames.kind("a.zip"))
        assertEquals(FileKind.AUDIO, FileNames.kind("a.mp3"))
        assertEquals(FileKind.VIDEO, FileNames.kind("a.mp4"))
        assertEquals(FileKind.IMAGE, FileNames.kind("a.heic"))
        assertEquals(FileKind.OTHER, FileNames.kind("a.unknownext"))
        assertEquals(FileKind.OTHER, FileNames.kind("noext"))
    }
    @Test fun risky() {
        for (e in listOf("apk", "apks", "xapk", "exe", "msi", "bat", "cmd", "sh", "js", "jar", "vbs", "scr", "com", "ps1", "reg")) {
            assertTrue(e, FileNames.risky("x.$e")); assertTrue(e, FileNames.risky("x.${e.uppercase()}"))
        }
        assertFalse(FileNames.risky("отчёт.pdf"))
        assertFalse(FileNames.risky("noext"))
    }
    @Test fun mime() {
        assertEquals("application/pdf", FileNames.mimeFor("a.pdf"))
        assertEquals("application/octet-stream", FileNames.mimeFor("a.unknownext"))
    }

    private fun noLoneSurrogate(s: String) {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c.isHighSurrogate()) { assertTrue("lone high at $i", i + 1 < s.length && s[i + 1].isLowSurrogate()); i += 2 }
            else { assertFalse("lone low at $i", c.isLowSurrogate()); i++ }
        }
    }
    @Test fun cutDoesNotSplitSurrogatePairWithExtension() {
        val r = FileNames.sanitize("a" + "😀".repeat(100) + ".pdf")
        assertTrue(r.length <= 120); noLoneSurrogate(r); assertTrue(r.endsWith(".pdf"))
    }
    @Test fun cutDoesNotSplitSurrogatePairWithoutExtension() {
        val r = FileNames.sanitize("a" + "😀".repeat(100))
        assertTrue(r.length <= 120); noLoneSurrogate(r)
    }
    @Test fun trailingDotsAndSpacesRemoved() {
        assertEquals("invoice.apk", FileNames.sanitize("invoice.apk."))
        assertTrue(FileNames.risky(FileNames.sanitize("invoice.apk. . ")))
    }
    @Test fun leadingDotsAndSpacesRemoved() = assertEquals("x", FileNames.sanitize(". .x"))
    @Test fun cutKeepsExtensionCase() = assertTrue(FileNames.sanitize("я".repeat(500) + ".PDF").endsWith(".PDF"))
    @Test fun lineSeparatorsAndFormatCharsRemoved() {
        assertEquals("ab", FileNames.sanitize("a\u2028b"))
        assertEquals("ab", FileNames.sanitize("a\u2029b"))
        assertEquals("ab", FileNames.sanitize("a\u00ADb"))
        assertEquals("ab", FileNames.sanitize("a\u061Cb\u2060\u206A"))
    }
}
