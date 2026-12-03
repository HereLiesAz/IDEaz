package com.hereliesaz.ideaz.azphalt

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/** What the disclosure panel says for an asset whose manifest has no `modelLicense`. */
const val NO_MODEL_LICENSE_DECLARED: String = "No model license declared"

/** Where a model install is: the file being fetched (1-based [fileIndex] of [fileCount]) and its byte progress. */
data class ModelInstallProgress(
    val file: String,
    val fileIndex: Int,
    val fileCount: Int,
    val bytes: Long,
    /** The expected size of [file], or 0 when it is not known. */
    val total: Long,
)

/** A verified `kind: "asset"` model package IDEaz can store, ready for its license-first disclosure panel. */
data class AzphaltPreparedModelInstall(
    val repositoryUrl: String,
    val detail: AzphaltPackageDetail,
    val version: String,
    val verification: AzphaltPackageVerification,
    val assets: List<AzphaltModelAsset>,
    /**
     * Set when a declared `minRamMB` exceeds what this device reports. Informational: IDEaz cannot
     * run the model whatever the device is, so this never blocks the install.
     */
    val requirementsProblem: String? = null,
) {
    val manifest: AzphaltManifest get() = verification.packageContents.manifest

    /** The license of each asset, in order; null where the manifest declares none ([NO_MODEL_LICENSE_DECLARED]). */
    val licenses: List<AzphaltModelLicense?> get() = assets.map { it.modelLicense }

    val allLicensesDeclared: Boolean get() = assets.all { it.modelLicense != null }

    private val members: List<AzphaltModelFile> get() = assets.flatMap { it.members }

    /** Bytes fetched from model hosts, by the sizes the manifest declares (advisory). */
    val downloadBytes: Long get() = members.filter { it.isRemote }.sumOf { it.byteSize }

    /** False when some remote member declares no size, so [downloadBytes] is a lower bound. */
    val downloadSizeKnown: Boolean get() = members.filter { it.isRemote }.all { it.byteSize > 0 }

    /** Bytes of members copied out of the verified package. */
    val bundledBytes: Long
        get() = members.filter { it.isBundled }.sumOf {
            bundledPayloadKey(it.path, manifest.files.keys)?.let { key -> verification.packageContents.payload[key]?.size?.toLong() } ?: 0L
        }

    val totalBytes: Long get() = downloadBytes + bundledBytes

    val fileCount: Int get() = members.size
}

/** The requirements in one line, or null when nothing is declared. Informational only. */
fun AzphaltModelRequirements.modelSummary(): String? = listOfNotNull(
    runtime?.takeIf(String::isNotBlank)?.let { "$it runtime" },
    formatVersion?.takeIf(String::isNotBlank)?.let { "format $it" },
    quantization?.takeIf(String::isNotBlank),
    accelerator?.takeIf(String::isNotBlank)?.let { if (it.equals("cpu", ignoreCase = true)) "CPU" else it.uppercase() },
    minRamMB?.let { "$it MB memory" },
).takeIf { it.isNotEmpty() }?.joinToString(", ")

/** Why a declared `minRamMB` exceeds [deviceRamMB], or null when it fits or either is unknown. */
fun modelRequirementsProblem(assets: List<AzphaltModelAsset>, deviceRamMB: Long?): String? {
    deviceRamMB ?: return null
    val needed = assets.mapNotNull { it.requirements?.minRamMB }.maxOrNull() ?: return null
    return if (needed > deviceRamMB) "needs $needed MB of memory; this device reports $deviceRamMB MB" else null
}

/**
 * Install-and-store service for on-device model packages: search, prepare (download the `.azp`,
 * verify it and run the same trust, revocation, publisher-change, compat and downgrade checks as
 * [AzphaltLlmStoreService]), install (license accepted, every member fetched and checksum-verified
 * before anything is recorded) and remove. Nothing here loads or runs a model.
 */
class AzphaltModelStoreService(
    private val repository: AzphaltRepositoryClient,
    private val verifier: AzphaltPackageVerifier,
    private val models: InstalledModelStore,
    private val downloader: ModelDownloader = ModelDownloader(),
    /** The trust root per repository URL; compiled in, never read from the repository itself. */
    private val trustedKeysFor: (String) -> List<AzphaltSigningKey> = { AzphaltLlmStoreService.trustedKeys(it) },
    /** This device's memory in MB, or null when unknown (then no requirement is flagged). */
    private val deviceRamMB: () -> Long? = { null },
) {
    suspend fun searchModels(query: String = ""): List<AzphaltPackageSummary> =
        repository.searchModels(query).packages.distinctBy { it.id }

    fun installedModels(): List<InstalledModel> = models.all()

    suspend fun revocations(): List<AzphaltRevocation> = repository.revocations()

    suspend fun prepareModelInstall(packageId: String, requestedVersion: String? = null): AzphaltPreparedModelInstall {
        val detail = repository.detail(packageId)
        require(detail.kind == "asset") { "Azphalt model package ${detail.id} must be kind asset" }
        requireTargetsIdeaz(detail.id, detail.targetApps)
        val version = requestedVersion?.let(AzphaltRepositoryClient::requireVersion) ?: detail.latest ?: detail.version
        requireNotRevoked(detail.id, version)
        val bytes = repository.download(detail.id, version)
        val keys = trustedKeysFor(repository.repositoryUrl)
        val verification = withContext(Dispatchers.Default) { verifier.verify(bytes, keys) }
        val manifest = verification.packageContents.manifest
        require(manifest.id == detail.id) { "Downloaded package id ${manifest.id} does not match repository package ${detail.id}" }
        require(manifest.kind == "asset") { "Downloaded package ${manifest.id} is kind ${manifest.kind}" }
        require(verification.packageContents.signed || verification.pinnedPublisherKey == null) {
            "${manifest.id} was signed by its publisher before; this unsigned version is refused"
        }
        requireNotDowngrade(manifest.id, models.all().firstOrNull { it.packageId == manifest.id }?.version, manifest.version)
        require(manifest.version == version) { "Downloaded package version ${manifest.version} does not match requested version $version" }
        requireTargetsIdeaz(manifest.id, manifest.targetApps)
        val compat = azphaltCompatSatisfies(manifest.compat)
        require(compat != null) { "Package ${manifest.id} has invalid Azphalt compat expression ${manifest.compat}" }
        require(compat) { "Package ${manifest.id} requires Azphalt host ${manifest.compat}; IDEaz implements $IDEAZ_AZPHALT_API_VERSION" }
        // The signed manifest decides, not the repository's summary of it.
        modelPackageProblem(manifest)?.let { throw IllegalArgumentException("${manifest.name} $it") }
        val assets = parseModelAssets(manifest.assets)
        return AzphaltPreparedModelInstall(
            repositoryUrl = repository.repositoryUrl,
            detail = detail,
            version = version,
            verification = verification,
            assets = assets,
            requirementsProblem = modelRequirementsProblem(assets, deviceRamMB()),
        )
    }

    /**
     * Fetches every member (remote ones over https, resumable, each checked against its manifest
     * checksum; bundled ones copied from the verified package), and only when all are in place records
     * the install. [licenseAccepted] must be true: the user has seen the license disclosure. A member
     * already on disk with the right digest is reused, so retrying after a failure re-fetches only
     * what is missing. A failure registers nothing; a checksum or size failure also removes the files
     * of a version that was not installed before.
     */
    suspend fun installModel(
        prepared: AzphaltPreparedModelInstall,
        nowEpochMillis: Long,
        licenseAccepted: Boolean,
        allowUntrustedSigner: Boolean = false,
        allowPublisherChange: Boolean = false,
        onProgress: (ModelInstallProgress) -> Unit = {},
    ): InstalledModel {
        require(licenseAccepted) { "The model license must be accepted before ${prepared.detail.name} is installed" }
        requireNotRevoked(prepared.detail.id, prepared.version)
        requireApproved(prepared, allowUntrustedSigner, allowPublisherChange)
        val verification = prepared.verification
        val contents = verification.packageContents
        val manifest = contents.manifest
        modelPackageProblem(manifest)?.let { throw IllegalArgumentException("${manifest.name} $it") }

        val versionDir = models.directoryFor(manifest.id, manifest.version)
        val fileCount = prepared.fileCount
        var fileIndex = 0
        val installedAssets = try {
            prepared.assets.mapIndexed { assetIndex, asset ->
                val dirName = "asset-$assetIndex"
                val assetDir = File(versionDir, dirName)
                assetDir.mkdirs()
                val stored = asset.members.map { member ->
                    fileIndex += 1
                    val index = fileIndex
                    val target = resolveModelFile(assetDir, member.name)
                    target.parentFile?.mkdirs()
                    if (member.isRemote) {
                        val expected = requireNotNull(member.sha256Hex)
                        if (!(target.isFile && sha256Hex(target) == expected)) {
                            downloader.download(member, assetDir) { bytes, total ->
                                onProgress(ModelInstallProgress(member.name, index, fileCount, bytes, total))
                            }
                        }
                        InstalledModelFile(member.name, expected, target.length())
                    } else {
                        val key = requireNotNull(bundledPayloadKey(member.path, manifest.files.keys)) { "${member.name} is not in the package" }
                        val data = requireNotNull(contents.payload[key]) { "${member.name} is missing from the package" }
                        val part = File(target.parentFile, target.name + ".part")
                        part.writeBytes(data)
                        ModelDownloader.moveIntoPlace(part, target)
                        onProgress(ModelInstallProgress(member.name, index, fileCount, data.size.toLong(), data.size.toLong()))
                        InstalledModelFile(member.name, sha256Hex(target), target.length())
                    }
                }
                InstalledModelAsset(type = asset.type, role = asset.role, dir = dirName, files = stored, modelLicense = asset.modelLicense)
            }
        } catch (failure: ModelDownloadException) {
            if (models.all().none { it.packageId == manifest.id && it.version == manifest.version }) versionDir.deleteRecursively()
            throw failure
        }

        val installed = InstalledModel(
            packageId = manifest.id,
            version = manifest.version,
            repositoryUrl = prepared.repositoryUrl,
            name = manifest.name,
            description = manifest.description,
            assets = installedAssets,
            installedAtEpochMillis = nowEpochMillis,
        )
        models.put(installed)
        if (contents.signerPublicKey != null && (verification.pinnedPublisherKey == null || allowPublisherChange)) {
            verifier.approvePublisher(verification)
        }
        return installed
    }

    /** Forgets the model and deletes its files. */
    fun removeModel(packageId: String) = models.remove(packageId)

    /**
     * Checks every installed model against the repository's current revocation list and flags revoked
     * ones (they stay listed so the user sees why; their files are kept until removed). A version
     * un-revoked later is cleared. A failed fetch changes nothing.
     */
    suspend fun recheckRevocations(): List<InstalledModel> {
        val revoked = revocations().associateBy { it.id to it.version }
        models.all().filter { it.repositoryUrl.trimEnd('/') == repository.repositoryUrl.trimEnd('/') }.forEach { model ->
            val hit = revoked[model.packageId to model.version]
            models.setRevoked(model.packageId, hit?.let { it.reason?.takeIf(String::isNotBlank) ?: "revoked by the repository" })
        }
        return models.all().filter { it.revoked }
    }

    private fun requireApproved(prepared: AzphaltPreparedModelInstall, allowUntrustedSigner: Boolean, allowPublisherChange: Boolean) {
        val verification = prepared.verification
        require(!verification.publisherChanged || allowPublisherChange) {
            "Publisher key changed for ${prepared.detail.id}; explicit publisher-change approval is required"
        }
        require(verification.trusted || allowUntrustedSigner) {
            if (verification.packageContents.signed) "Signed package publisher is not trusted: ${verification.trustReason}"
            else "Package ${prepared.detail.id} is unsigned; explicit untrusted-install approval is required"
        }
    }

    private suspend fun requireNotRevoked(packageId: String, version: String) {
        val revocation = revocations().firstOrNull { it.id == packageId && it.version == version }
        require(revocation == null) {
            "Azphalt package $packageId@$version is revoked" +
                (revocation?.reason?.takeIf(String::isNotBlank)?.let { ": $it" } ?: "")
        }
    }

    private fun requireTargetsIdeaz(packageId: String, targetApps: List<String>) {
        require(targetsIdeaz(targetApps)) { "Package $packageId does not target IDEaz" }
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
