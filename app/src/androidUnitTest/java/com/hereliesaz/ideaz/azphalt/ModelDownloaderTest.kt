package com.hereliesaz.ideaz.azphalt

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.Random
import java.util.concurrent.TimeUnit

class ModelDownloaderTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private val data = ByteArray(200_000).also { Random(7).nextBytes(it) }
    private lateinit var dir: File

    @Before
    fun setUp() {
        server.start()
        dir = tmp.newFolder("models")
    }

    @After
    fun tearDown() = server.shutdown()

    private fun downloader(allowPlainHttp: Boolean = true, maxFileBytes: Long = MAX_MODEL_FILE_BYTES) =
        ModelDownloader(OkHttpClient(), allowPlainHttp, maxFileBytes)

    private fun url(path: String = "/m.onnx") = server.url(path).toString()

    private fun member(
        bytes: ByteArray = data,
        name: String = "m.onnx",
        remoteUrl: String = url(),
        size: Long = bytes.size.toLong(),
        supportsRange: Boolean? = null,
    ) = AzphaltModelFile(name = name, remoteUrl = remoteUrl, checksum = sha256(bytes), byteSize = size, supportsRange = supportsRange)

    private fun body(bytes: ByteArray) = Buffer().write(bytes)

    private fun download(file: AzphaltModelFile, d: ModelDownloader = downloader(), progress: (Long, Long) -> Unit = { _, _ -> }): File =
        runBlocking { d.download(file, dir, progress) }

    private fun part() = File(dir, "m.onnx.part")

    @Test
    fun fullDownloadVerifiesAndMovesIntoPlace() {
        server.enqueue(MockResponse().setBody(body(data)))
        val reports = mutableListOf<Pair<Long, Long>>()
        val result = download(member()) { bytes, total -> reports.add(bytes to total) }
        assertEquals(File(dir, "m.onnx"), result)
        assertArrayEquals(data, result.readBytes())
        assertFalse(part().exists())
        assertNull(server.takeRequest().headers["Range"])
        assertEquals(data.size.toLong() to data.size.toLong(), reports.last())
    }

    @Test
    fun membersWithFolderNamesAreCreatedInside() {
        server.enqueue(MockResponse().setBody(body(data)))
        val result = download(member(name = "sub/dir/m.onnx"))
        assertEquals(File(dir, "sub/dir/m.onnx"), result)
        assertArrayEquals(data, result.readBytes())
    }

    @Test
    fun checksumMismatchDeletesThePartAndThrows() {
        server.enqueue(MockResponse().setBody(body(data)))
        val wrong = member().copy(checksum = sha256(byteArrayOf(1, 2, 3)))
        assertThrows(ModelDownloadException::class.java) { download(wrong) }
        assertFalse(part().exists())
        assertFalse(File(dir, "m.onnx").exists())
    }

    @Test
    fun resumeAppendsWithARangeRequestAndVerifiesTheWholeFile() {
        val have = 70_000
        part().writeBytes(data.copyOfRange(0, have))
        server.enqueue(
            MockResponse().setResponseCode(206)
                .setHeader("Content-Range", "bytes $have-${data.size - 1}/${data.size}")
                .setBody(body(data.copyOfRange(have, data.size))),
        )
        val result = download(member())
        assertEquals("bytes=$have-", server.takeRequest().headers["Range"])
        assertArrayEquals(data, result.readBytes())
        assertFalse(part().exists())
    }

    @Test
    fun resumeWithACorruptPrefixFailsTheChecksumAndDiscardsIt() {
        val have = 1000
        part().writeBytes(ByteArray(have) { 9 })
        server.enqueue(
            MockResponse().setResponseCode(206)
                .setHeader("Content-Range", "bytes $have-${data.size - 1}/${data.size}")
                .setBody(body(data.copyOfRange(have, data.size))),
        )
        assertThrows(ModelDownloadException::class.java) { download(member()) }
        assertFalse(part().exists())
        assertFalse(File(dir, "m.onnx").exists())
    }

    @Test
    fun aServerThatIgnoresRangeRestartsFromZero() {
        part().writeBytes(ByteArray(5000) { 7 })
        server.enqueue(MockResponse().setBody(body(data)))
        val result = download(member())
        assertEquals("bytes=5000-", server.takeRequest().headers["Range"])
        assertArrayEquals(data, result.readBytes())
        assertFalse(part().exists())
    }

    @Test
    fun aMemberThatDoesNotSupportRangeIsRestartedWithoutAskingForOne() {
        part().writeBytes(data.copyOfRange(0, 5000))
        server.enqueue(MockResponse().setBody(body(data)))
        val result = download(member(supportsRange = false))
        assertNull(server.takeRequest().headers["Range"])
        assertArrayEquals(data, result.readBytes())
    }

    @Test
    fun a206ForTheWrongOffsetIsNotSplicedIn() {
        part().writeBytes(data.copyOfRange(0, 5000))
        server.enqueue(
            MockResponse().setResponseCode(206)
                .setHeader("Content-Range", "bytes 0-${data.size - 1}/${data.size}")
                .setBody(body(data)),
        )
        server.enqueue(MockResponse().setBody(body(data)))
        val result = download(member())
        assertEquals("bytes=5000-", server.takeRequest().headers["Range"])
        assertNull(server.takeRequest().headers["Range"])
        assertArrayEquals(data, result.readBytes())
    }

    @Test
    fun a416WithACompletePartVerifiesIt() {
        part().writeBytes(data)
        server.enqueue(MockResponse().setResponseCode(416).setHeader("Content-Range", "bytes */${data.size}"))
        val result = download(member())
        assertEquals("bytes=${data.size}-", server.takeRequest().headers["Range"])
        assertArrayEquals(data, result.readBytes())
        assertFalse(part().exists())
    }

    @Test
    fun a416WithACompletePartOfTheWrongContentFailsTheChecksum() {
        part().writeBytes(ByteArray(data.size) { 1 })
        server.enqueue(MockResponse().setResponseCode(416).setHeader("Content-Range", "bytes */${data.size}"))
        assertThrows(ModelDownloadException::class.java) { download(member()) }
        assertFalse(part().exists())
        assertFalse(File(dir, "m.onnx").exists())
    }

    @Test
    fun a416WithAnIncompletePartRestartsFromZero() {
        part().writeBytes(ByteArray(100) { 3 })
        server.enqueue(MockResponse().setResponseCode(416).setHeader("Content-Range", "bytes */${data.size}"))
        server.enqueue(MockResponse().setBody(body(data)))
        val result = download(member())
        assertEquals("bytes=100-", server.takeRequest().headers["Range"])
        assertNull(server.takeRequest().headers["Range"])
        assertArrayEquals(data, result.readBytes())
    }

    @Test
    fun httpErrorsAreNetworkErrorsAndKeepThePart() {
        part().writeBytes(data.copyOfRange(0, 100))
        server.enqueue(MockResponse().setResponseCode(503))
        val failure = assertThrows(IOException::class.java) { download(member()) }
        assertFalse(failure is ModelDownloadException)
        assertTrue(failure.message!!.contains("503"))
        assertEquals(100L, part().length())
    }

    @Test
    fun plainHttpIsRefusedUnlessTheTestFlagIsOnAndTheHostIsLoopback() {
        assertThrows(IllegalArgumentException::class.java) { download(member(), downloader(allowPlainHttp = false)) }
        assertThrows(IllegalArgumentException::class.java) {
            download(member(remoteUrl = "http://models.invalid/m.onnx"), downloader(allowPlainHttp = true))
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun urlsWithEmbeddedLoginsAreRefused() {
        assertThrows(IllegalArgumentException::class.java) {
            download(member(remoteUrl = "https://user:secret@models.example.com/m.onnx"))
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun aRedirectToPlainHttpOnAnotherHostIsRefused() {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "http://models.invalid/m.onnx"))
        assertThrows(IllegalArgumentException::class.java) { download(member()) }
        assertEquals(1, server.requestCount)
        assertFalse(part().exists())
    }

    @Test
    fun aRedirectIsFollowedAndKeepsTheRangeHeader() {
        val have = 1000
        part().writeBytes(data.copyOfRange(0, have))
        server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", "/real/m.onnx"))
        server.enqueue(
            MockResponse().setResponseCode(206)
                .setHeader("Content-Range", "bytes $have-${data.size - 1}/${data.size}")
                .setBody(body(data.copyOfRange(have, data.size))),
        )
        val result = download(member())
        assertEquals("bytes=$have-", server.takeRequest().headers["Range"])
        val second = server.takeRequest()
        assertEquals("/real/m.onnx", second.path)
        assertEquals("bytes=$have-", second.headers["Range"])
        assertArrayEquals(data, result.readBytes())
    }

    @Test
    fun aRedirectLoopGivesUp() {
        repeat(10) { server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/m.onnx")) }
        assertThrows(IOException::class.java) { download(member()) }
        assertFalse(File(dir, "m.onnx").exists())
    }

    @Test
    fun theDeclaredSizeIsAHardCap() {
        server.enqueue(MockResponse().setBody(body(ByteArray(5000) { 1 })))
        val small = member(bytes = ByteArray(5000) { 1 }, size = 1000)
        assertThrows(ModelDownloadException::class.java) { download(small) }
        assertFalse(part().exists())
        assertFalse(File(dir, "m.onnx").exists())
    }

    @Test
    fun theDeclaredSizeCapAlsoStopsAStreamWithoutContentLength() {
        server.enqueue(MockResponse().setChunkedBody(body(ByteArray(5000) { 1 }), 512))
        val small = member(bytes = ByteArray(5000) { 1 }, size = 1000)
        assertThrows(ModelDownloadException::class.java) { download(small) }
        assertFalse(part().exists())
    }

    @Test
    fun theGlobalCapAppliesWhenNoSizeIsDeclared() {
        server.enqueue(MockResponse().setBody(body(data)))
        assertThrows(ModelDownloadException::class.java) { download(member(size = 0), downloader(maxFileBytes = 1000)) }
        assertFalse(part().exists())
    }

    @Test
    fun anUnsafeMemberNameIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { download(member(name = "../escape.onnx")) }
        assertThrows(IllegalArgumentException::class.java) { download(member(name = "/abs.onnx")) }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun aMemberWithoutAChecksumIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { download(member().copy(checksum = "")) }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun cancellingKeepsThePartForALaterResume() {
        // Headers arrive at once, then the body stalls: the .part exists (created before the first
        // read) and the download is parked mid-stream, so there is no race with completion.
        server.enqueue(MockResponse().setBody(body(data)).setBodyDelay(60, TimeUnit.SECONDS))
        runBlocking {
            val job = launch(Dispatchers.IO) { downloader().download(member(), dir) }
            var waited = 0
            while (!part().exists() && waited < 200) {
                delay(50)
                waited += 1
            }
            assertTrue("download never started", part().exists())
            job.cancelAndJoin()
            assertTrue(job.isCancelled)
        }
        assertTrue(part().exists())
        assertFalse(File(dir, "m.onnx").exists())
    }
}
