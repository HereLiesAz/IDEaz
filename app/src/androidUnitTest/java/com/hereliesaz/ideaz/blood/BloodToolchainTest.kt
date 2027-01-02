package com.hereliesaz.ideaz.blood

import com.hereliesaz.ideaz.utils.ProjectAnalyzer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BloodToolchainTest {

    @get:Rule val tmp = TemporaryFolder()

    private val calls = mutableListOf<List<String>>()

    private fun toolchain(reply: (List<String>) -> CommandResult) =
        BloodToolchain { argv, _, _, _ -> calls += argv; reply(argv) }

    private val ok = CommandResult(0, "")

    @Test fun refusesOtherArchitectures() = runBlocking {
        val result = toolchain { CommandResult(0, "armv7l\n") }.ensureInstalled("/p")
        assertFalse(result.succeeded)
        assertEquals(listOf(listOf("uname", "-m")), calls)
    }

    @Test fun skipsInstallWhenPresent() = runBlocking {
        val result = toolchain { if (it[0] == "uname") CommandResult(0, "aarch64\n") else ok }
            .ensureInstalled("/p")
        assertTrue(result.succeeded)
        assertFalse(calls.any { it[0] == "pkg" })
    }

    @Test fun installStopsAtTheFirstFailure() = runBlocking {
        val result = toolchain {
            when (it[0]) {
                "uname" -> CommandResult(0, "aarch64")
                "blood" -> CommandResult(127, "not found")
                else -> CommandResult(100, "no network")
            }
        }.ensureInstalled("/p")
        assertEquals(100, result.exitCode)
        assertEquals(listOf("pkg", "install", "-y", "tur-repo"), calls.last())
    }

    @Test fun actionRunsInTheProject() = runBlocking {
        var dir = ""
        BloodToolchain { argv, cwd, _, _ -> calls += argv; dir = cwd; ok }.run(BloodAction.TEST, tmp.root)
        assertEquals(listOf("blood", "test"), calls.single())
        assertEquals(tmp.root.absolutePath, dir)
    }

    @Test fun bloodProjectOpensButDoesNotPreview() {
        assertFalse(ProjectAnalyzer.isOpenable(tmp.root))
        tmp.newFile("package.blood")
        assertTrue(ProjectAnalyzer.isOpenable(tmp.root))
        assertFalse(ProjectAnalyzer.isPreviewable(tmp.root))
    }

    @Test fun bloodOnlyExcludesProjectsWithAWebSide() {
        tmp.newFile("package.blood")
        assertTrue(ProjectAnalyzer.isBloodOnly(tmp.root))
        tmp.newFile("index.html")
        assertFalse(ProjectAnalyzer.isBloodOnly(tmp.root))
    }

    @Test fun templateIsAnOpenableBloodProject() {
        assertTrue(BloodTemplate.write(tmp.root, "My-App"))
        assertTrue(ProjectAnalyzer.isBloodOnly(tmp.root))
        assertTrue(tmp.root.resolve("package.blood").readText().contains("entry: \"my_app.main\""))
    }

    @Test fun templateLeavesAnExistingProjectAlone() {
        tmp.newFile("index.html")
        assertFalse(BloodTemplate.write(tmp.root, "web"))
        assertEquals(listOf("index.html"), tmp.root.list()!!.toList())
    }

    @Test fun packageNamesAreMadeValid() {
        assertEquals("app_2048", BloodTemplate.packageName("2048"))
        assertEquals("app_std", BloodTemplate.packageName("std"))
        assertEquals("app_copy", BloodTemplate.packageName("copy"))
        assertEquals("app__x", BloodTemplate.packageName("_x"))
        assertEquals("a_b_c", BloodTemplate.packageName("a.b c"))
    }
}
