package com.hereliesaz.ideaz.platform

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.preference.PreferenceManager
import com.hereliesaz.ideaz.blood.RETURN_FOLDER_KEY
import com.hereliesaz.ideaz.blood.ReturnFolder
import com.hereliesaz.ideaz.blood.sharedStoragePath
import java.io.File
import java.io.IOException

private const val MAX_RETURN_BYTES = 50L * 1024 * 1024

/** The folder picked in the Termux tab, read through the Storage Access Framework. */
internal class TermuxReturnFolder(private val context: Context) : ReturnFolder {
    private fun tree(): Uri? = PreferenceManager.getDefaultSharedPreferences(context)
        .getString(RETURN_FOLDER_KEY, null)?.let(Uri::parse)

    override fun sharedPath(): String? = tree()?.lastPathSegment?.let(::sharedStoragePath)

    override fun collect(name: String, into: File): Boolean {
        val root = tree()?.let { DocumentFile.fromTreeUri(context, it) } ?: return false
        val source = root.findFile(name)?.takeIf { it.isDirectory } ?: return false
        var left = MAX_RETURN_BYTES
        var files = 0
        fun copy(from: DocumentFile, to: File) {
            from.listFiles().forEach { child ->
                val childName = child.name?.takeIf { it != "." && it != ".." && '/' !in it } ?: return@forEach
                val target = File(to, childName)
                if (child.isDirectory) {
                    target.mkdirs()
                    copy(child, target)
                } else {
                    left -= child.length()
                    if (left < 0) throw IOException("dist/ is over 50 MB")
                    val input = context.contentResolver.openInputStream(child.uri) ?: throw IOException("Unreadable: $childName")
                    input.use { stream -> target.outputStream().use { stream.copyTo(it) } }
                    files++
                }
            }
        }
        copy(source, into)
        // listFiles() reports a failed query as empty; never replace dist/ with nothing.
        return files > 0
    }
}
