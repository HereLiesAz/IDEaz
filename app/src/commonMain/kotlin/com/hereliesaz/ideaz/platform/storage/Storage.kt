package com.hereliesaz.ideaz.platform.storage

/**
 * Storage seams that every target can implement without the JVM.
 *
 * They live in their own package so they cannot collide with the JVM-side
 * `platform` seams; today only the wasmJs (browser) target implements them
 * (webMain: OPFS / IndexedDB, localStorage, WebCrypto). See docs/web.md.
 */

/** One entry of a directory listing. [path] is relative to the file-system root. */
data class FileEntry(val name: String, val path: String, val isDirectory: Boolean)

/**
 * A project's files. Paths are `/`-separated and relative to the store root
 * (`"my-app/index.html"`). Implementations must reject `..` segments.
 */
interface ProjectFileSystem {
    /** Name of the backing store, for display ("opfs", "indexeddb"). */
    val backend: String

    /** The file's text, or null when it does not exist. */
    suspend fun read(path: String): String?

    /** Creates or replaces the file, creating parent directories. */
    suspend fun write(path: String, text: String)

    /** Direct children of [path] ("" is the root), directories first, then by name. */
    suspend fun list(path: String): List<FileEntry>

    /** Removes a file or a directory tree. No-op when absent. */
    suspend fun delete(path: String)

    /** Creates [path] and any missing parents. */
    suspend fun mkdirs(path: String)
}

/** Small, synchronous, non-secret settings (relay URL, selected model). */
interface KeyValueStore {
    fun get(key: String): String?
    fun put(key: String, value: String?)
}

/** API keys and tokens. What "secure" means differs per target; see each implementation. */
interface CredentialStore {
    suspend fun get(name: String): String?
    suspend fun put(name: String, value: String?)
}

/** Normalises a store path and rejects traversal. Shared by every implementation. */
object StoragePaths {
    fun normalize(path: String): String {
        val parts = path.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
        require(parts.none { it == ".." }) { "Path escapes the project store: $path" }
        return parts.joinToString("/")
    }
}
