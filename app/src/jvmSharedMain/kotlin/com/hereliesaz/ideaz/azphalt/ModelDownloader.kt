package com.hereliesaz.ideaz.azphalt

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.InetAddress
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** A model download that failed integrity or limit checks (as opposed to a network error). The `.part` is already gone. */
class ModelDownloadException(message: String) : IOException(message)

/**
 * Downloads one remote model member (azphalt spec/extension-manifest.md, "Remote Assets"): resumable,
 * https only at every redirect hop, size-capped, and verified against the member's `sha256-<hex>`
 * checksum BEFORE it is renamed into place. Model hosts are not the repository host, so this has its
 * own client and never sends repository credentials.
 *
 * Bytes stream to `<name>.part`. A later call resumes it with `Range: bytes=<size>-`: a 206 appends, a
 * 200 (the server ignored Range) restarts from zero, a 416 verifies the `.part` when it is already
 * complete and otherwise restarts. Cancelling the coroutine keeps the `.part`; a checksum mismatch or
 * an oversized stream deletes it.
 */
class ModelDownloader internal constructor(
    client: OkHttpClient,
    /** Tests only: MockWebServer speaks plain HTTP. Even then http is allowed only to a loopback host. */
    private val allowPlainHttp: Boolean,
    private val maxFileBytes: Long,
) {
    constructor(client: OkHttpClient = defaultClient) : this(client, false, MAX_MODEL_FILE_BYTES)

    // Redirects are followed by hand below so every hop can be checked.
    private val http: OkHttpClient = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    /**
     * Fetches [file] into [dir] (creating it) as `dir/<file.name>`, and returns that file. [onProgress]
     * receives (bytes on disk, expected total or 0 when unknown), including the final state.
     */
    suspend fun download(
        file: AzphaltModelFile,
        dir: File,
        onProgress: (bytes: Long, total: Long) -> Unit = { _, _ -> },
    ): File = withContext(Dispatchers.IO) {
        val expectedHex = requireNotNull(file.sha256Hex) { "${file.name} has no sha256-<hex> checksum" }
        val startUrl = checkedUrl(file.remoteUrl)
        require(file.byteSize >= 0) { "${file.name} declares a negative size" }
        val cap = if (file.byteSize > 0) minOf(file.byteSize, maxFileBytes) else maxFileBytes
        dir.mkdirs()
        val target = resolveModelFile(dir, file.name)
        val part = File(target.parentFile, target.name + ".part")
        part.parentFile?.mkdirs()

        val calls = AtomicReference<Call?>(null)
        val handle = coroutineContext.job.invokeOnCompletion { cause -> if (cause != null) calls.get()?.cancel() }
        try {
            var allowRange = file.supportsRange != false
            var finished = false
            val digest = MessageDigest.getInstance("SHA-256")
            var attempts = 0
            while (!finished) {
                attempts += 1
                check(attempts <= MAX_ATTEMPTS) { "Could not resume ${file.name}" }
                ensureActive()
                var offset = if (part.isFile) part.length() else 0L
                if (offset > cap || (offset > 0 && !allowRange)) {
                    part.delete()
                    offset = 0
                }
                digest.reset()
                val response = fetch(startUrl, offset, calls)
                response.use { r ->
                    when {
                        r.code == 416 -> {
                            val total = contentRangeTotal(r.header("Content-Range")) ?: file.byteSize.takeIf { it > 0 }
                            if (offset > 0 && total != null && offset == total) {
                                feedFile(part, digest)
                                onProgress(offset, total)
                                finished = true
                            } else {
                                part.delete()
                            }
                        }
                        r.code == 206 && offset > 0 && contentRangeStart(r.header("Content-Range")) == offset -> {
                            feedFile(part, digest)
                            streamTo(r, part, append = true, digest = digest, cap = cap, declaredTotal = file.byteSize, onProgress = onProgress)
                            finished = true
                        }
                        r.code == 206 -> {
                            // A range we did not ask for: do not splice it in.
                            part.delete()
                            allowRange = false
                        }
                        r.code == 200 -> {
                            part.delete()
                            streamTo(r, part, append = false, digest = digest, cap = cap, declaredTotal = file.byteSize, onProgress = onProgress)
                            finished = true
                        }
                        else -> throw IOException("Unable to download ${file.name} (HTTP ${r.code})")
                    }
                    Unit
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (actual != expectedHex) {
                part.delete()
                throw ModelDownloadException("${file.name} does not match its published checksum; the download was discarded")
            }
            moveIntoPlace(part, target)
            onProgress(target.length(), target.length())
            target
        } catch (e: IOException) {
            // A cancelled call surfaces as an IOException; report it as the cancellation it is.
            ensureActive()
            throw e
        } finally {
            handle.dispose()
        }
    }

    /** Follows up to [MAX_REDIRECTS] redirects, each checked, and returns the final response (caller closes it). */
    private fun fetch(start: HttpUrl, rangeStart: Long, calls: AtomicReference<Call?>): Response {
        var url = start
        for (hop in 0..MAX_REDIRECTS) {
            val request = Request.Builder().url(url)
                .header("Accept-Encoding", "identity")
                .apply { if (rangeStart > 0) header("Range", "bytes=$rangeStart-") }
                .build()
            val call = http.newCall(request)
            calls.set(call)
            val response = call.execute()
            if (response.code !in REDIRECT_CODES) return response
            val base = response.request.url
            val location = response.header("Location")
            response.close()
            val next = location?.let { base.resolve(it) } ?: throw IOException("Redirect without a usable Location")
            url = checkedUrl(next.toString())
        }
        throw IOException("Too many redirects")
    }

    private fun checkedUrl(raw: String): HttpUrl {
        val url = raw.trim().toHttpUrlOrNull() ?: throw IllegalArgumentException("Model download URL is not valid")
        require(url.username.isEmpty() && url.password.isEmpty()) { "Model download URL must not contain credentials" }
        val loopbackHttp = allowPlainHttp && !url.isHttps && isLoopback(url.host)
        require(url.isHttps || loopbackHttp) { "Model downloads must use HTTPS" }
        return url
    }

    // Only reached with the test flag on: a name that resolves to this machine, never a remote host.
    private fun isLoopback(host: String): Boolean =
        host in LOOPBACK_HOSTS || runCatching { InetAddress.getByName(host).isLoopbackAddress }.getOrDefault(false)

    private fun streamTo(
        response: Response,
        part: File,
        append: Boolean,
        digest: MessageDigest,
        cap: Long,
        declaredTotal: Long,
        onProgress: (Long, Long) -> Unit,
    ) {
        val body = response.body
        var written = if (append) part.length() else 0L
        val length = body.contentLength()
        if (length >= 0 && written + length > cap) {
            part.delete()
            throw ModelDownloadException("The download is larger than the ${cap} bytes allowed; it was discarded")
        }
        val total = when {
            declaredTotal > 0 -> declaredTotal
            length >= 0 -> written + length
            else -> 0L
        }
        val buffer = ByteArray(64 * 1024)
        var lastReport = 0L
        FileOutputStream(part, append).use { out ->
            body.byteStream().use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    if (written + read > cap) {
                        out.close()
                        part.delete()
                        throw ModelDownloadException("The download is larger than the $cap bytes allowed; it was discarded")
                    }
                    out.write(buffer, 0, read)
                    digest.update(buffer, 0, read)
                    written += read
                    val now = System.nanoTime()
                    if (now - lastReport >= REPORT_INTERVAL_NANOS) {
                        lastReport = now
                        onProgress(written, total)
                    }
                }
            }
        }
        onProgress(written, if (total > 0) total else written)
    }

    private fun feedFile(file: File, digest: MessageDigest) {
        val buffer = ByteArray(64 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
    }

    companion object {
        private const val MAX_REDIRECTS = 5
        private const val MAX_ATTEMPTS = 4
        private const val REPORT_INTERVAL_NANOS = 100_000_000L
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val LOOPBACK_HOSTS = setOf("localhost", "127.0.0.1", "::1", "[::1]")
        private val CONTENT_RANGE = Regex("""^bytes\s+(\d+)-(\d+)/(\d+|\*)$""", RegexOption.IGNORE_CASE)
        private val UNSATISFIED_RANGE = Regex("""^bytes\s+\*/(\d+)$""", RegexOption.IGNORE_CASE)

        private val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()
        }

        private fun contentRangeStart(header: String?): Long? =
            header?.let { CONTENT_RANGE.matchEntire(it.trim()) }?.groupValues?.get(1)?.toLongOrNull()

        private fun contentRangeTotal(header: String?): Long? =
            header?.let { UNSATISFIED_RANGE.matchEntire(it.trim()) }?.groupValues?.get(1)?.toLongOrNull()

        /** Renames [part] onto [target], atomically where the filesystem allows, replacing any older file. */
        internal fun moveIntoPlace(part: File, target: File) {
            target.parentFile?.mkdirs()
            try {
                Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }
}
