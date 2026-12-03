package com.hereliesaz.ideaz.azphalt

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AzphaltModelAssetsTest {
    private val sum = "sha256-" + "a".repeat(64)
    private val url = "https://models.example.com/m/model.onnx"

    private fun manifest(
        assets: String?,
        kind: String = "asset",
        files: Map<String, String> = mapOf("LICENSE" to sum),
        extra: Map<String, String> = emptyMap(),
    ): AzphaltManifest {
        val assetsJson = assets?.let { ""","assets":$it""" }.orEmpty()
        val extraJson = extra.entries.joinToString("") { ""","${it.key}":${it.value}""" }
        val filesJson = files.entries.joinToString(",") { "\"${it.key}\":\"${it.value}\"" }
        return Json { ignoreUnknownKeys = true }.decodeFromString(
            """{"azphalt":"0.1","id":"example.model","name":"Example","version":"1.0.0","kind":"$kind",
               "license":"MIT","compat":">=0.1","files":{$filesJson}$assetsJson$extraJson}""",
        )
    }

    private fun remote(name: String = "model.onnx", remoteUrl: String = url, checksum: String = sum, size: String = "10") =
        """{"name":"$name","remoteUrl":"$remoteUrl","checksum":"$checksum","byteSize":$size}"""

    private fun bundle(vararg members: String, type: String = "sherpa-bundle", extra: String = "") =
        """[{"type":"$type","role":"speech-to-text","path":"","files":[${members.joinToString(",")}]$extra}]"""

    private fun problem(assets: String?, kind: String = "asset", files: Map<String, String> = mapOf("LICENSE" to sum)) =
        modelPackageProblem(manifest(assets, kind, files))

    @Test
    fun singleRemoteFileBecomesOneMember() {
        val assets = """[{"type":"onnx","role":"depth","path":"","remoteUrl":"$url","checksum":"$sum","byteSize":16777216,
            "io":{"inputs":[{"name":"image","shape":[1,3,256,256]}]},"modelLicense":{"spdx":"MIT","commercialUse":true},
            "requirements":{"runtime":"onnxruntime","formatVersion":">=17","quantization":"int8","accelerator":"cpu","minRamMB":512}}]"""
        assertNull(problem(assets))
        val parsed = parseModelAssets(manifest(assets).assets).single()
        val member = parsed.members.single()
        assertEquals("model.onnx", member.name)
        assertTrue(member.isRemote)
        assertEquals(16777216L, member.byteSize)
        assertEquals("a".repeat(64), member.sha256Hex)
        assertEquals("depth", parsed.role)
        assertEquals("MIT", parsed.modelLicense?.spdx)
        assertEquals(512L, parsed.requirements?.minRamMB)
        assertEquals("int8", parsed.requirements?.quantization)
        assertEquals("onnxruntime runtime, format >=17, int8, CPU, 512 MB memory", parsed.requirements?.modelSummary())
    }

    @Test
    fun singleBundledFileUsesItsPathAsName() {
        val assets = """[{"type":"tflite","path":"assets/net/model.tflite"}]"""
        assertNull(problem(assets, files = mapOf("LICENSE" to sum, "assets/net/model.tflite" to sum)))
        val member = parseModelAssets(manifest(assets).assets).single().members.single()
        assertEquals("model.tflite", member.name)
        assertTrue(member.isBundled)
    }

    @Test
    fun multiFileBundleMixesRemoteAndBundledMembers() {
        val assets = bundle(
            remote("encoder.onnx"),
            remote("decoder.onnx", "https://cdn.example.com/dec.onnx"),
            """{"name":"tokens.txt","path":"assets/tokens.txt"}""",
            """{"name":"conf/extra.json","path":"conf/extra.json"}""",
        )
        val files = mapOf("LICENSE" to sum, "assets/tokens.txt" to sum, "assets/conf/extra.json" to sum)
        assertNull(problem(assets, files = files))
        val members = parseModelAssets(manifest(assets, files = files).assets).single().members
        assertEquals(listOf("encoder.onnx", "decoder.onnx", "tokens.txt", "conf/extra.json"), members.map { it.name })
    }

    @Test
    fun bundledPathResolvesAsWrittenOrUnderAssets() {
        assertEquals("a/b.txt", bundledPayloadKey("a/b.txt", setOf("a/b.txt", "assets/a/b.txt")))
        assertEquals("assets/b.txt", bundledPayloadKey("b.txt", setOf("assets/b.txt")))
        assertNull(bundledPayloadKey("b.txt", setOf("other")))
        assertNull(bundledPayloadKey("../b.txt", setOf("../b.txt")))
    }

    @Test
    fun refusesWhatIsNotAModelPackage() {
        val ok = bundle(remote())
        assertTrue(problem(ok, kind = "llm")!!.contains("not an asset package"))
        assertTrue(problem(null)!!.contains("no assets"))
        assertTrue(problem("[]")!!.contains("no assets"))
        for (type in listOf("brush", "font", "model", "task", "vosk-bundle", "audio")) {
            assertTrue(type, problem(bundle(remote(), type = type))!!.contains("carries a $type asset"))
        }
        assertTrue(problem("""[{"type":"onnx"}]""")!!.contains("no model files"))
        assertTrue(problem("""["onnx"]""")!!.contains("not a readable model asset"))
        assertTrue(problem("""[{"role":"x"}]""")!!.contains("not a readable model asset"))
        assertTrue(modelPackageProblem(manifest(ok, extra = mapOf("entry" to """{"main":"x.js"}""")))!!.contains("code"))
        assertTrue(modelPackageProblem(manifest(ok, extra = mapOf("runtime" to """{}""")))!!.contains("code"))
        assertTrue(modelPackageProblem(manifest(ok, extra = mapOf("capabilities" to """["canvas"]""")))!!.contains("code"))
        assertNull(modelPackageProblem(manifest(ok, extra = mapOf("capabilities" to "[]"))))
    }

    @Test
    fun remoteMembersNeedHttpsWithoutUserinfoAndAChecksum() {
        assertTrue(problem(bundle(remote(remoteUrl = "http://models.example.com/m.onnx")))!!.contains("https"))
        assertTrue(problem(bundle(remote(remoteUrl = "https://user:pw@models.example.com/m.onnx")))!!.contains("https"))
        assertTrue(problem(bundle(remote(remoteUrl = "https://tok@models.example.com/m.onnx")))!!.contains("https"))
        assertTrue(problem(bundle(remote(remoteUrl = "ftp://models.example.com/m.onnx")))!!.contains("https"))
        assertTrue(problem(bundle(remote(remoteUrl = "file:///etc/passwd")))!!.contains("https"))
        assertTrue(problem(bundle(remote(checksum = "")))!!.contains("checksum"))
        assertTrue(problem(bundle(remote(checksum = "sha256-" + "A".repeat(64))))!!.contains("checksum"))
        assertTrue(problem(bundle(remote(checksum = "sha256:" + "a".repeat(64))))!!.contains("checksum"))
        assertTrue(problem(bundle(remote(checksum = "sha256-abc")))!!.contains("checksum"))
        assertTrue(problem(bundle(remote(checksum = "md5-" + "a".repeat(32))))!!.contains("checksum"))
    }

    @Test
    fun aMemberHasExactlyOneSource() {
        val both = """{"name":"a.onnx","path":"a.onnx","remoteUrl":"$url","checksum":"$sum"}"""
        val neither = """{"name":"a.onnx"}"""
        assertTrue(problem(bundle(both), files = mapOf("LICENSE" to sum, "a.onnx" to sum))!!.contains("both bundled and remote"))
        assertTrue(problem(bundle(neither))!!.contains("neither"))
    }

    @Test
    fun bundledMembersMustBeListedInTheSignedFiles() {
        val member = """{"name":"tokens.txt","path":"assets/tokens.txt"}"""
        assertTrue(problem(bundle(member))!!.contains("does not list"))
        assertNull(problem(bundle(member), files = mapOf("LICENSE" to sum, "assets/tokens.txt" to sum)))
    }

    @Test
    fun nameGuardRefusesTraversalAndOddNames() {
        for (bad in listOf(
            "../x", "a/../x", "a/..", "..", ".", "a/./b", "/abs", "/", "a//b", "a/", "", "a\\b", "..\\x", "C:\\x", "c:x", "a:b",
            "x".repeat(201), "a\u0000b", "a\nb", "model.part", "dir/model.PART",
        )) {
            assertFalse("expected unsafe: ${bad.take(20)}", isSafeModelFileName(bad))
            val problem = problem(bundle(remote(name = bad.replace("\\", "\\\\").replace("\u0000", "\\u0000").replace("\n", "\\n"))))
            assertNotNull("package with name ${bad.take(20)} must be refused", problem)
        }
        for (good in listOf("a.onnx", "dir/b.txt", "a/b/c.bin", "x".repeat(200), "model-v1.2_int8.onnx", ".hidden", "a b.txt")) {
            assertTrue("expected safe: ${good.take(20)}", isSafeModelFileName(good))
        }
    }

    @Test
    fun refusesUnsafeNameInUrlDerivedSingleFile() {
        // The member name of a scalar asset comes from the URL's last path segment.
        assertTrue(problem("""[{"type":"onnx","remoteUrl":"https://h.example/dir/","checksum":"$sum"}]""")!!.contains("unsafe file name"))
        assertTrue(problem("""[{"type":"onnx","remoteUrl":"https://h.example/..%2Fx","checksum":"$sum"}]""")!!.contains("unsafe file name"))
    }

    @Test
    fun refusesDuplicatesIncludingCaseAndFileFolderClashes() {
        assertTrue(problem(bundle(remote("a.onnx"), remote("a.onnx", "https://c.example/b")))!!.contains("more than once"))
        assertTrue(problem(bundle(remote("a.onnx"), remote("A.ONNX", "https://c.example/b")))!!.contains("more than once"))
        assertTrue(problem(bundle(remote("a"), remote("a/b", "https://c.example/b")))!!.contains("also a folder"))
        // The same name in different assets does not clash: each asset has its own directory.
        val twoAssets = """[{"type":"onnx","files":[${remote("a.onnx")}]},{"type":"tflite","files":[${remote("a.onnx")}]}]"""
        assertNull(problem(twoAssets))
    }

    @Test
    fun enforcesSizeAndCountCaps() {
        assertTrue(problem(bundle(remote(size = "-1")))!!.contains("negative"))
        assertTrue(problem(bundle(remote(size = "${MAX_MODEL_FILE_BYTES + 1}")))!!.contains("larger than"))
        assertNull(problem(bundle(remote(size = "$MAX_MODEL_FILE_BYTES"))))
        assertNull(problem(bundle(remote(size = "0"))))
        val threeGiB = 3L * 1024 * 1024 * 1024
        val tooMuch = bundle(remote("a", size = "$threeGiB"), remote("b", "https://c.example/b", size = "$threeGiB"), remote("c", "https://c.example/c", size = "$threeGiB"))
        assertTrue(problem(tooMuch)!!.contains("limit"))
        val many = bundle(*Array(MAX_MODEL_PACKAGE_FILES + 1) { remote("f$it.bin", "https://c.example/$it") })
        assertTrue(problem(many)!!.contains("limit"))
        val atLimit = bundle(*Array(MAX_MODEL_PACKAGE_FILES) { remote("f$it.bin", "https://c.example/$it") })
        assertNull(problem(atLimit))
    }

    @Test
    fun parseModelAssetsRejectsNonObjects() {
        val elements = Json.parseToJsonElement("""["x"]""").jsonArray.toList()
        assertThrows(IllegalArgumentException::class.java) { parseModelAssets(elements) }
        assertTrue(parseModelAssets(null).isEmpty())
    }

    @Test
    fun plainHttpsUrlCheck() {
        assertTrue(isPlainHttpsUrl("https://h.example/x"))
        assertTrue(isPlainHttpsUrl("HTTPS://h.example/x"))
        assertFalse(isPlainHttpsUrl("http://h.example/x"))
        assertFalse(isPlainHttpsUrl("https://u@h.example/x"))
        assertFalse(isPlainHttpsUrl("https:///x"))
        assertFalse(isPlainHttpsUrl("not a url"))
    }

    @Test
    fun resolveModelFileStaysInsideTheDirectory() {
        val dir = java.nio.file.Files.createTempDirectory("models").toFile()
        try {
            assertEquals(File(dir, "a/b.bin"), resolveModelFile(dir, "a/b.bin"))
            assertThrows(IllegalArgumentException::class.java) { resolveModelFile(dir, "../x") }
            assertThrows(IllegalArgumentException::class.java) { resolveModelFile(dir, "/etc/passwd") }
            assertThrows(IllegalArgumentException::class.java) { resolveModelFile(dir, "a/../../x") }
        } finally {
            dir.deleteRecursively()
        }
    }
}
