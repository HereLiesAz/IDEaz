package com.hereliesaz.ideaz.ui.editor

import android.content.Context
import android.util.Log
import io.github.rosemoe.sora.langs.textmate.TextMateColorScheme
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.langs.textmate.registry.FileProviderRegistry
import io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel
import io.github.rosemoe.sora.langs.textmate.registry.provider.AssetsFileResolver
import org.eclipse.tm4e.core.registry.IThemeSource

object EditorSetup {
    private var initialized = false
    private const val TAG = "EditorSetup"

    fun ensureInitialized(context: Context) {
        if (initialized) return

        val appContext = context.applicationContext

        FileProviderRegistry.getInstance().addFileProvider(
            AssetsFileResolver(appContext.assets)
        )

        try {
            GrammarRegistry.getInstance().loadGrammars("textmate/languages.json")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load grammars", e)
        }

        initialized = true
    }

    private const val THEME = "ideaz-mono"

    /**
     * The monochrome theme. TextMate highlighting needs it on every file: Sora's own schemes
     * have no colours for TextMate's token ids.
     */
    fun colorScheme(): TextMateColorScheme {
        val themes = ThemeRegistry.getInstance()
        val path = "textmate/$THEME.json"
        if (themes.findThemeByFileName(THEME) == null) {
            val source = IThemeSource.fromInputStream(FileProviderRegistry.getInstance().tryGetInputStream(path), path, null)
            themes.loadTheme(ThemeModel(source, THEME).apply { isDark = true })
        }
        themes.setTheme(THEME)
        return TextMateColorScheme.create(themes)
    }

    fun createLanguage(fileExtension: String): TextMateLanguage {
        val scopeName = when (fileExtension) {
            "html" -> "text.html.basic"
            "js" -> "source.js"
            "css" -> "source.css"
            "blood" -> "source.blood"
            else -> "text.html.basic"
        }
        return TextMateLanguage.create(scopeName, true)
    }
}
