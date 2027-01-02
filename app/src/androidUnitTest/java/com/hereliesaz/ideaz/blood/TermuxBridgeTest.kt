package com.hereliesaz.ideaz.blood

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The real script, run by the host's bash standing in for Termux. */
class TermuxBridgeTest {

    @get:Rule val tmp = TemporaryFolder()

    private val bridge by lazy {
        val home = tmp.newFolder("home")
        TermuxBridge({ script, args ->
            ProcessBuilder(listOf("bash", "-c", script, "ideaz-bridge") + args)
                .apply { environment()["HOME"] = home.absolutePath }
                .start()
        })
    }

    private fun run(vararg argv: String, dir: String = "", input: Channel<String>? = null, onText: (String) -> Unit = {}) =
        runBlocking { withTimeout(20_000) { bridge.run(argv.toList(), dir, onText, input) } }

    @Test fun reportsOutputErrorsAndExitCode() {
        val result = run("bash", "-c", "echo out; echo err >&2; exit 3")
        assertEquals(3, result.exitCode)
        assertEquals("out\nerr\n", result.output)
    }

    @Test fun textArrivesBeforeTheCommandEndsAndStdinIsDelivered() {
        val input = Channel<String>(Channel.UNLIMITED)
        // The command waits for a reply that is only sent once its prompt has been seen.
        val result = run("bash", "-c", "echo ready; read reply; echo got \$reply", input = input) {
            if ("ready" in it) input.trySend("yes\n")
        }
        assertEquals("ready\ngot yes\n", result.output)
    }

    @Test fun projectFilesReachTheCommandWithoutGit() {
        val project = tmp.newFolder("proj")
        project.resolve("src").mkdirs()
        project.resolve("src/a.blood").writeText("hi")
        project.resolve(".git").mkdirs()
        project.resolve(".git/config").writeText("secret")
        val result = run("bash", "-c", "cat src/a.blood; test -e .git || echo nogit", dir = project.absolutePath)
        assertEquals("hinogit\n", result.output)
    }

    @Test fun aResendKeepsWhatCommandsMadeAndDropsWhatWasRemoved() {
        val project = tmp.newFolder("again")
        project.resolve("old.txt").writeText("1")
        run("bash", "-c", "echo made > made.txt", dir = project.absolutePath)
        project.resolve("old.txt").delete()
        project.resolve("new.txt").writeText("2")
        val result = run("bash", "-c", "ls", dir = project.absolutePath)
        assertEquals("made.txt\nnew.txt\n", result.output)
    }

    @Test fun distComesBackThroughSharedStorage() {
        val home = tmp.newFolder("storage-home")
        val shared = home.resolve("storage/shared").apply { mkdirs() }
        val returns = object : ReturnFolder {
            override fun sharedPath() = "Documents/IDEaz"
            override fun collect(name: String, into: java.io.File): Boolean {
                val source = shared.resolve("Documents/IDEaz/$name")
                return source.isDirectory && source.copyRecursively(into, overwrite = true)
            }
        }
        val returning = TermuxBridge({ script, args ->
            ProcessBuilder(listOf("bash", "-c", script, "ideaz-bridge") + args)
                .apply { environment()["HOME"] = home.absolutePath }
                .start()
        }, returns, handsBack = { true })
        val project = tmp.newFolder("web")
        project.resolve("package.blood").writeText("x")
        val result = runBlocking {
            withTimeout(20_000) {
                returning.run(listOf("bash", "-c", "mkdir dist; echo page > dist/index.html"), project.absolutePath, {}, null)
            }
        }
        assertEquals(0, result.exitCode)
        assertEquals("page\n", project.resolve("dist/index.html").readText())
    }

    @Test fun onlyPrimaryStorageFoldersAreReachableFromTermux() {
        assertEquals("Documents/IDEaz", sharedStoragePath("primary:Documents/IDEaz"))
        assertEquals(null, sharedStoragePath("1A2B-3C4D:Documents"))
        assertEquals(null, sharedStoragePath("primary:"))
        assertEquals(null, sharedStoragePath("primary:a/../b"))
    }

    @Test fun cancellingStopsTheCommand() = runBlocking {
        val mark = tmp.root.resolve("survived")
        val started = CompletableDeferred<Unit>()
        val job = async {
            bridge.run(listOf("bash", "-c", "echo up; sleep 2; touch '${mark.absolutePath}'"), "", { started.complete(Unit) }, null)
        }
        withTimeout(20_000) { started.await(); job.cancelAndJoin() }
        Thread.sleep(3_000)
        assertTrue(!mark.exists())
    }

    @Test fun framesSplitAcrossReadsAreStillRecognised() {
        var pid = 0
        var exit = -1
        val text = StringBuilder()
        val parser = FrameParser("t", { pid = it }, { exit = it }) { text.append(it) }
        "a\u0000b\u0000Pt 42\u0000c\u0000Xt 7\u0000".forEach { parser.accept(it.toString()) }
        assertEquals("a\u0000bc", text.toString())
        assertEquals(42, pid)
        assertEquals(7, exit)
    }
}
