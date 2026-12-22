package dev.cubewhy.freefilemanager.editor

import android.content.Context
import android.util.Log
import io.github.rosemoe.sora.lang.Language
import io.github.rosemoe.sora.langs.textmate.TextMateColorScheme
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.langs.textmate.registry.FileProviderRegistry
import io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.langs.textmate.registry.model.DefaultGrammarDefinition
import io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel
import io.github.rosemoe.sora.langs.textmate.registry.provider.AssetsFileResolver
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import org.eclipse.tm4e.core.registry.IGrammarSource
import org.eclipse.tm4e.core.registry.IThemeSource
import org.json.JSONArray
import org.json.JSONObject

data class EditorThemeInfo(
    val id: String,
    val displayName: String,
    val isDark: Boolean,
    val path: String
)

enum class EditorThemeMode {
    FOLLOW_SYSTEM,
    FIXED
}

data class EditorThemeSettings(
    val mode: EditorThemeMode = EditorThemeMode.FOLLOW_SYSTEM,
    val lightThemeId: String = "",
    val darkThemeId: String = "",
    val fixedThemeId: String = "",
    val followAppBackground: Boolean = false
)

data class EditorBackgroundColors(
    val background: Int,
    val gutterBackground: Int,
    val divider: Int
)

object TextMateManager {
    private const val TAG = "TextMateManager"
    private const val GRAMMARS_CATALOG_PATH = "textmate/grammars-catalog.json"
    private const val THEMES_CATALOG_PATH = "textmate/themes-catalog.json"
    private const val MAX_DIRECT_EMBEDDED_PRELOAD = 12

    @Volatile
    private var initialized = false

    private var grammarList: List<SyntaxDefinition> = emptyList()
    private var grammarsById: Map<String, SyntaxDefinition> = emptyMap()
    private var grammarsByScope: Map<String, SyntaxDefinition> = emptyMap()
    private var themeList: List<EditorThemeInfo> = emptyList()
    private var themesById: Map<String, EditorThemeInfo> = emptyMap()

    private val loadedGrammarIds = mutableSetOf<String>()
    private val loadedThemeIds = mutableSetOf<String>()
    private val compiledFirstLineMatchers = mutableMapOf<String, Regex?>()

    fun preloadGrammar(syntaxId: String) {
        if (!initialized) return
        val def = grammarsById[syntaxId] ?: grammarsByScope[syntaxId] ?: return
        synchronized(this) {
            ensureGrammarLoadedLocked(def, mutableSetOf())
        }
    }

    fun ensureInitialized(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val appContext = context.applicationContext
            val fileRegistry = FileProviderRegistry.getInstance()
            fileRegistry.addFileProvider(AssetsFileResolver(appContext.assets))

            grammarList = loadGrammarCatalog(fileRegistry)
            grammarsById = grammarList.associateBy { it.id }
            grammarsByScope = grammarList.mapNotNull { def ->
                def.scopeName?.let { it to def }
            }.toMap()

            themeList = loadThemeCatalog(fileRegistry)
            themesById = themeList.associateBy { it.id }
            initialized = true
        }
    }

    fun grammars(): List<SyntaxDefinition> = grammarList

    fun themes(): List<EditorThemeInfo> = themeList

    fun lightThemes(): List<EditorThemeInfo> = themeList.filterNot { it.isDark }

    fun darkThemes(): List<EditorThemeInfo> = themeList.filter { it.isDark }

    fun resolveTheme(isSystemDark: Boolean, settings: EditorThemeSettings): EditorThemeInfo? {
        if (themeList.isEmpty()) return null
        return when (settings.mode) {
            EditorThemeMode.FIXED -> {
                themesById[settings.fixedThemeId]
                    ?: defaultThemeFor(isSystemDark)
            }

            EditorThemeMode.FOLLOW_SYSTEM -> {
                val configuredId = if (isSystemDark) settings.darkThemeId else settings.lightThemeId
                themesById[configuredId]
                    ?: defaultThemeFor(isSystemDark)
            }
        }
    }

    fun defaultThemeFor(isDark: Boolean): EditorThemeInfo? {
        val candidates = if (isDark) darkThemes() else lightThemes()
        return candidates.firstOrNull() ?: themeList.firstOrNull()
    }

    fun firstLineRegex(definition: SyntaxDefinition): Regex? {
        val pattern = definition.firstLineMatch ?: return null
        return synchronized(this) {
            compiledFirstLineMatchers.getOrPut(definition.id) {
                runCatching { Regex(pattern) }.getOrNull()
            }
        }
    }

    fun createLanguage(syntaxId: String, useTabs: Boolean, tabSize: Int): Language? {
        if (!initialized) return null
        val def = grammarsById[syntaxId] ?: grammarsByScope[syntaxId] ?: return null
        val scopeName = def.scopeName ?: return null

        synchronized(this) {
            ensureGrammarLoadedLocked(def, mutableSetOf())
            val grammarRegistry = GrammarRegistry.getInstance()
            val grammar = grammarRegistry.findGrammar(scopeName) ?: return null
            val config = grammarRegistry.findLanguageConfiguration(scopeName)
            return object : TextMateLanguage(
                grammar,
                config,
                grammarRegistry,
                ThemeRegistry.getInstance(),
                false
            ) {
                override fun useTab(): Boolean = useTabs
            }.apply {
                setTabSize(tabSize.coerceIn(1, 16))
            }
        }
    }

    fun createColorScheme(isSystemDark: Boolean, settings: EditorThemeSettings): EditorColorScheme {
        val targetTheme = resolveTheme(isSystemDark, settings) ?: return EditorColorScheme()
        return synchronized(this) {
            if (!ensureThemeLoadedLocked(targetTheme)) {
                return@synchronized EditorColorScheme()
            }
            val themeRegistry = ThemeRegistry.getInstance()
            runCatching {
                themeRegistry.setTheme(targetTheme.id)
                TextMateColorScheme.create(themeRegistry)
            }.getOrElse { err ->
                Log.w(TAG, "Failed to create TextMateColorScheme for ${targetTheme.id}", err)
                EditorColorScheme()
            }
        }
    }

    fun attachColorScheme(
        editor: CodeEditor,
        scheme: EditorColorScheme,
        isDarkTheme: Boolean,
        backgroundOverrides: EditorBackgroundColors? = null
    ) {
        if (editor.colorScheme !== scheme) {
            try {
                editor.colorScheme = scheme
            } catch (err: IllegalArgumentException) {
                Log.e(TAG, "Theme contains unsupported color; falling back to default scheme", err)
                detachScheme(scheme)
                editor.colorScheme = EditorColorScheme()
            }
        }

        // Apply after attachEditor() so applyVSCTheme() cannot overwrite these values.
        val active = editor.colorScheme
        if ((active.getColor(EditorColorScheme.MATCHED_TEXT_BACKGROUND) ushr 24) == 0) {
            active.setColor(
                EditorColorScheme.MATCHED_TEXT_BACKGROUND,
                if (isDarkTheme) 0x55FFB300 else 0x55FFD54F
            )
        }
        if (backgroundOverrides != null) {
            active.setColor(EditorColorScheme.WHOLE_BACKGROUND, backgroundOverrides.background)
            active.setColor(EditorColorScheme.LINE_NUMBER_BACKGROUND, backgroundOverrides.gutterBackground)
            active.setColor(EditorColorScheme.LINE_NUMBER_PANEL, backgroundOverrides.gutterBackground)
            active.setColor(EditorColorScheme.CURRENT_LINE, backgroundOverrides.gutterBackground)
            active.setColor(EditorColorScheme.LINE_DIVIDER, backgroundOverrides.divider)
        }
    }

    fun detachScheme(scheme: EditorColorScheme) {
        if (scheme is ThemeRegistry.ThemeChangeListener) {
            ThemeRegistry.getInstance().removeListener(scheme)
        }
    }

    fun isGrammarLoaded(syntaxId: String): Boolean {
        if (!initialized) return false
        val def = grammarsById[syntaxId] ?: grammarsByScope[syntaxId] ?: return false
        return synchronized(this) { def.id in loadedGrammarIds }
    }

    private fun ensureGrammarLoadedLocked(
        def: SyntaxDefinition,
        visited: MutableSet<String>
    ) {
        if (!visited.add(def.id)) return
        if (def.id in loadedGrammarIds) return

        // Only preload compact embedded dependency sets to avoid stalling on markup hosts.
        if (def.embedded.size <= MAX_DIRECT_EMBEDDED_PRELOAD) {
            for (embeddedId in def.embedded) {
                val dep = grammarsById[embeddedId] ?: continue
                if (dep.id !in loadedGrammarIds) {
                    ensureGrammarLoadedLocked(dep, visited)
                }
            }
        }

        val grammarPath = def.grammarPath ?: return
        val scopeName = def.scopeName ?: return
        runCatching {
            val stream = FileProviderRegistry.getInstance().tryGetInputStream(grammarPath)
                ?: error("Missing grammar asset: $grammarPath")
            val source = IGrammarSource.fromInputStream(stream, grammarPath, null)
            val definition = if (!def.languageConfigurationPath.isNullOrEmpty()) {
                DefaultGrammarDefinition.withLanguageConfiguration(
                    source,
                    def.languageConfigurationPath,
                    def.id,
                    scopeName
                )
            } else {
                DefaultGrammarDefinition.withGrammarSource(source, def.id, scopeName)
            }

            val loaded = GrammarRegistry.getInstance().loadGrammar(definition)
            if (loaded != null) {
                loadedGrammarIds.add(def.id)
            } else {
                Log.w(TAG, "GrammarRegistry returned null for '${def.id}' ($scopeName)")
            }
        }.onFailure { err ->
            Log.w(TAG, "Failed to load grammar '${def.id}' ($grammarPath)", err)
        }
    }

    private fun ensureThemeLoadedLocked(theme: EditorThemeInfo): Boolean {
        return theme.id in loadedThemeIds || runCatching {
            val stream = FileProviderRegistry.getInstance().tryGetInputStream(theme.path)
                ?: error("Missing theme asset: ${theme.path}")
            val source = IThemeSource.fromInputStream(stream, theme.path, null)
            val model = ThemeModel(source, theme.id).apply { isDark = theme.isDark }
            ThemeRegistry.getInstance().loadTheme(model)
            loadedThemeIds.add(theme.id)
            true
        }.onFailure { err ->
            Log.e(TAG, "Failed to load theme '${theme.id}' (${theme.path})", err)
        }.getOrDefault(false)
    }

    private fun loadGrammarCatalog(fileRegistry: FileProviderRegistry): List<SyntaxDefinition> {
        return runCatching {
            val text = fileRegistry.tryGetInputStream(GRAMMARS_CATALOG_PATH)
                ?.bufferedReader()
                ?.use { it.readText() }
                ?: return emptyList()
            val array = JSONObject(text).optJSONArray("grammars") ?: return emptyList()
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val id = obj.optString("id")
                    val scopeName = obj.optString("scopeName")
                    val path = obj.optString("path")
                    if (id.isEmpty() || scopeName.isEmpty() || path.isEmpty()) continue
                    add(
                        SyntaxDefinition(
                            id = id,
                            displayName = obj.optString("displayName").ifEmpty { id },
                            scopeName = scopeName,
                            extensions = obj.optJSONArray("extensions").toStringSet(),
                            aliases = obj.optJSONArray("aliases").toStringSet(),
                            firstLineMatch = obj.optString("firstLineMatch")
                                .takeIf { it.isNotEmpty() },
                            grammarPath = path,
                            languageConfigurationPath = obj.optString("languageConfiguration")
                                .takeIf { it.isNotEmpty() },
                            embedded = obj.optJSONArray("embedded").toStringList()
                        )
                    )
                }
            }
        }.onFailure { err ->
            Log.e(TAG, "Failed to read $GRAMMARS_CATALOG_PATH", err)
        }.getOrDefault(emptyList())
    }

    private fun loadThemeCatalog(fileRegistry: FileProviderRegistry): List<EditorThemeInfo> {
        return runCatching {
            val text = fileRegistry.tryGetInputStream(THEMES_CATALOG_PATH)
                ?.bufferedReader()
                ?.use { it.readText() }
                ?: return emptyList()
            val array = JSONObject(text).optJSONArray("themes") ?: return emptyList()
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val id = obj.optString("id")
                    val path = obj.optString("path")
                    if (id.isEmpty() || path.isEmpty()) continue
                    add(
                        EditorThemeInfo(
                            id = id,
                            displayName = obj.optString("displayName").ifEmpty { id },
                            isDark = obj.optBoolean("isDark", true),
                            path = path
                        )
                    )
                }
            }
        }.onFailure { err ->
            Log.e(TAG, "Failed to read $THEMES_CATALOG_PATH", err)
        }.getOrDefault(emptyList())
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return List(length()) { optString(it) }.filter { it.isNotEmpty() }
    }

    private fun JSONArray?.toStringSet(): Set<String> = toStringList().toSet()
}