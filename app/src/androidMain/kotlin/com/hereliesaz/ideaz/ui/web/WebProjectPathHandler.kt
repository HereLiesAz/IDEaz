package com.hereliesaz.ideaz.ui.web

import android.content.Context
import android.webkit.WebResourceResponse
import androidx.webkit.WebViewAssetLoader
import java.io.File
import java.io.IOException

/**
 * [WebViewAssetLoader.PathHandler] over [WebProjectContent]: the project is served at
 * the asset-loader origin root (`https://appassets.androidplatform.net/`), the bundled
 * runtime from `assets/ideaz-runtime/`. All the serving rules live in
 * [WebProjectContent], shared with the desktop preview server.
 */
class WebProjectPathHandler(
    private val context: Context,
    projectDirProvider: () -> File?,
) : WebViewAssetLoader.PathHandler {

    private val content = WebProjectContent(
        runtimeAsset = { path -> try { context.assets.open(path) } catch (e: IOException) { null } },
        projectDirProvider = projectDirProvider,
    )

    override fun handle(path: String): WebResourceResponse? = content.handle(path)?.let {
        WebResourceResponse(it.mime, it.encoding, it.status, it.reason, it.headers, it.body)
    }

    companion object {
        val RUNTIME_PREFIX: String get() = WebProjectContent.RUNTIME_PREFIX
        fun needsRuntime(html: String): Boolean = WebProjectContent.needsRuntime(html)
        fun injectRuntime(html: String): String = WebProjectContent.injectRuntime(html)
        fun mimeFor(ext: String): String = WebProjectContent.mimeFor(ext)
    }
}
