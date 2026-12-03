package com.hereliesaz.ideaz.ui

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * One log line for an element the user tapped: its selector and, when the bridge resolved one, its
 * source location. The bridge's JSON (outer HTML, computed styles, bounding box, parents) goes to the
 * model, not the log, where it filled the console and the peeking sheet's single line.
 *
 * Falls back to the tag name, then to a fixed phrase, when the JSON is not what the bridge sends.
 */
internal fun summarizeWebElement(json: String): String {
    val obj = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull()
        ?: return "[WEB-ELEMENT] element selected"
    fun JsonObject.text(key: String) = this[key]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }?.takeIf { it.isNotBlank() }
    val what = obj.text("selector") ?: obj.text("tagName") ?: "element"
    val source = runCatching { obj["source"]?.jsonObject }.getOrNull()?.let { src ->
        src.text("fileName")?.let { file ->
            file + (src["lineNumber"]?.jsonPrimitive?.intOrNull?.let { ":$it" } ?: "")
        }
    }
    return "[WEB-ELEMENT] $what" + (source?.let { " ($it)" } ?: "")
}
