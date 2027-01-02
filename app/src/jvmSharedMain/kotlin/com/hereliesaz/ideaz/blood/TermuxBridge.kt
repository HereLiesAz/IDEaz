package com.hereliesaz.ideaz.blood

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicReference

/** Starts `bash -c <script> <args...>` wherever Termux is. Throws if it cannot be asked. */
fun interface ShellLauncher {
    fun launch(script: String, args: List<String>)
}

/**
 * IDEaz's own bridge into Termux.
 *
 * Termux only reports a `RUN_COMMAND` result once the command has ended, so the launched script
 * connects back to a localhost socket and streams through that instead. Any app on the device can
 * reach the port, so a connection counts only after it presents this run's random token.
 *
 * Termux cannot read IDEaz's private storage: a project [workingDir] is sent over the socket and
 * unpacked into `~/ideaz/<name>`. Only a build's [RETURN_DIR] comes back, through a [ReturnFolder]. Other
 * apps with storage access can alter files while they sit there.
 */
class TermuxBridge(
    private val launcher: ShellLauncher,
    private val returnFolder: ReturnFolder? = null,
    private val connectTimeoutMillis: Int = 15_000,
    /** Only a build hands files back; nothing else may replace the project's [RETURN_DIR]. */
    private val handsBack: (List<String>) -> Boolean = { it == listOf("blood", BloodAction.BUILD.verb) },
) : CommandBridge {

    override suspend fun run(
        argv: List<String>,
        workingDir: String,
        onText: (String) -> Unit,
        input: ReceiveChannel<String>?,
    ): CommandResult = withContext(Dispatchers.IO) {
        require(argv.isNotEmpty()) { "No command" }
        val project = File(workingDir).takeIf { workingDir.isNotEmpty() && it.isDirectory }
        val archive = project?.let(::tarOf) ?: ByteArray(0)
        val name = project?.name?.replace(Regex("[^A-Za-z0-9._-]"), "_")?.trimStart('.')?.ifEmpty { "project" } ?: "."
        // Only a project gets files back; without one there is nowhere to put them.
        val shared = project?.takeIf { handsBack(argv) }?.let { returnFolder?.sharedPath() }
        val returnPath = shared?.let { "$it/${returnFolderName(name)}" }.orEmpty()
        val token = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            val socket = AtomicReference<Socket>()
            var pid: Int? = null
            var exitCode: Int? = null
            val output = StringBuilder()
            coroutineScope {
                // Blocking socket calls ignore cancellation; closing the sockets ends them.
                // Undispatched, so its finally is armed even if cancellation comes first.
                val closer = launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        server.close()
                        socket.get()?.close()
                    }
                }
                var sender: kotlinx.coroutines.Job? = null
                try {
                    launcher.launch(SCRIPT, listOf("${server.localPort}", token, name, "${archive.size}", returnPath) + argv)
                    val client = accept(server, token)
                    socket.set(client)
                    ensureActive()
                    val out = client.getOutputStream()
                    out.write(archive)
                    out.flush()
                    if (input == null) client.shutdownOutput() else sender = launch { forward(input, out) }

                    val frames = FrameParser(token, onPid = { pid = it }, onExit = { exitCode = it }) { text ->
                        output.append(text)
                        if (output.length > CommandResult.MAX_OUTPUT) {
                            output.delete(0, output.length - CommandResult.MAX_OUTPUT)
                        }
                        onText(text)
                    }
                    val reader = InputStreamReader(client.getInputStream(), Charsets.UTF_8)
                    val buffer = CharArray(4096)
                    while (exitCode == null) {
                        val read = reader.read(buffer)
                        if (read < 0) break
                        frames.accept(String(buffer, 0, read))
                    }
                    frames.end()
                } catch (e: IOException) {
                    if (isActive) throw e
                } finally {
                    sender?.cancel()
                    if (exitCode == null) pid?.let { runCatching { launcher.launch(KILL_SCRIPT, listOf("$it")) } }
                    socket.get()?.close()
                    closer.cancel()
                }
            }
            if (exitCode == 0 && project != null && shared != null) {
                val arrived = runCatching { replaceReturnDir(project) { returnFolder!!.collect(returnFolderName(name), it) } }
                arrived.exceptionOrNull()?.let { onText("Could not bring $RETURN_DIR/ back: ${it.message}\n") }
                if (arrived.getOrDefault(false)) onText("$RETURN_DIR/ is back in the project.\n")
            }
            CommandResult(exitCode ?: -1, output.toString())
        }
    }

    private fun accept(server: ServerSocket, token: String): Socket {
        val deadline = System.currentTimeMillis() + connectTimeoutMillis
        while (true) {
            val left = (deadline - System.currentTimeMillis()).toInt()
            if (left <= 0) throw IOException(NO_ANSWER)
            server.soTimeout = left
            val candidate = try {
                server.accept()
            } catch (e: SocketTimeoutException) {
                throw IOException(NO_ANSWER, e)
            }
            candidate.soTimeout = 2_000
            val presented = runCatching { readLine(candidate.getInputStream(), token.length + 1, deadline) }.getOrNull()
            if (presented == token) return candidate.apply { soTimeout = 0 }
            candidate.close()
        }
    }

    /** Byte by byte, so nothing past the newline is consumed. */
    private fun readLine(stream: InputStream, limit: Int, deadline: Long): String {
        val line = StringBuilder()
        while (line.length < limit && System.currentTimeMillis() < deadline) {
            val byte = stream.read()
            if (byte < 0 || byte == '\n'.code) break
            line.append(byte.toChar())
        }
        return line.toString()
    }

    private suspend fun forward(input: ReceiveChannel<String>, out: OutputStream) {
        try {
            for (text in input) {
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
            }
        } catch (e: IOException) {
            // The command ended; there is nobody left to read.
        }
    }

    private companion object {
        const val NO_ANSWER = "Termux did not answer. It must be installed, allow-external-apps=true set in " +
            "~/.termux/termux.properties, and IDEaz granted \"Run commands in Termux\"."

        /** $1 port, $2 token, $3 project name, $4 archive bytes, $5 return path, then the command. */
        val SCRIPT = """
            exec 3<>"/dev/tcp/127.0.0.1/${'$'}1" || exit 1
            printf '%s\n' "${'$'}2" >&3
            token=${'$'}2
            dir="${'$'}HOME/ideaz/${'$'}3"
            mkdir -p "${'$'}dir" || exit 1
            if [ "${'$'}4" -gt 0 ]; then
              up="${'$'}dir/.ideaz-upload.${'$'}${'$'}"
              head -c "${'$'}4" <&3 > "${'$'}up"
              # A short upload means IDEaz gave up: run nothing.
              [ "${'$'}(wc -c < "${'$'}up")" -eq "${'$'}4" ] && tar -tf "${'$'}up" > "${'$'}up.list" || { rm -f "${'$'}up" "${'$'}up.list"; exit 1; }
              # Only what IDEaz sent before and no longer has is removed; what commands made stays.
              if [ -f "${'$'}dir/.ideaz-sent" ]; then
                grep -Fxv -f "${'$'}up.list" "${'$'}dir/.ideaz-sent" | while IFS= read -r old; do rm -f -- "${'$'}dir/${'$'}old"; done
              fi
              tar -xf "${'$'}up" -C "${'$'}dir" || exit 1
              mv -f "${'$'}up.list" "${'$'}dir/.ideaz-sent"
              rm -f "${'$'}up"
            fi
            cd "${'$'}dir" || exit 1
            back=${'$'}5
            shift 5
            set -m
            # The child reports its own pid first, so it is known before any of its output.
            { printf '\0P%s %s\0' "${'$'}token" "${'$'}BASHPID" && exec "${'$'}@"; } <&3 >&3 2>&3 &
            wait "${'$'}!"
            status=${'$'}?
            # Hand dist/ to IDEaz through shared storage; the folder is emptied first, so nothing is stale.
            if [ -n "${'$'}back" ]; then
              shared="${'$'}HOME/storage/shared"
              if [ -d "${'$'}shared" ]; then
                rm -rf "${'$'}shared/${'$'}back"
                if [ "${'$'}status" -eq 0 ] && [ -d dist ]; then
                  # A partial copy must not replace a good dist/.
                  { mkdir -p "${'$'}shared/${'$'}back" && cp -r dist/. "${'$'}shared/${'$'}back/"; } >&3 2>&3 || rm -rf "${'$'}shared/${'$'}back"
                fi
              elif [ -d dist ]; then
                printf 'Run termux-setup-storage in Termux to get dist/ back.\n' >&3
              fi
            fi
            printf '\0X%s %s\0' "${'$'}token" "${'$'}status" >&3
        """.trimIndent()

        /** $1 the command's process group. */
        const val KILL_SCRIPT = "kill -TERM -- \"-$1\"; sleep 2; kill -KILL -- \"-$1\" 2>/dev/null"
    }
}

/**
 * Splits the socket stream into command output and the script's two NUL-delimited reports
 * (`P<token> <pid>`, `X<token> <exit>`), holding back only what may still turn into one.
 */
internal class FrameParser(
    private val token: String,
    private val onPid: (Int) -> Unit,
    private val onExit: (Int) -> Unit,
    private val onText: (String) -> Unit,
) {
    private val pending = StringBuilder()

    fun accept(chunk: String) {
        pending.append(chunk)
        while (pending.isNotEmpty()) {
            val start = pending.indexOf(NUL)
            if (start != 0) {
                emit(if (start < 0) pending.length else start)
                continue
            }
            val heads = listOf("${NUL}P$token ", "${NUL}X$token ")
            val head = heads.firstOrNull { pending.startsWith(it) }
            if (head == null) {
                if (heads.any { it.startsWith(pending) }) return
                emit(1)
                continue
            }
            val end = pending.indexOf(NUL, head.length)
            if (end < 0) return
            val value = pending.substring(head.length, end).toIntOrNull()
            pending.delete(0, end + 1)
            if (value != null) {
                if (head[1] == 'P') onPid(value) else onExit(value)
            }
        }
    }

    /** The stream closed: whatever is held was output after all. */
    fun end() {
        if (pending.isNotEmpty()) emit(pending.length)
    }

    private fun emit(count: Int) {
        onText(pending.substring(0, count))
        pending.delete(0, count)
    }

    private companion object {
        const val NUL = "\u0000"
    }
}
