package com.hereliesaz.ideaz.azphalt

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** prepare/install/remove of an on-device model package through the service, with a mock repository and mock model host. */
class AzphaltModelStoreServiceTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private val store = TestKey()
    private val publisher = TestKey()
    private val kv = MemoryKv()
    private lateinit var modelsRoot: File

    private val enc = ByteArray(50_000) { (it % 251).toByte() }
    private val dec = ByteArray(30_000) { (it % 239).toByte() }
    private val tokens = "a 1\nb 2\n".toByteArray()

    private var packageBytes = ByteArray(0)
    private var revocations = """{"revocations":[]}"""
    private var decServed: ByteArray = dec
    private var decStatus = 200
    private val hits = mutableListOf<String>()

    private val LICENSE = """{"spdx":"Apache-2.0","commercialUse":true,"attributionRequired":true,"attribution":"Example Model (c) Example, Apache-2.0","url":"https://models.example.com/LICENSE","sourceUrl":"https://models.example.com/source"}"""

    private fun assetsJson(license: String? = LICENSE, type: String = "sherpa-bundle") = """
        [{"type":"$type","role":"speech-to-text","path":"","files":[
          {"name":"enc.onnx","remoteUrl":"https://models.example.com/files/enc.onnx","checksum":"${sha256(enc)}","byteSize":${enc.size}},
          {"name":"dec.onnx","remoteUrl":"https://models.example.com/files/dec.onnx","checksum":"${sha256(dec)}","byteSize":${dec.size}},
          {"name":"tokens.txt","path":"assets/tokens.txt"}],
          ${license?.let { "\"modelLicense\":$it," }.orEmpty()}
          "requirements":{"runtime":"sherpa-onnx","minRamMB":512}}]"""

    private fun modelPackage(assets: String = assetsJson(), voucher: TestKey? = store, version: String = "1.0.0"): ByteArray {
        val files = mapOf("LICENSE" to "MIT".toByteArray(), "assets/tokens.txt" to tokens)
        val listed = files.entries.joinToString(",") { "\"${it.key}\":\"${sha256(it.value)}\"" }
        val manifest = """
            {"azphalt":"0.1","id":"example.model","name":"Example Model","version":"$version","kind":"asset",
             "license":"MIT","compat":">=0.1","targetApps":["com.hereliesaz.ideaz"],"files":{$listed},"assets":$assets}
        """.trimIndent().toByteArray()
        return zip(files + ("manifest.json" to manifest) + ("signature.json" to signatureJson(manifest, publisher, voucher)))
    }

    @Before
    fun setUp() {
        modelsRoot = File(tmp.root, "models")
        packageBytes = modelPackage()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                synchronized(hits) { hits.add(path) }
                return when {
                    path.startsWith("/packages?") -> json(
                        """{"packages":[
                          {"id":"example.model","name":"Example Model","version":"1.0.0","kind":"asset","targetApps":["com.hereliesaz.ideaz"]},
                          {"id":"brush.pack","name":"Brushes","version":"1.0.0","kind":"brush"},
                          {"id":"other.app","name":"Other","version":"1.0.0","kind":"asset","targetApps":["org.other"]}],"total":3}""",
                    )
                    path == "/packages/example.model" -> json(
                        """{"id":"example.model","name":"Example Model","version":"1.0.0","latest":"1.0.0","kind":"asset","targetApps":["com.hereliesaz.ideaz"]}""",
                    )
                    path == "/packages/example.model/versions/1.0.0/download" -> MockResponse().setBody(Buffer().write(packageBytes))
                    path == "/revocations" -> json(revocations)
                    path == "/files/enc.onnx" -> MockResponse().setBody(Buffer().write(enc))
                    path == "/files/dec.onnx" ->
                        if (decStatus == 200) MockResponse().setBody(Buffer().write(decServed)) else MockResponse().setResponseCode(decStatus)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    /** Model hosts are https in the manifest; the test client sends every request to the mock server. */
    private fun modelHostClient() = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val url = request.url.newBuilder().scheme("http").host(server.hostName).port(server.port).build()
        chain.proceed(request.newBuilder().url(url).build())
    }.build()

    private fun models() = KeyValueInstalledModelStore(kv, modelsRoot)

    private fun service(models: InstalledModelStore = models(), deviceRamMB: Long? = null) = AzphaltModelStoreService(
        AzphaltRepositoryClient(server.url("/").toString(), OkHttpClient(), 1 shl 20, 1 shl 20, allowPlainHttp = true),
        AzphaltPackageVerifier(KeyValuePublisherPinStore(kv)),
        models,
        ModelDownloader(modelHostClient(), false, MAX_MODEL_FILE_BYTES),
        trustedKeysFor = { listOf(AzphaltSigningKey(store.publicKey)) },
        deviceRamMB = { deviceRamMB },
    )

    private fun fileHits() = synchronized(hits) { hits.count { it.startsWith("/files/") } }

    private fun installDir() = File(modelsRoot, "example.model/1.0.0/asset-0")

    @Test
    fun searchAsksForModelAssetsAndFiltersLocally() = runBlocking {
        val found = service().searchModels("whisper")
        assertEquals(listOf("example.model"), found.map { it.id })
        val query = synchronized(hits) { hits.first { it.startsWith("/packages?") } }
        assertTrue(query, query.contains("kind=asset"))
        assertTrue(query, query.contains("mediaDomains=model"))
        assertTrue(query, query.contains("types=onnx") && query.contains("sherpa-bundle"))
        assertTrue(query, query.contains("q=whisper"))
    }

    @Test
    fun prepareExposesTheLicenseSizeAndRequirementsWithoutDownloadingModels() = runBlocking {
        val prepared = service(deviceRamMB = 256).prepareModelInstall("example.model")
        val license = prepared.licenses.single()
        assertEquals("Apache-2.0", license?.spdx)
        assertEquals(true, license?.commercialUse)
        assertTrue(prepared.allLicensesDeclared)
        assertEquals((enc.size + dec.size).toLong(), prepared.downloadBytes)
        assertEquals(tokens.size.toLong(), prepared.bundledBytes)
        assertEquals(3, prepared.fileCount)
        assertTrue(prepared.requirementsProblem!!.contains("512"))
        assertEquals("sherpa-onnx runtime, 512 MB memory", prepared.assets.single().requirements?.modelSummary())
        assertEquals(0, fileHits())
        assertFalse(modelsRoot.exists())
    }

    @Test
    fun aMissingLicenseIsReportedAsUndeclared() = runBlocking {
        packageBytes = modelPackage(assetsJson(license = null))
        val prepared = service().prepareModelInstall("example.model")
        assertFalse(prepared.allLicensesDeclared)
        assertEquals(null, prepared.licenses.single())
        assertEquals("No model license declared", NO_MODEL_LICENSE_DECLARED)
    }

    @Test
    fun installIsRefusedUntilTheLicenseIsAccepted() = runBlocking {
        val svc = service()
        val prepared = svc.prepareModelInstall("example.model")
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { svc.installModel(prepared, 1L, licenseAccepted = false) }
        }
        assertEquals(0, fileHits())
        assertTrue(svc.installedModels().isEmpty())
        assertFalse(modelsRoot.exists())
    }

    @Test
    fun installStoresEveryMemberAndRecordsThem() = runBlocking {
        val svc = service()
        val progress = mutableListOf<ModelInstallProgress>()
        val installed = svc.installModel(
            svc.prepareModelInstall("example.model"), 42L, licenseAccepted = true, onProgress = { progress.add(it) },
        )
        assertArrayEquals(enc, File(installDir(), "enc.onnx").readBytes())
        assertArrayEquals(dec, File(installDir(), "dec.onnx").readBytes())
        assertArrayEquals(tokens, File(installDir(), "tokens.txt").readBytes())
        assertEquals(installDir().walkTopDown().filter { it.name.endsWith(".part") }.toList(), emptyList<File>())
        val asset = installed.assets.single()
        assertEquals("asset-0", asset.dir)
        assertEquals(listOf("enc.onnx", "dec.onnx", "tokens.txt"), asset.files.map { it.name })
        assertEquals(sha256(enc), "sha256-" + asset.files[0].sha256)
        assertEquals("Apache-2.0", asset.modelLicense?.spdx)
        assertEquals((enc.size + dec.size + tokens.size).toLong(), installed.totalBytes)
        assertEquals(42L, installed.installedAtEpochMillis)
        assertEquals(3, progress.last().fileCount)
        // Persisted: a fresh store over the same key-value storage sees it.
        assertEquals("example.model", models().all().single().packageId)
    }

    @Test
    fun aChecksumFailureOnALaterMemberRegistersNothingAndRemovesTheFiles() = runBlocking {
        decServed = ByteArray(dec.size) { 1 }
        val svc = service()
        assertThrows(ModelDownloadException::class.java) {
            runBlocking { svc.installModel(svc.prepareModelInstall("example.model"), 1L, licenseAccepted = true) }
        }
        assertTrue(svc.installedModels().isEmpty())
        assertTrue(models().all().isEmpty())
        assertFalse(File(modelsRoot, "example.model/1.0.0").exists())
    }

    @Test
    fun aNetworkFailureRegistersNothingAndRetryReusesFinishedMembers() = runBlocking {
        decStatus = 503
        val svc = service()
        val prepared = svc.prepareModelInstall("example.model")
        assertThrows(IOException::class.java) { runBlocking { svc.installModel(prepared, 1L, licenseAccepted = true) } }
        assertTrue(svc.installedModels().isEmpty())
        assertTrue(File(installDir(), "enc.onnx").isFile)
        assertFalse(File(installDir(), "tokens.txt").exists())

        decStatus = 200
        val before = synchronized(hits) { hits.count { it == "/files/enc.onnx" } }
        svc.installModel(prepared, 2L, licenseAccepted = true)
        assertEquals(before, synchronized(hits) { hits.count { it == "/files/enc.onnx" } })
        assertEquals(1, svc.installedModels().size)
    }

    @Test
    fun removeDeletesTheFilesAndTheRecord() = runBlocking {
        val svc = service()
        svc.installModel(svc.prepareModelInstall("example.model"), 1L, licenseAccepted = true)
        assertTrue(installDir().isDirectory)
        svc.removeModel("example.model")
        assertTrue(svc.installedModels().isEmpty())
        assertFalse(File(modelsRoot, "example.model").exists())
        assertTrue(models().all().isEmpty())
        assertThrows(IllegalArgumentException::class.java) { svc.removeModel("../etc") }
        Unit
    }

    @Test
    fun anUntrustedSignerNeedsExplicitApproval() = runBlocking {
        packageBytes = modelPackage(voucher = null)
        val svc = service()
        val prepared = svc.prepareModelInstall("example.model")
        assertFalse(prepared.verification.trusted)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { svc.installModel(prepared, 1L, licenseAccepted = true) }
        }
        assertTrue(svc.installedModels().isEmpty())
        svc.installModel(prepared, 1L, licenseAccepted = true, allowUntrustedSigner = true)
        assertEquals(1, svc.installedModels().size)
    }

    @Test
    fun aPackageWithANonModelAssetIsRefusedAtPrepare() {
        packageBytes = modelPackage(assetsJson(type = "brush"))
        val failure = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { service().prepareModelInstall("example.model") }
        }
        assertTrue(failure.message, failure.message!!.contains("brush"))
    }

    @Test
    fun aRevokedVersionIsRefusedAtPrepare() {
        revocations = """{"revocations":[{"id":"example.model","version":"1.0.0","reason":"bad weights"}]}"""
        val failure = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { service().prepareModelInstall("example.model") }
        }
        assertTrue(failure.message!!.contains("revoked"))
    }

    @Test
    fun revocationRecheckFlagsAndClearsAnInstalledModel() = runBlocking {
        val svc = service()
        svc.installModel(svc.prepareModelInstall("example.model"), 1L, licenseAccepted = true)
        assertTrue(svc.recheckRevocations().isEmpty())

        revocations = """{"revocations":[{"id":"example.model","version":"1.0.0","reason":"bad weights"}]}"""
        val flagged = svc.recheckRevocations().single()
        assertEquals("bad weights", flagged.revokedReason)
        assertTrue(svc.installedModels().single().revoked)
        // Files are kept until the user removes the model.
        assertTrue(installDir().isDirectory)
        assertNotNull(models().all().single().revokedReason)

        revocations = """{"revocations":[]}"""
        assertTrue(svc.recheckRevocations().isEmpty())
        assertFalse(svc.installedModels().single().revoked)
    }

    @Test
    fun anOlderVersionCannotReplaceANewerInstall() = runBlocking {
        val m = models()
        val svc = service(m)
        svc.installModel(svc.prepareModelInstall("example.model"), 1L, licenseAccepted = true)
        val newer = InstalledModel(
            packageId = "example.model", version = "2.0.0", repositoryUrl = "x", name = "n",
            assets = emptyList(),
        )
        m.directoryFor("example.model", "2.0.0").mkdirs()
        m.put(newer)
        assertThrows(IllegalArgumentException::class.java) { runBlocking { svc.prepareModelInstall("example.model") } }
        // Recording 2.0.0 deleted the 1.0.0 files.
        assertFalse(File(modelsRoot, "example.model/1.0.0").exists())
    }

    @Test
    fun theModelStoreRefusesPathsOutsideItsRoot() {
        val m = models()
        assertThrows(IllegalArgumentException::class.java) { m.directoryFor("../x", "1.0.0") }
        assertThrows(IllegalArgumentException::class.java) { m.directoryFor("example.model", "../1") }
        assertThrows(IllegalArgumentException::class.java) { m.remove("a/b") }
        assertTrue(m.directoryFor("example.model", "1.0.0").path.startsWith(modelsRoot.path))
    }
}
