package com.hereliesaz.ideaz.blood

import java.io.File

/**
 * The files `blood new` writes, reproduced so a Blood project can be created before a command
 * bridge exists. Source of truth: `compiler/drive/cli/new.blood` in anomalyco/blood (v0.0.30).
 */
object BloodTemplate {

    /** Reserved roots, Blood keywords and Windows device names: `blood` refuses them all. */
    private val RESERVED = (
        "std blood test fn let type struct enum match if for in as is true false " +
            "namespace priv pub const view mut move else loop recur continue while return break region self " +
            "assert fail try provide scope fork all race race_ok quote with_timeout dyn buf simd where from " +
            "needs fails catch extern service layer bundle default trait impl linear defer copy errdefer " +
            "shareable prop con aux nul prn " +
            (1..9).joinToString(" ") { "com$it lpt$it" }
        ).split(" ").toSet()

    /** A valid Blood package name derived from a project name. */
    fun packageName(projectName: String): String {
        val name = projectName.lowercase().map { if (it in 'a'..'z' || it in '0'..'9') it else '_' }.joinToString("")
        return if (name.firstOrNull() !in 'a'..'z' || name in RESERVED) "app_$name" else name
    }

    /** Write a new package into [dir], only if it is missing or empty. Returns false otherwise. */
    fun write(dir: File, projectName: String): Boolean {
        if (!dir.list().isNullOrEmpty()) return false
        val pkg = packageName(projectName)
        val files = mapOf(
            "package.blood" to "Package {\n    name: \"$pkg\"\n    version: \"0.1.0\"\n    entry: \"$pkg.main\"\n}\n",
            "main.blood" to "namespace $pkg\n\npub fn greet() -> str {\n    \"hello from $pkg\\n\"\n}\n\n" +
                "pub fn main() needs { std.sys.Stdio } fails { std.sys.IoError } {\n" +
                "    std.sys.Stdio.write_out(greet())?\n}\n\n" +
                "test \"greets\" {\n    assert greet() == \"hello from $pkg\\n\"\n}\n",
            ".gitignore" to ".blood/\n*.exe\n*.dll\n*.pdb\n*.lib\n*.exp\n*.o\n*.obj\n/$pkg\n",
            ".gitattributes" to "* text=auto eol=lf\n",
            "AGENTS.md" to "This is a Blood package (`package.blood` + `.blood` files).\n" +
                "Run `blood guide` for syntax/laws, `blood guide std` for typed stdlib signatures, " +
                "and `blood guide list` for all topics.\n" +
                "Run `blood check` and `blood test` after edits (both auto-sync disk).\n",
        )
        dir.mkdirs()
        for ((name, content) in files) File(dir, name).writeText(content)
        return true
    }
}
