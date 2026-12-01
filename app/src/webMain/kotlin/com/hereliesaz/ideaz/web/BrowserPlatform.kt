@file:OptIn(ExperimentalWasmJsInterop::class)

package com.hereliesaz.ideaz.web

import com.hereliesaz.ideaz.platform.storage.CredentialStore
import com.hereliesaz.ideaz.platform.storage.FileEntry
import com.hereliesaz.ideaz.platform.storage.KeyValueStore
import com.hereliesaz.ideaz.platform.storage.ProjectFileSystem
import com.hereliesaz.ideaz.platform.storage.StoragePaths
import kotlinx.coroutines.await
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.js.Promise

// Thin Kotlin facades over the JS glue in resources/ideaz-fs.js and
// resources/ideaz-platform.js. The browser APIs involved (OPFS iterators,
// IndexedDB requests, WebCrypto) are all promise/event based; keeping them in
// plain JS and passing strings across the boundary keeps the interop surface
// to a handful of one-line functions.

private fun jsFsBackend(): Promise<JsString> = js("globalThis.IdeazFs.backendName()")
private fun jsFsRead(p: String): Promise<JsString?> = js("globalThis.IdeazFs.read(p)")
private fun jsFsWrite(p: String, t: String): Promise<JsAny?> = js("globalThis.IdeazFs.write(p, t)")
private fun jsFsList(p: String): Promise<JsString> = js("globalThis.IdeazFs.list(p)")
private fun jsFsRemove(p: String): Promise<JsAny?> = js("globalThis.IdeazFs.remove(p)")
private fun jsFsMkdirs(p: String): Promise<JsAny?> = js("globalThis.IdeazFs.mkdirs(p)")

private fun jsLsGet(k: String): String? = js("(function(){ try { return localStorage.getItem(k); } catch (e) { return null; } })()")
private fun jsLsSet(k: String, v: String?) { js("(function(){ try { if (v == null) localStorage.removeItem(k); else localStorage.setItem(k, v); } catch (e) {} })()") }

private fun jsCredGet(n: String): Promise<JsString?> = js("globalThis.IdeazCredentials.get(n)")
private fun jsCredPut(n: String, v: String?): Promise<JsAny?> = js("globalThis.IdeazCredentials.put(n, v)")

private fun jsPreviewShow(p: String, x: Int, y: Int, w: Int, h: Int, bust: Int): Promise<JsAny?> =
    js("globalThis.IdeazPreview.show(p, x, y, w, h, bust)")
private fun jsPreviewHide() { js("globalThis.IdeazPreview.hide()") }
private fun jsDevicePixelRatio(): Double = js("window.devicePixelRatio || 1")
private fun jsHideLoading() { js("(function(){ var e = document.getElementById('loading'); if (e) e.remove(); })()") }

@Serializable
private data class JsEntry(val name: String, val path: String, val isDirectory: Boolean)

private val json = Json { ignoreUnknownKeys = true }

/** Project files in the Origin Private File System, falling back to IndexedDB. */
class BrowserProjectFileSystem private constructor(override val backend: String) : ProjectFileSystem {
    override suspend fun read(path: String): String? = jsFsRead(StoragePaths.normalize(path)).await<JsString?>()?.toString()
    override suspend fun write(path: String, text: String) { jsFsWrite(StoragePaths.normalize(path), text).await<JsAny?>() }
    override suspend fun list(path: String): List<FileEntry> =
        json.decodeFromString<List<JsEntry>>(jsFsList(StoragePaths.normalize(path)).await<JsString>().toString())
            .map { FileEntry(it.name, it.path, it.isDirectory) }
    override suspend fun delete(path: String) { jsFsRemove(StoragePaths.normalize(path)).await<JsAny?>() }
    override suspend fun mkdirs(path: String) { jsFsMkdirs(StoragePaths.normalize(path)).await<JsAny?>() }

    companion object {
        suspend fun open(): BrowserProjectFileSystem = BrowserProjectFileSystem(jsFsBackend().await<JsString>().toString())
    }
}

/** `localStorage`. Survives reloads; cleared with site data. Never holds secrets. */
object LocalStorageKeyValueStore : KeyValueStore {
    override fun get(key: String): String? = jsLsGet("ideaz.$key")
    override fun put(key: String, value: String?) = jsLsSet("ideaz.$key", value)
}

/**
 * IndexedDB + AES-GCM under a non-extractable WebCrypto key.
 *
 * Not a hardware-backed secure store: any script running on this origin can
 * ask WebCrypto to decrypt. What it does buy is that the raw key never exists
 * in JS memory or on disk in exportable form. See docs/web.md.
 */
object WebCryptoCredentialStore : CredentialStore {
    override suspend fun get(name: String): String? = jsCredGet(name).await<JsString?>()?.toString()
    override suspend fun put(name: String, value: String?) { jsCredPut(name, value).await<JsAny?>() }
}

/** The preview <iframe> laid over the Compose canvas. Coordinates are Compose pixels. */
object BrowserPreview {
    suspend fun show(project: String, x: Float, y: Float, w: Float, h: Float, bust: Int) {
        val r = jsDevicePixelRatio()
        jsPreviewShow(project, (x / r).toInt(), (y / r).toInt(), (w / r).toInt(), (h / r).toInt(), bust).await<JsAny?>()
    }
    fun hide() = jsPreviewHide()
}

fun hideLoadingSplash() = jsHideLoading()
