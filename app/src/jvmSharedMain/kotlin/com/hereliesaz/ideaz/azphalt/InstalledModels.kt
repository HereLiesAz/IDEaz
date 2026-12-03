package com.hereliesaz.ideaz.azphalt

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** One stored file of an installed model asset: its path under the asset directory, digest and size on disk. */
@Serializable
data class InstalledModelFile(
    val name: String,
    val sha256: String,
    val size: Long,
)

/** One asset of an installed model package, stored under `<version directory>/<dir>`. */
@Serializable
data class InstalledModelAsset(
    val type: String,
    val role: String? = null,
    /** Directory name under the package version's directory; the asset's files are inside it. */
    val dir: String,
    val files: List<InstalledModelFile>,
    /** The weights' own license as the signed manifest declared it; null when none was declared. */
    val modelLicense: AzphaltModelLicense? = null,
)

/**
 * A model package installed from an Azphalt `kind: "asset"` package. IDEaz only stores the files:
 * there is no runtime here, so nothing loads or runs them. The user accepted [assets]' license
 * disclosure before the files were fetched.
 */
@Serializable
data class InstalledModel(
    val packageId: String,
    val version: String,
    val repositoryUrl: String,
    val name: String,
    val description: String? = null,
    val assets: List<InstalledModelAsset>,
    val installedAtEpochMillis: Long = 0,
    /** Set when the repository revoked this exact version after install. */
    val revokedReason: String? = null,
) {
    val revoked: Boolean get() = revokedReason != null

    val totalBytes: Long get() = assets.sumOf { asset -> asset.files.sumOf { it.size } }
}

/** The installed model packages plus the directory their files live in. */
interface InstalledModelStore {
    val installed: StateFlow<List<InstalledModel>>

    fun all(): List<InstalledModel>

    /**
     * The directory for [packageId] at [version], inside the store's models root (both are validated
     * as path segments and the resolved path is checked to stay inside the root). Not created.
     */
    fun directoryFor(packageId: String, version: String): File

    /** Records [value]; its files must already be in [directoryFor]. Directories of the package's other versions are deleted. */
    fun put(value: InstalledModel)

    /** Marks the installed [packageId] revoked ([reason] non-null) or clears it (null). */
    fun setRevoked(packageId: String, reason: String?)

    /** Forgets [packageId] and deletes all its files. */
    fun remove(packageId: String)
}

/**
 * Installed model metadata persisted as one JSON list in the same key-value store as
 * [InstalledLlmStore]; the files themselves live under [modelsRoot]. A corrupt list reads as empty.
 */
class KeyValueInstalledModelStore(
    private val kv: AzphaltKeyValueStore,
    private val modelsRoot: File,
) : InstalledModelStore {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(InstalledModel.serializer())
    private val state = MutableStateFlow(read())

    override val installed: StateFlow<List<InstalledModel>> get() = state

    override fun all(): List<InstalledModel> = state.value

    override fun directoryFor(packageId: String, version: String): File {
        val id = AzphaltRepositoryClient.requirePackageId(packageId)
        val safeVersion = AzphaltRepositoryClient.requireVersion(version)
        return inside(File(File(modelsRoot, id), safeVersion))
    }

    override fun put(value: InstalledModel) {
        val keep = directoryFor(value.packageId, value.version)
        state.update { current -> (current.filterNot { it.packageId == value.packageId } + value).sortedBy { it.packageId } }
        persist()
        // An update replaces the older version's files; the new ones are already in place.
        keep.parentFile?.listFiles()?.filter { it.isDirectory && it.name != keep.name }?.forEach { it.deleteRecursively() }
    }

    override fun setRevoked(packageId: String, reason: String?) {
        val current = all().firstOrNull { it.packageId == packageId } ?: return
        if (current.revokedReason != reason) {
            state.update { list -> list.map { if (it.packageId == packageId) it.copy(revokedReason = reason) else it } }
            persist()
        }
    }

    override fun remove(packageId: String) {
        val id = AzphaltRepositoryClient.requirePackageId(packageId)
        state.update { current -> current.filterNot { it.packageId == packageId } }
        persist()
        inside(File(modelsRoot, id)).deleteRecursively()
    }

    private fun persist() = kv.putString(STORAGE_KEY, json.encodeToString(serializer, state.value))

    private fun inside(file: File): File {
        val root = modelsRoot.canonicalFile.toPath()
        val resolved = file.canonicalFile.toPath()
        require(resolved != root && resolved.startsWith(root)) { "Model path resolves outside the models directory" }
        return file
    }

    private fun read(): List<InstalledModel> =
        kv.getString(STORAGE_KEY)?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

    companion object {
        const val STORAGE_KEY = "azphalt_installed_models_v1"
    }
}
