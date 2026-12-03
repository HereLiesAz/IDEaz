package com.hereliesaz.ideaz.azphalt

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.net.URI

// On-device model packages (azphalt spec/extension-manifest.md, "assets", "Multi-file model bundles",
// "Model requirements", "Model license"). IDEaz installs and stores these only: it has no runtime
// for them and never loads or runs the weights.

/** The model asset types IDEaz stores. Others (`model`, `task`, `vosk-bundle`, every non-model type) are refused. */
val STORED_MODEL_ASSET_TYPES: Set<String> = setOf("onnx", "tflite", "litert", "sherpa-bundle")

/** Largest single member IDEaz will download, and the hard cap when a member declares no `byteSize`. */
const val MAX_MODEL_FILE_BYTES: Long = 4L * 1024 * 1024 * 1024

/** Largest sum of declared member sizes in one package. */
const val MAX_MODEL_PACKAGE_BYTES: Long = 8L * 1024 * 1024 * 1024

/** Most members (across all assets) one package may declare. */
const val MAX_MODEL_PACKAGE_FILES: Int = 64

private const val MAX_MODEL_NAME_LENGTH = 200
private const val PART_SUFFIX = ".part"
private val MODEL_CHECKSUM_RE = Regex("^sha256-[0-9a-f]{64}$")

/**
 * The model-specific `requirements` block. Purely informational here: IDEaz cannot run the model,
 * so nothing in it gates an install (see [AzphaltModelStoreService]).
 */
@Serializable
data class AzphaltModelRequirements(
    val runtime: String? = null,
    val formatVersion: String? = null,
    val quantization: String? = null,
    val accelerator: String? = null,
    val minRamMB: Long? = null,
)

/**
 * One member file of a model asset. Bundled when [path] is non-empty (read from the verified
 * payload), remote when [remoteUrl] is non-empty. A single-file asset is normalised into a
 * one-member list by [AzphaltModelAsset.members], with [name] taken from the path or URL.
 */
@Serializable
data class AzphaltModelFile(
    val name: String = "",
    val path: String = "",
    val remoteUrl: String = "",
    val checksum: String = "",
    val byteSize: Long = 0,
    val supportsRange: Boolean? = null,
) {
    val isRemote: Boolean get() = remoteUrl.isNotBlank()
    val isBundled: Boolean get() = path.isNotBlank()

    /** The lower-case hex digest of a well-formed `sha256-<hex>` [checksum], else null. */
    val sha256Hex: String? get() = checksum.takeIf { MODEL_CHECKSUM_RE.matches(it) }?.removePrefix("sha256-")
}

/** A model entry of a manifest's `assets`. Fields IDEaz does not use (`io`, `params`, `labels`, ...) are ignored. */
@Serializable
data class AzphaltModelAsset(
    val type: String,
    val role: String? = null,
    val path: String = "",
    val remoteUrl: String = "",
    val checksum: String = "",
    val byteSize: Long = 0,
    val files: List<AzphaltModelFile> = emptyList(),
    val requirements: AzphaltModelRequirements? = null,
    val modelLicense: AzphaltModelLicense? = null,
) {
    /** Every member: the `files` array when present, else the scalar `path`/`remoteUrl` as one member. */
    val members: List<AzphaltModelFile>
        get() = files.ifEmpty {
            if (path.isBlank() && remoteUrl.isBlank()) emptyList()
            else listOf(
                AzphaltModelFile(
                    name = if (remoteUrl.isNotBlank()) lastUrlSegment(remoteUrl) else path.substringAfterLast('/'),
                    path = path,
                    remoteUrl = remoteUrl,
                    checksum = checksum,
                    byteSize = byteSize,
                ),
            )
        }
}

private val modelAssetJson = Json { ignoreUnknownKeys = true }

private fun lastUrlSegment(url: String): String {
    val rawPath = runCatching { URI(url).rawPath }.getOrNull().orEmpty()
    return runCatching { java.net.URLDecoder.decode(rawPath.substringAfterLast('/'), "UTF-8") }.getOrDefault("")
}

/** Decodes every entry of a manifest's `assets`; throws [IllegalArgumentException] for one that is not an object with a `type`. */
fun parseModelAssets(assets: List<JsonElement>?): List<AzphaltModelAsset> =
    assets.orEmpty().mapIndexed { index, element ->
        try {
            modelAssetJson.decodeFromJsonElement(AzphaltModelAsset.serializer(), element)
        } catch (failure: Exception) {
            throw IllegalArgumentException("asset ${index + 1} is not a readable model asset: ${failure.message}", failure)
        }
    }

/**
 * A member name is a relative path of plain segments: no `..`, `.`, empty segment, leading `/`,
 * backslash, colon or control character, at most 200 characters, and not ending in `.part` (the
 * download's temporary suffix). This is the zip-slip guard for bundle members.
 */
fun isSafeModelFileName(name: String): Boolean =
    name.isNotEmpty() &&
        name.length <= MAX_MODEL_NAME_LENGTH &&
        !name.startsWith('/') &&
        name.none { it == '\\' || it == ':' || it.code < 0x20 || it.code == 0x7f } &&
        name.split('/').none { it.isEmpty() || it == "." || it == ".." } &&
        !name.endsWith(PART_SUFFIX, ignoreCase = true)

/** `https://` with a host and no userinfo; nothing else is ever fetched from a manifest. */
fun isPlainHttpsUrl(url: String): Boolean {
    val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
    return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank() && uri.rawUserInfo == null
}

/**
 * The file for [name] under [dir], refusing a name that is unsafe or whose resolved path leaves [dir]
 * (a second line of defence behind [isSafeModelFileName]).
 */
internal fun resolveModelFile(dir: File, name: String): File {
    require(isSafeModelFileName(name)) { "Unsafe model file name" }
    val resolved = File(dir, name)
    val base = dir.canonicalFile.toPath()
    require(resolved.canonicalFile.toPath().startsWith(base)) { "Model file $name resolves outside its directory" }
    return resolved
}

/** The payload entry a bundled member's `path` names: as written, else under `assets/` (the spec's `/assets`). */
internal fun bundledPayloadKey(path: String, listed: Set<String>): String? =
    listOf(path, "assets/$path").firstOrNull { it in listed && isSafePackagePath(it) }

private fun JsonElement?.isAbsentOrEmpty(): Boolean = when (this) {
    null, is JsonNull -> true
    is JsonArray -> isEmpty()
    is JsonObject -> isEmpty()
    else -> false
}

/**
 * Why this package cannot be installed as a model package, or null when it can. Checks, in order:
 * kind and absence of code blocks, every asset a stored model type, member count, and per member the
 * name guard, duplicates, exactly one source, https without userinfo and a `sha256-<hex>` checksum
 * for a remote member, a bundled member present in the signed `files` map, and the size caps.
 */
fun modelPackageProblem(manifest: AzphaltManifest): String? {
    if (manifest.kind != "asset") return "is not an asset package (kind ${manifest.kind})"
    if (manifest.entry != null || manifest.runtime != null || manifest.app != null || manifest.mcp != null ||
        manifest.llm != null || !manifest.capabilities.isAbsentOrEmpty()
    ) {
        return "carries code or app blocks; IDEaz installs only plain model files"
    }
    val assets = try {
        parseModelAssets(manifest.assets)
    } catch (failure: IllegalArgumentException) {
        return failure.message
    }
    if (assets.isEmpty()) return "declares no assets"
    assets.firstOrNull { it.type !in STORED_MODEL_ASSET_TYPES }?.let {
        return "carries a ${it.type} asset; IDEaz stores only ${STORED_MODEL_ASSET_TYPES.joinToString(", ")} models"
    }
    val total = assets.sumOf { it.members.size }
    if (total == 0) return "declares no model files"
    if (total > MAX_MODEL_PACKAGE_FILES) return "declares $total files; the limit is $MAX_MODEL_PACKAGE_FILES"
    var declaredBytes = 0L
    for ((index, asset) in assets.withIndex()) {
        val label = "asset ${index + 1} (${asset.type})"
        val members = asset.members
        if (members.isEmpty()) return "$label declares no files"
        val seen = mutableSetOf<String>()
        for (member in members) {
            val name = member.name
            if (!isSafeModelFileName(name)) return "$label has an unsafe file name: ${name.take(60).ifEmpty { "(empty)" }}"
            if (!seen.add(name.lowercase())) return "$label lists $name more than once"
            when {
                member.isRemote && member.isBundled -> return "$label file $name is both bundled and remote"
                !member.isRemote && !member.isBundled -> return "$label file $name has neither a path nor a remoteUrl"
                member.isRemote -> {
                    if (!isPlainHttpsUrl(member.remoteUrl)) return "$label file $name is not a plain https:// download"
                    if (member.sha256Hex == null) return "$label file $name has no sha256-<hex> checksum"
                }
                else -> if (bundledPayloadKey(member.path, manifest.files.keys) == null) {
                    return "$label file $name names ${member.path}, which the signed manifest does not list"
                }
            }
            if (member.byteSize < 0) return "$label file $name declares a negative size"
            if (member.byteSize > MAX_MODEL_FILE_BYTES) return "$label file $name is larger than ${formatBytes(MAX_MODEL_FILE_BYTES)}"
            declaredBytes += member.byteSize
        }
        // A file may not also be a directory ("a" and "a/b"): one of them could not be written.
        val lowered = seen.toList()
        if (lowered.any { a -> lowered.any { b -> b.startsWith("$a/") } }) return "$label has a file that is also a folder"
    }
    if (declaredBytes > MAX_MODEL_PACKAGE_BYTES) return "totals ${formatBytes(declaredBytes)}; the limit is ${formatBytes(MAX_MODEL_PACKAGE_BYTES)}"
    return null
}
