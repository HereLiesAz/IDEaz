package com.hereliesaz.ideaz.utils

import android.content.Context
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object BackupManager {

    private const val TAG = "BackupManager"

    suspend fun exportData(context: Context, uri: Uri): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                val filesDir = context.filesDir
                val out = context.contentResolver.openOutputStream(uri) ?: return@withContext false
                out.use { outputStream ->
                    ZipOutputStream(outputStream).use { zipOut ->
                        filesDir.walkTopDown().forEach { file ->
                            if (file.isFile) {
                                val relativePath = file.relativeTo(filesDir).path
                                if (!shouldSkip(relativePath)) {
                                    val entry = ZipEntry(relativePath)
                                    zipOut.putNextEntry(entry)
                                    file.inputStream().use { input ->
                                        input.copyTo(zipOut)
                                    }
                                    zipOut.closeEntry()
                                }
                            }
                        }
                    }
                }
            } catch (e: IOException) {
                Log.e(TAG, "Export failed", e)
                return@withContext false
            }
            return@withContext true
        }
    }

    suspend fun importData(context: Context, uri: Uri): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                val filesDir = context.filesDir
                val canonicalDestPath = filesDir.canonicalFile.toPath()
                val `in` = context.contentResolver.openInputStream(uri) ?: return@withContext false
                `in`.use { inputStream ->
                    ZipInputStream(inputStream).use { zipIn ->
                        var entry = zipIn.nextEntry
                        while (entry != null) {
                            val filePath = File(filesDir, entry.name)
                            val entryCanonicalPath = filePath.canonicalFile.toPath()
                            if (!entryCanonicalPath.startsWith(canonicalDestPath)) {
                                throw IOException("Zip entry is outside of the target dir: ${entry.name}")
                            }

                            if (entry.isDirectory) {
                                filePath.mkdirs()
                            } else {
                                filePath.parentFile?.mkdirs()
                                FileOutputStream(filePath).use { output ->
                                    zipIn.copyTo(output)
                                }
                            }
                            zipIn.closeEntry()
                            entry = zipIn.nextEntry
                        }
                    }
                }
            } catch (e: IOException) {
                Log.e(TAG, "Import failed", e)
                return@withContext false
            }
            return@withContext true
        }
    }

    internal fun shouldSkip(path: String): Boolean {
        // Plain substring matching here used to drop any real project file
        // whose path merely contained "cache" or ".ideaz" anywhere -
        // src/CacheManager.js, a project literally named my-cache-app,
        // anything - silently, from every single backup. Matching whole
        // path segments instead only excludes the actual non-project
        // directories this is meant to skip.
        if (path.endsWith("debug.keystore")) return true
        val segments = path.split('/')
        // Signing keys and the encrypted settings export sit at the top level of
        // filesDir (user_release.keystore, its .part download, ideaz_settings.enc).
        // A backup is a plain zip the user may park in cloud storage, so none of
        // them may go in it.
        if (segments.size == 1 && isSigningOrSettingsSecret(segments[0])) return true
        // Same top-level "is this actually a project" exclusions
        // RepoDelegate.scanLocalProjects() uses.
        val topLevel = segments.firstOrNull()
        if (topLevel == "cache" || topLevel == "tools" || topLevel == "local-repo") return true
        // Installed Azphalt model weights are gigabytes and re-downloadable from their checksummed URLs.
        if (topLevel == ".azphalt-models") return true
        // Per-project AI-edit checkpoint scratch data (IdeTools) can appear
        // at any depth inside a project, not just at its root.
        return segments.any { it == ".ideaz-edit-checkpoints" }
    }

    private fun isSigningOrSettingsSecret(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".keystore") || lower.endsWith(".keystore.part") ||
            lower.endsWith(".jks") || lower == "ideaz_settings.enc"
    }
}
