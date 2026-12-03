package com.hereliesaz.ideaz.azphalt

import com.hereliesaz.ideaz.utils.GithubSecretBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.util.Base64
import java.util.concurrent.TimeUnit

/** A non-2xx GitHub answer. The body is not kept: it can echo request content. */
class SandboxGitHubException(val status: Int, message: String) : RuntimeException(message)

data class SandboxRepoInfo(val isPrivate: Boolean, val defaultBranch: String)

/** A workflow run, from the fields the host reads. */
data class SandboxWorkflowRun(
    val id: Long,
    val displayTitle: String,
    val headSha: String,
    val status: String,
    val conclusion: String?,
)

data class SandboxArtifact(val id: Long, val name: String, val sizeInBytes: Long, val expired: Boolean)

/**
 * The few GitHub REST calls a sandbox needs (the reference host's `github.ts`, `install.ts` and
 * `run.ts`), behind an interface so the orchestration is tested without a network. The token is
 * sent only to the API host, never to the artifact download's redirect target.
 */
interface SandboxGitHub {
    /** The authenticated user's login. */
    suspend fun login(): String

    /** The repository, or null when it does not exist. */
    suspend fun repo(owner: String, repo: String): SandboxRepoInfo?

    /** Creates a private, initialised repository under [owner] (the user, or an organisation). */
    suspend fun createPrivateRepo(owner: String, name: String, description: String, asUser: Boolean): SandboxRepoInfo

    /** One Git Data commit of [files] on top of [branch], so a package lands atomically. */
    suspend fun commitFiles(owner: String, repo: String, branch: String, files: Map<String, ByteArray>, message: String)

    /** Stores [value] as the Actions secret [name], sealed to the repository's key. */
    suspend fun putSecret(owner: String, repo: String, name: String, value: String)

    suspend fun dispatch(owner: String, repo: String, workflowFile: String, ref: String, taskInput: String)

    /** Recent `workflow_dispatch` runs of [workflowFile], newest first. */
    suspend fun dispatchRuns(owner: String, repo: String, workflowFile: String): List<SandboxWorkflowRun>

    /** `output.text` of the first check run named [checkName] on [headSha]. */
    suspend fun checkRunText(owner: String, repo: String, headSha: String, checkName: String): String?

    suspend fun artifacts(owner: String, repo: String, runId: Long): List<SandboxArtifact>

    /** The artifact's zip, refused above [maxBytes] before it is read in full. */
    suspend fun downloadArtifact(owner: String, repo: String, artifactId: Long, maxBytes: Long): ByteArray
}

/**
 * [SandboxGitHub] over OkHttp. Redirects are followed by hand so the Authorization header goes to
 * the API host alone: the zip endpoint answers with a redirect to signed storage, which wants no
 * credentials and must not receive ours.
 *
 * @param apiBase `https://api.github.com`, or a GitHub Enterprise API root.
 * @param allowPlainHttp tests only: MockWebServer speaks plain HTTP.
 */
class OkHttpSandboxGitHub(
    private val token: String,
    private val apiBase: String = "https://api.github.com",
    private val http: OkHttpClient = defaultClient,
    private val allowPlainHttp: Boolean = false,
) : SandboxGitHub {
    private val json = Json { ignoreUnknownKeys = true }

    init {
        require(token.isNotBlank()) { "A GitHub token is required" }
        require(allowPlainHttp || apiBase.startsWith("https://", ignoreCase = true)) { "The GitHub API base must use HTTPS" }
    }

    private fun repoPath(owner: String, repo: String) = "/repos/${seg(owner)}/${seg(repo)}"

    private fun apiRequest(method: String, path: String, body: JsonElement?): Request {
        val builder = Request.Builder()
            .url((apiBase.trimEnd('/') + path).toHttpUrl())
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
        val requestBody = when {
            body != null -> body.toString().toRequestBody(JSON_MEDIA)
            method == "GET" -> null
            // A body-less PUT/POST/PATCH still needs a (possibly empty) body object in OkHttp.
            else -> ByteArray(0).toRequestBody(null)
        }
        return builder.method(method, requestBody).build()
    }

    /** One JSON call. Throws [SandboxGitHubException] on any non-2xx answer; null for an empty body. */
    private suspend fun call(method: String, path: String, body: JsonElement? = null): JsonElement? =
        withContext(Dispatchers.IO) {
            http.newCall(apiRequest(method, path, body)).execute().use { response ->
                if (!response.isSuccessful) {
                    throw SandboxGitHubException(response.code, "$method $path: HTTP ${response.code}")
                }
                val text = response.body.source().let { source ->
                    source.request(MAX_JSON_BYTES + 1)
                    check(source.buffer.size <= MAX_JSON_BYTES) { "GitHub's answer to $method $path is too large" }
                    source.buffer.readUtf8()
                }
                if (text.isBlank()) null else json.parseToJsonElement(text)
            }
        }

    private suspend fun obj(method: String, path: String, body: JsonElement? = null): JsonObject =
        call(method, path, body) as? JsonObject ?: throw SandboxGitHubException(502, "$method $path: unexpected answer")

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    private fun JsonObject.sub(key: String): JsonObject? = this[key] as? JsonObject

    private fun repoInfo(o: JsonObject) = SandboxRepoInfo(
        isPrivate = (o["private"] as? JsonPrimitive)?.booleanOrNull == true,
        defaultBranch = o.str("default_branch") ?: "main",
    )

    override suspend fun login(): String = obj("GET", "/user").str("login") ?: throw SandboxGitHubException(502, "GET /user: no login")

    override suspend fun repo(owner: String, repo: String): SandboxRepoInfo? =
        try {
            repoInfo(obj("GET", repoPath(owner, repo)))
        } catch (e: SandboxGitHubException) {
            if (e.status == 404) null else throw e
        }

    override suspend fun createPrivateRepo(owner: String, name: String, description: String, asUser: Boolean): SandboxRepoInfo {
        val path = if (asUser) "/user/repos" else "/orgs/${seg(owner)}/repos"
        val created = obj(
            "POST", path,
            buildJsonObject {
                put("name", name)
                put("private", true)
                put("auto_init", true)
                put("description", description)
            },
        )
        return repoInfo(created).copy(isPrivate = true, defaultBranch = created.str("default_branch")?.ifBlank { null } ?: "main")
    }

    override suspend fun commitFiles(owner: String, repo: String, branch: String, files: Map<String, ByteArray>, message: String) {
        val base = repoPath(owner, repo) + "/git"
        val ref = obj("GET", "$base/ref/heads/${seg(branch)}")
        val parentSha = ref.sub("object")?.str("sha") ?: throw SandboxGitHubException(502, "no sha for $branch")
        val parent = obj("GET", "$base/commits/$parentSha")
        val parentTree = parent.sub("tree")?.str("sha") ?: throw SandboxGitHubException(502, "no tree for $parentSha")
        val entries = files.map { (path, bytes) ->
            val blob = obj(
                "POST", "$base/blobs",
                buildJsonObject {
                    put("content", Base64.getEncoder().encodeToString(bytes))
                    put("encoding", "base64")
                },
            )
            val sha = blob.str("sha") ?: throw SandboxGitHubException(502, "no sha for blob $path")
            buildJsonObject {
                put("path", path)
                put("mode", if (path.endsWith(".sh")) "100755" else "100644")
                put("type", "blob")
                put("sha", sha)
            }
        }
        val tree = obj(
            "POST", "$base/trees",
            buildJsonObject {
                put("base_tree", parentTree)
                put("tree", JsonArray(entries))
            },
        )
        val treeSha = tree.str("sha") ?: throw SandboxGitHubException(502, "no tree sha")
        val commit = obj(
            "POST", "$base/commits",
            buildJsonObject {
                put("message", message)
                put("tree", treeSha)
                put("parents", buildJsonArray { add(JsonPrimitive(parentSha)) })
            },
        )
        val commitSha = commit.str("sha") ?: throw SandboxGitHubException(502, "no commit sha")
        call("PATCH", "$base/refs/heads/${seg(branch)}", buildJsonObject { put("sha", commitSha) })
    }

    override suspend fun putSecret(owner: String, repo: String, name: String, value: String) {
        val key = obj("GET", repoPath(owner, repo) + "/actions/secrets/public-key")
        val publicKey = key.str("key") ?: throw SandboxGitHubException(502, "no repository key")
        val keyId = key.str("key_id") ?: throw SandboxGitHubException(502, "no repository key id")
        val sealed = GithubSecretBox.seal(value.toByteArray(Charsets.UTF_8), Base64.getDecoder().decode(publicKey))
        call(
            "PUT", repoPath(owner, repo) + "/actions/secrets/${seg(name)}",
            buildJsonObject {
                put("encrypted_value", Base64.getEncoder().encodeToString(sealed))
                put("key_id", keyId)
            },
        )
    }

    override suspend fun dispatch(owner: String, repo: String, workflowFile: String, ref: String, taskInput: String) {
        call(
            "POST", repoPath(owner, repo) + "/actions/workflows/${seg(workflowFile)}/dispatches",
            buildJsonObject {
                put("ref", ref)
                put("inputs", buildJsonObject { put("task", taskInput) })
            },
        )
    }

    override suspend fun dispatchRuns(owner: String, repo: String, workflowFile: String): List<SandboxWorkflowRun> {
        val runs = obj(
            "GET",
            repoPath(owner, repo) + "/actions/workflows/${seg(workflowFile)}/runs?event=workflow_dispatch&per_page=30",
        )
        return (runs["workflow_runs"] as? JsonArray).orEmpty().mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            SandboxWorkflowRun(
                id = (o["id"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null,
                displayTitle = o.str("display_title").orEmpty(),
                headSha = o.str("head_sha").orEmpty(),
                status = o.str("status").orEmpty(),
                conclusion = o.str("conclusion"),
            )
        }
    }

    override suspend fun checkRunText(owner: String, repo: String, headSha: String, checkName: String): String? {
        val checks = obj(
            "GET",
            repoPath(owner, repo) + "/commits/${seg(headSha)}/check-runs?check_name=${seg(checkName)}",
        )
        val first = (checks["check_runs"] as? JsonArray)?.firstOrNull() as? JsonObject
        return first?.sub("output")?.str("text")
    }

    override suspend fun artifacts(owner: String, repo: String, runId: Long): List<SandboxArtifact> {
        val body = obj("GET", repoPath(owner, repo) + "/actions/runs/$runId/artifacts")
        return (body["artifacts"] as? JsonArray).orEmpty().mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            SandboxArtifact(
                id = (o["id"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null,
                name = o.str("name").orEmpty(),
                sizeInBytes = (o["size_in_bytes"] as? JsonPrimitive)?.longOrNull ?: 0L,
                expired = (o["expired"] as? JsonPrimitive)?.booleanOrNull == true,
            )
        }
    }

    override suspend fun downloadArtifact(owner: String, repo: String, artifactId: Long, maxBytes: Long): ByteArray =
        withContext(Dispatchers.IO) {
            var request = apiRequest("GET", repoPath(owner, repo) + "/actions/artifacts/$artifactId/zip", null)
            for (hop in 0..MAX_REDIRECTS) {
                val next: Request = http.newCall(request).execute().use { response ->
                    if (response.isRedirect) {
                        val location = response.header("Location") ?: error("redirect without a Location")
                        val target = response.request.url.resolve(location) ?: error("unreadable redirect target")
                        check(target.isHttps || allowPlainHttp) { "the artifact redirect is not https" }
                        // No Authorization header: the signed URL carries its own authority.
                        return@use Request.Builder().url(target).header("Accept", "application/octet-stream").build()
                    }
                    if (!response.isSuccessful) {
                        throw SandboxGitHubException(response.code, "GET artifact $artifactId: HTTP ${response.code}")
                    }
                    val body = response.body
                    val declared = body.contentLength()
                    check(declared <= maxBytes) { "download is $declared bytes; the limit is $maxBytes" }
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(64 * 1024)
                    body.byteStream().use { input ->
                        while (true) {
                            val n = input.read(buffer)
                            if (n == -1) break
                            check(out.size() + n <= maxBytes) { "download is over the limit of $maxBytes bytes" }
                            out.write(buffer, 0, n)
                        }
                    }
                    return@withContext out.toByteArray()
                }
                request = next
            }
            error("too many redirects downloading the artifact")
        }

    companion object {
        private val JSON_MEDIA = "application/json".toMediaType()
        private const val MAX_JSON_BYTES = 8L * 1024 * 1024
        private const val MAX_REDIRECTS = 3

        /** A path segment, percent-encoded like `encodeURIComponent` (a branch's `/` becomes `%2F`). */
        internal fun seg(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

        private val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(2, TimeUnit.MINUTES)
                .build()
        }
    }
}
