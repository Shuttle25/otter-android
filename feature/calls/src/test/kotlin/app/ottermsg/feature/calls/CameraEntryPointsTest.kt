package app.ottermsg.feature.calls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * D127: the camera starts only from the camera button. Every code path to CallEvent.UserCamera is pinned here by
 * scanning every `src/main` Kotlin/Java file of the project (comment lines are skipped; code is not).
 */
class CameraEntryPointsTest {
    private val root: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle.kts").exists() && File(it, "feature").isDirectory }

    private val mainSources: List<File> by lazy {
        root.walkTopDown()
            .onEnter { it.name != "build" && it.name != ".gradle" && !it.name.startsWith(".") || it == root }
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") && "/src/main/" in it.invariantSeparatorsPath }
            .toList()
    }

    private fun isComment(line: String) = line.trimStart().let { it.startsWith("*") || it.startsWith("/*") || it.startsWith("//") }

    private fun sites(pattern: Regex) = mainSources.flatMap { f ->
        f.readLines().mapIndexedNotNull { i, l -> if (!isComment(l) && pattern.containsMatchIn(l)) "${f.name}:${i + 1}" else null }
    }

    private fun source(name: String) = mainSources.single { it.name == name }

    @Test fun theScanSeesTheProject() {
        assertTrue("too few main sources: ${mainSources.size}", mainSources.size > 50)
        listOf("CallManager.kt", "CallViewModel.kt", "CallActivity.kt").forEach { source(it) }
    }

    @Test fun onlyCallManagerBuildsTheTapEvent() {
        val s = sites(Regex("""(?<!class )\bUserCamera\s*\(|::UserCamera\b"""))
        assertEquals("UserCamera( built at: $s", listOf("CallManager.kt"), s.map { it.substringBefore(':') })
    }

    @Test fun onlyTheViewModelCallsUserCamera() {
        val s = sites(Regex("""\.userCamera\s*\(|::userCamera\b"""))
        assertEquals("userCamera( called at: $s", listOf("CallViewModel.kt"), s.map { it.substringBefore(':') })
        assertTrue(Regex("""fun cameraTapped\(on: Boolean\) = manager\.userCamera\(on\)""")
            .containsMatchIn(source("CallViewModel.kt").readText()))
    }

    @Test fun onlyTheCameraButtonReachesTheViewModel() {
        val s = sites(Regex("""\.cameraTapped\s*\(|::cameraTapped\b"""))
        assertEquals("cameraTapped( called at: $s", setOf("CallActivity.kt"), s.map { it.substringBefore(':') }.toSet())
        val activity = source("CallActivity.kt").readText()
        assertEquals(1, Regex("""::onCameraTapped""").findAll(activity).count())
        assertTrue(activity.contains("onCamera = ::onCameraTapped"))
    }

    @Test fun everyCameraTappedCallIsInsideOnCameraTapped() {
        val lines = source("CallActivity.kt").readLines()
        val start = lines.indexOfFirst { it.contains("private fun onCameraTapped()") }
        assertTrue("onCameraTapped() not found", start >= 0)
        val end = (start + 1 until lines.size).first { lines[it].startsWith("    }") }
        val calls = lines.indices.filter { !isComment(lines[it]) && lines[it].contains(".cameraTapped(") }
        assertTrue("cameraTapped outside onCameraTapped: lines ${calls.map { it + 1 }} (body ${start + 1}..${end + 1})",
            calls.isNotEmpty() && calls.all { it in start..end })
    }
}
