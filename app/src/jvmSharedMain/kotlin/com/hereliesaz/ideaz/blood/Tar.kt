package com.hereliesaz.ideaz.blood

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

private const val BLOCK = 512
private const val MAX_ARCHIVE_BYTES = 50L * 1024 * 1024
private val SKIPPED = setOf(".git", ".blood", "node_modules", "build")

/** A ustar archive of the regular files under [root], skipping VCS and build directories and links. */
internal fun tarOf(root: File): ByteArray {
    val out = ByteArrayOutputStream()
    val base = root.canonicalFile
    base.walkTopDown()
        .onEnter { it == base || (it.name !in SKIPPED && it.canonicalFile == it.absoluteFile) }
        .filter { it.isFile && it.canonicalFile == it.absoluteFile }
        .forEach { file ->
            if (out.size() + file.length() > MAX_ARCHIVE_BYTES) throw IOException("Project is over 50 MB; not sent to Termux.")
            val bytes = file.readBytes()
            out.write(header(file.relativeTo(base).invariantSeparatorsPath, bytes.size))
            out.write(bytes)
            out.write(ByteArray((BLOCK - bytes.size % BLOCK) % BLOCK))
        }
    out.write(ByteArray(BLOCK * 2))
    return out.toByteArray()
}

private fun header(path: String, size: Int): ByteArray {
    val block = ByteArray(BLOCK)
    fun put(offset: Int, value: ByteArray) = value.copyInto(block, offset)
    fun text(value: String) = value.toByteArray(Charsets.UTF_8)
    var name = path
    var prefix = ""
    if (text(name).size > 100) {
        val cut = path.indices.firstOrNull { path[it] == '/' && text(path.substring(it + 1)).size <= 100 }
        if (cut == null || text(path.substring(0, cut)).size > 155) throw IOException("Path too long for Termux: $path")
        prefix = path.substring(0, cut)
        name = path.substring(cut + 1)
    }
    put(0, text(name))
    put(100, text("0000644\u0000"))
    put(108, text("0000000\u0000"))
    put(116, text("0000000\u0000"))
    put(124, text("%011o\u0000".format(size)))
    put(136, text("00000000000\u0000"))
    put(148, text("        "))
    put(156, text("0"))
    put(257, text("ustar\u000000"))
    put(345, text(prefix))
    val checksum = block.sumOf { it.toInt() and 0xff }
    put(148, text("%06o\u0000 ".format(checksum)))
    return block
}
