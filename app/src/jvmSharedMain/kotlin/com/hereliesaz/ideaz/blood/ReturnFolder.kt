package com.hereliesaz.ideaz.blood

import java.io.File
import java.io.IOException

/** Preference holding the tree URI of the chosen shared folder. */
const val RETURN_FOLDER_KEY = "termux_return_folder"

/** The one project directory whose contents come back from Termux. */
const val RETURN_DIR = "dist"

/** The folder one project's [RETURN_DIR] is handed back in, inside the shared folder. */
fun returnFolderName(termuxName: String) = "ideaz-dist-$termuxName"

/**
 * Where Termux (after `termux-setup-storage`) can leave files that IDEaz can read: a shared-storage
 * folder the person chose.
 */
interface ReturnFolder {
    /** The folder, relative to shared storage; null while none is chosen. */
    fun sharedPath(): String?

    /** Copies the handed-back folder [name] into [into]. False when there is nothing to copy. */
    fun collect(name: String, into: File): Boolean
}

/**
 * The shared-storage path of a picked folder's tree URI (still percent-encoded), or null for one
 * Termux cannot reach: only primary storage maps to `~/storage/shared`.
 */
fun sharedStoragePath(decodedTreeId: String): String? {
    val path = decodedTreeId.removePrefix("primary:")
    if (path == decodedTreeId) return null
    return path.trim('/').takeIf { p -> p.isNotEmpty() && p.split('/').none { it == ".." || it == "." } }
}

/** Replaces [projectDir]'s [RETURN_DIR] with what [fill] puts in a fresh directory, if it puts anything. */
fun replaceReturnDir(projectDir: File, fill: (File) -> Boolean): Boolean {
    val base = projectDir.canonicalFile
    val target = File(base, RETURN_DIR)
    val fresh = File(base, ".$RETURN_DIR.incoming")
    // Recursive delete follows links: a `dist -> src` link would empty src.
    for (dir in listOf(target, fresh)) {
        if (dir.exists() && dir.canonicalFile != dir) throw IOException("${dir.name} is a link; not replaced.")
    }
    fresh.deleteRecursively()
    try {
        if (!fresh.mkdirs() || !fill(fresh)) return false
        target.deleteRecursively()
        return fresh.renameTo(target)
    } finally {
        fresh.deleteRecursively()
    }
}
