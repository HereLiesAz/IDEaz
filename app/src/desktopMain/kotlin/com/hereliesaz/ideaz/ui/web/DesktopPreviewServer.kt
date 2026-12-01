package com.hereliesaz.ideaz.ui.web

import com.hereliesaz.ideaz.platform.ClasspathAssets
import com.hereliesaz.ideaz.platform.Platform
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.util.concurrent.Executors

/**
 * The desktop counterpart of the Android asset loader: serves the open project at the
 * root of a loopback origin (`http://127.0.0.1:<port>/`), through the same
 * [WebProjectContent] rules - root-absolute paths, the `/__ideaz__/` runtime, runtime
 * injection into module HTML, path-traversal refusal, the CSP and cache headers.
 *
 * Unlike the Android origin, a loopback port is reachable by every local process, so:
 *  - it binds to 127.0.0.1 only;
 *  - a request whose `Host` is not exactly this origin is refused (DNS rebinding);
 *  - every request must carry a per-launch random cookie, which only the preview
 *    browser receives, via [entryUrl].
 *
 * `POST /__ideaz_bridge__/element` is the element-selection bridge: the page-side
 * `IdeazBridge.onElementTapped` shim posts the tapped element's context JSON here.
 */
class DesktopPreviewServer(private val onElementContext: (String) -> Unit) : AutoCloseable {

    @Volatile var projectDir: File? = null

    private val token = ByteArray(24).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    private val content = WebProjectContent(runtimeAsset = { ClasspathAssets.open(it) }, projectDirProvider = { projectDir })

    val port: Int get() = server.address.port

    // Cookies are scoped by host, not port: name each server's cookie after its port so
    // one preview server never overwrites another's.
    private val cookieName: String get() = "${COOKIE}_$port"
    val origin: String get() = "http://127.0.0.1:$port"

    /** Sets the session cookie, then redirects to the project root. */
    val entryUrl: String get() = "$origin$AUTH_PATH?t=$token"

    init {
        server.executor = Executors.newFixedThreadPool(4) { r -> Thread(r, "ideaz-preview-http").apply { isDaemon = true } }
        server.createContext("/") { ex -> runCatching { serve(ex) }.onFailure { Platform.logWarn(TAG, "Request failed", it) }; ex.close() }
        server.start()
    }

    private fun serve(ex: HttpExchange) {
        if (ex.requestHeaders.getFirst("Host") != "127.0.0.1:$port") return send(ex, 403)
        val path = ex.requestURI.rawPath

        if (path == AUTH_PATH) {
            if (ex.requestURI.rawQuery != "t=$token") return send(ex, 403)
            ex.responseHeaders.add("Set-Cookie", "$cookieName=$token; Path=/; HttpOnly; SameSite=Strict")
            ex.responseHeaders.add("Location", "/")
            ex.responseHeaders.add("Cache-Control", "no-store")
            return send(ex, 302)
        }
        val cookies = ex.requestHeaders["Cookie"].orEmpty().flatMap { it.split(';') }.map { it.trim() }
        if ("$cookieName=$token" !in cookies) return send(ex, 403)

        if (path == BRIDGE_PATH) {
            if (ex.requestMethod != "POST") return send(ex, 405)
            val json = ex.requestBody.readNBytes(MAX_BRIDGE_BYTES).toString(Charsets.UTF_8)
            onElementContext(json)
            return send(ex, 204)
        }

        val decoded = java.net.URLDecoder.decode(path.replace("+", "%2B"), Charsets.UTF_8)
        val response = content.handle(decoded) ?: return send(ex, 404)
        response.headers.forEach { (k, v) -> ex.responseHeaders.add(k, v) }
        ex.responseHeaders.add(
            "Content-Type",
            response.mime + (response.encoding?.let { "; charset=$it" } ?: ""),
        )
        val bytes = response.body.use { it.readBytes() }
        ex.sendResponseHeaders(response.status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) ex.responseBody.use { it.write(bytes) }
    }

    private fun send(ex: HttpExchange, status: Int) {
        ex.sendResponseHeaders(status, -1)
    }

    override fun close() = server.stop(0)

    companion object {
        private const val TAG = "DesktopPreviewServer"
        private const val COOKIE = "ideaz_preview"
        private const val AUTH_PATH = "/__ideaz_auth__"
        const val BRIDGE_PATH = "/__ideaz_bridge__/element"
        private const val MAX_BRIDGE_BYTES = 256 * 1024
    }
}
