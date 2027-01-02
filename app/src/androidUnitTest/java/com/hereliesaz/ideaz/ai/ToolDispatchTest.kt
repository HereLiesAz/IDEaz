package com.hereliesaz.ideaz.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ToolDispatchTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `write_file without content is an error and leaves the file alone`() {
        val tools = IdeTools(tempFolder.root)
        File(tempFolder.root, "app.js").writeText("keep me")

        val result = dispatchIdeTool("write_file", mapOf("path" to "app.js", "content" to null), tools)

        assertTrue(result, result.startsWith("Error:"))
        assertEquals("keep me", File(tempFolder.root, "app.js").readText())
        assertTrue(dispatchIdeTool("write_file", mapOf("path" to "app.js"), tools).startsWith("Error:"))
    }

    @Test
    fun `write_file with empty content still writes`() {
        val tools = IdeTools(tempFolder.root)
        File(tempFolder.root, "app.js").writeText("x")
        assertEquals("OK", dispatchIdeTool("write_file", mapOf("path" to "app.js", "content" to ""), tools))
        assertEquals("", File(tempFolder.root, "app.js").readText())
    }

    @Test
    fun `a path carrying file content is refused and creates nothing`() {
        val tools = IdeTools(tempFolder.root)
        val path = "index.html\">\n<!DOCTYPE html>\n<html lang=\"en\">"
        val result = dispatchIdeTool("write_file", mapOf("path" to path, "content" to "x"), tools)
        assertTrue(result, result.startsWith("Error:"))
        assertTrue(tempFolder.root.list()!!.isEmpty())
        assertEquals("OK", dispatchIdeTool("write_file", mapOf("path" to "src/a b-c_d.js", "content" to "x"), tools))
    }

    @Test
    fun `blood_check is offered and answered only when a checker is given`() = kotlinx.coroutines.runBlocking {
        val without = IdeTools(tempFolder.root)
        assertTrue(without.specs.none { it.name == "blood_check" })
        val with = IdeTools(tempFolder.root, bloodCheck = { "exit 1\nerror: x" })
        assertTrue(with.specs.any { it.name == "blood_check" })
        val args = prepareIdeTool("blood_check", emptyMap(), with)
        assertEquals("exit 1\nerror: x", dispatchIdeTool("blood_check", args, with))
    }
}
