import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.util.Locale
import java.util.Properties
import kotlin.math.roundToInt

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

fun getSecret(key: String): String? =
    System.getenv(key) ?: localProps.getProperty(key)

android {
    namespace = "dev.cubewhy.freefilemanager"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "dev.cubewhy.freefilemanager"
        minSdk = 24
        targetSdk = 37
        versionCode = 21
        versionName = "1.9.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            val keystorePath = getSecret("KEYSTORE_PATH") ?: "release.jks"
            val keystoreFile = file(keystorePath)
            val sPassword = getSecret("KEYSTORE_PASSWORD")
            val kAlias = getSecret("KEY_ALIAS")
            val kPassword = getSecret("KEY_PASSWORD")

            if (keystoreFile.exists() && sPassword != null && kAlias != null && kPassword != null) {
                storeFile = keystoreFile
                storePassword = sPassword
                keyAlias = kAlias
                keyPassword = kPassword
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }

        release {
            val releaseSigning = signingConfigs.findByName("release")
            if (releaseSigning?.storeFile != null) {
                signingConfig = releaseSigning
            }
            isMinifyEnabled = true
            isShrinkResources = true
            optimization {
                enable = true
            }
        }
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        aidl = true
    }
    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "META-INF/BCKEY.DSA",
                "META-INF/BCKEY.SF"
            )
        }
    }
}

val syncTextMateAssets = tasks.register<SyncTextMateAssetsTask>("syncTextMateAssets") {
    submoduleRoot.set(rootProject.layout.projectDirectory.dir("third_party/textmate-grammars-themes"))
    val localTextMateDir = layout.projectDirectory.dir("src/main/assets/textmate")
    customAssetsDir.set(localTextMateDir)
    customAssetFiles.from(fileTree(localTextMateDir))
    outputDir.set(layout.buildDirectory.dir("generated/textmateAssets"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(
            syncTextMateAssets,
            SyncTextMateAssetsTask::outputDir
        )
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.icons.extended)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.exifinterface)
    implementation(libs.libsu.core)
    implementation(libs.libsu.service)
    implementation(libs.libsu.nio)
    implementation(libs.sora.editor)
    implementation(libs.sora.language.textmate)
    implementation(libs.juniversalchardet)
    implementation(libs.libarchive)
    implementation(libs.zstd.jni) {
        artifact {
            type = "aar"
        }
    }
    implementation(libs.brotli)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.coil.svg)
    implementation(libs.androidsvg)
    implementation(libs.xz)
    implementation(libs.commons.compress)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.commons.net)
    implementation(libs.jsch)
    implementation(libs.smbj)
    implementation(libs.okhttp)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

@CacheableTask
abstract class SyncTextMateAssetsTask : DefaultTask() {

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val submoduleRoot: DirectoryProperty

    @get:Internal
    abstract val customAssetsDir: DirectoryProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val customAssetFiles: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun sync() {
        val repoRoot = submoduleRoot.get().asFile
        val tmGrammarsDir = repoRoot.resolve("packages/tm-grammars/grammars")
        val tmThemesDir = repoRoot.resolve("packages/tm-themes/themes")
        if (!tmGrammarsDir.isDirectory || !tmThemesDir.isDirectory) {
            throw GradleException(
                "TextMate submodule is missing or uninitialized at ${repoRoot.absolutePath}. " +
                        "Run: git submodule update --init --recursive"
            )
        }

        val customRoot = customAssetsDir.get().asFile
        val customGrammarsDir = customRoot.resolve("grammars")
        val customThemesDir = customRoot.resolve("themes")

        val outTextMate = outputDir.get().asFile.resolve("textmate")
        outTextMate.deleteRecursively()
        val outGrammars = outTextMate.resolve("grammars").apply { mkdirs() }
        val outThemes = outTextMate.resolve("themes").apply { mkdirs() }
        val outLicenses = outTextMate.resolve("licenses").apply { mkdirs() }

        val slurper = JsonSlurper()
        val grammarIndexMeta = resolveShikiIndexFile(repoRoot.resolve("packages/tm-grammars"))
            ?.let(::parseShikiIndexMeta)
            .orEmpty()
        val themeIndexMeta = resolveShikiIndexFile(repoRoot.resolve("packages/tm-themes"))
            ?.let(::parseShikiIndexMeta)
            .orEmpty()
        val customLanguageManifest = parseCustomLanguageManifest(slurper, customRoot.resolve("languages.json"))

        val grammarEntries = buildAndMergeGrammars(
            submoduleDir = tmGrammarsDir,
            customDir = customGrammarsDir,
            outDir = outGrammars,
            slurper = slurper,
            indexMeta = grammarIndexMeta,
            customManifest = customLanguageManifest
        )
        val themeEntries = buildAndMergeThemes(
            submoduleDir = tmThemesDir,
            customDir = customThemesDir,
            outDir = outThemes,
            slurper = slurper,
            indexMeta = themeIndexMeta
        )

        copyIfExists(repoRoot.resolve("packages/tm-grammars/NOTICE"), outLicenses.resolve("GRAMMARS-NOTICE"))
        copyIfExists(repoRoot.resolve("packages/tm-themes/NOTICE"), outLicenses.resolve("THEMES-NOTICE"))

        outTextMate.resolve("grammars-catalog.json").writeText(
            JsonOutput.toJson(mapOf("grammars" to grammarEntries))
        )
        outTextMate.resolve("themes-catalog.json").writeText(
            JsonOutput.toJson(mapOf("themes" to themeEntries))
        )
    }

    private fun resolveShikiIndexFile(pkgDir: File): File? =
        pkgDir.resolve("index.js").takeIf { it.isFile }
            ?: pkgDir.resolve("index.mjs").takeIf { it.isFile }

    private fun parseShikiIndexMeta(file: File): Map<String, IndexEntryMeta> {
        val text = runCatching { file.readText() }.getOrNull() ?: return emptyMap()
        val out = linkedMapOf<String, IndexEntryMeta>()

        var depth = 0
        var blockStart = -1
        var inString: Char? = null
        var escaped = false

        for (i in text.indices) {
            val ch = text[i]
            if (inString != null) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == inString) {
                    inString = null
                }
                continue
            }
            when (ch) {
                '"', '\'' -> inString = ch
                '{' -> {
                    if (depth == 0) blockStart = i
                    depth++
                }
                '}' -> {
                    depth--
                    if (depth == 0 && blockStart >= 0) {
                        val topLevel = stripNestedBlocks(text.substring(blockStart, i + 1))
                        val name = extractStringField(topLevel, "name")
                        if (!name.isNullOrBlank()) {
                            out[name] = IndexEntryMeta(
                                displayName = extractStringField(topLevel, "displayName"),
                                type = extractStringField(topLevel, "type"),
                                aliases = extractStringArray(topLevel, "aliases"),
                                embedded = extractStringArray(topLevel, "embedded")
                            )
                        }
                        blockStart = -1
                    }
                }
            }
        }
        return out
    }

    /** Removes nested {...} objects (e.g. funding entries) so field regexes only match top-level keys. */
    private fun stripNestedBlocks(block: String): String {
        val sb = StringBuilder(block.length)
        var depth = 0
        var inString: Char? = null
        var escaped = false

        for (ch in block) {
            if (inString != null) {
                if (depth == 1) sb.append(ch)
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == inString) {
                    inString = null
                }
                continue
            }
            when (ch) {
                '"', '\'' -> {
                    inString = ch
                    if (depth == 1) sb.append(ch)
                }
                '{' -> {
                    depth++
                    if (depth == 1) sb.append(ch)
                }
                '}' -> {
                    if (depth == 1) sb.append(ch)
                    depth--
                }
                else -> if (depth == 1) sb.append(ch)
            }
        }
        return sb.toString()
    }

    private data class GrammarSource(
        val id: String,
        val file: File,
        val fromSubmodule: Boolean
    )

    private data class CustomManifestEntry(
        val name: String,
        val scopeName: String?,
        val grammarPath: String?,
        val languageConfiguration: String?,
        val embedded: List<String>
    )

    private fun buildAndMergeGrammars(
        submoduleDir: File,
        customDir: File,
        outDir: File,
        slurper: JsonSlurper,
        indexMeta: Map<String, IndexEntryMeta>,
        customManifest: Map<String, CustomManifestEntry>
    ): List<Map<String, Any?>> {
        // Custom files in src/main/assets/textmate/grammars override submodule files with the same id.
        val merged = linkedMapOf<String, GrammarSource>()
        submoduleDir.listFiles { f -> f.isFile && f.extension == "json" }
            ?.sortedBy { it.name }
            ?.forEach { file ->
                val id = grammarIdFromFileName(file.name)
                merged[id] = GrammarSource(id = id, file = file, fromSubmodule = true)
            }
        customDir.listFiles { f -> f.isFile && f.extension == "json" }
            ?.sortedBy { it.name }
            ?.forEach { file ->
                val id = grammarIdFromFileName(file.name)
                merged[id] = GrammarSource(id = id, file = file, fromSubmodule = false)
            }

        val result = mutableListOf<Map<String, Any?>>()
        for ((id, source) in merged) {
            val parsed = runCatching { slurper.parse(source.file) as? Map<*, *> }.getOrNull() ?: continue
            val manifestEntry = customManifest[id]
            val scopeName = (manifestEntry?.scopeName ?: parsed["scopeName"] as? String)
                ?.takeIf { it.isNotBlank() } ?: continue
            val meta = indexMeta[id]

            val displayName = meta?.displayName
                ?: (parsed["displayName"] as? String)?.takeIf { it.isNotBlank() }
                ?: (parsed["name"] as? String)?.takeIf { it.isNotBlank() }
                ?: prettifyId(id)

            val extensions = (parsed["fileTypes"] as? List<*>)
                ?.mapNotNull { it?.toString()?.trim()?.lowercase(Locale.US)?.removePrefix(".") }
                ?.filter { it.isNotEmpty() }
                ?.distinct()
                .orEmpty()

            val aliases = buildSet {
                (parsed["aliases"] as? List<*>)?.forEach { raw ->
                    raw?.toString()?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() }?.let(::add)
                }
                meta?.aliases?.forEach(::add)
                (parsed["name"] as? String)?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() }?.let(::add)
                add(id.lowercase(Locale.US))
            }.toList()

            val embedded = (manifestEntry?.embedded.orEmpty() + meta?.embedded.orEmpty()).distinct()
            val firstLineMatch = (parsed["firstLineMatch"] as? String)?.takeIf { it.isNotBlank() }

            // Only copy submodule files; custom files in src/main/assets are already packaged by AGP.
            if (source.fromSubmodule) {
                source.file.copyTo(outDir.resolve(source.file.name), overwrite = true)
            }

            val assetPath = manifestEntry?.grammarPath ?: "textmate/grammars/${source.file.name}"
            val entry = linkedMapOf<String, Any?>(
                "id" to id,
                "displayName" to displayName,
                "scopeName" to scopeName,
                "path" to assetPath,
                "extensions" to extensions,
                "aliases" to aliases,
                "embedded" to embedded,
                "firstLineMatch" to firstLineMatch
            )
            manifestEntry?.languageConfiguration?.takeIf { it.isNotBlank() }?.let {
                entry["languageConfiguration"] = it
            }
            result.add(entry)
        }
        return result.sortedBy { (it["displayName"] as String).lowercase(Locale.US) }
    }

    private fun buildAndMergeThemes(
        submoduleDir: File,
        customDir: File,
        outDir: File,
        slurper: JsonSlurper,
        indexMeta: Map<String, IndexEntryMeta>
    ): List<Map<String, Any>> {
        val merged = linkedMapOf<String, GrammarSource>()
        submoduleDir.listFiles { f -> f.isFile && f.extension == "json" }
            ?.sortedBy { it.name }
            ?.forEach { file ->
                val id = file.nameWithoutExtension
                merged[id] = GrammarSource(id = id, file = file, fromSubmodule = true)
            }
        customDir.listFiles { f -> f.isFile && f.extension == "json" }
            ?.sortedBy { it.name }
            ?.forEach { file ->
                val id = file.nameWithoutExtension
                merged[id] = GrammarSource(id = id, file = file, fromSubmodule = false)
            }

        val result = mutableListOf<Map<String, Any>>()
        for ((id, source) in merged) {
            val parsed = if (source.fromSubmodule) {
                sanitizeAndCopyTheme(slurper, source.file, outDir.resolve(source.file.name))
            } else {
                // Custom themes in src/main/assets are already packaged by AGP.
                runCatching { slurper.parse(source.file) as? Map<*, *> }.getOrNull()
            } ?: continue

            val meta = indexMeta[id]
            val displayName = meta?.displayName
                ?: (parsed["name"] as? String)?.takeIf { it.isNotBlank() }
                ?: prettifyId(id)

            val rawType = (meta?.type ?: (parsed["type"] as? String)).orEmpty().lowercase(Locale.US)
            val isDark = if (rawType == "light") false else if (rawType == "dark") true else !id.contains("light")

            result.add(
                linkedMapOf<String, Any>(
                    "id" to id,
                    "displayName" to displayName,
                    "isDark" to isDark,
                    "path" to "textmate/themes/${source.file.name}"
                )
            )
        }
        return result.sortedBy { (it["displayName"] as String).lowercase(Locale.US) }
    }

    private fun parseCustomLanguageManifest(
        slurper: JsonSlurper,
        manifestFile: File
    ): Map<String, CustomManifestEntry> {
        if (!manifestFile.isFile) return emptyMap()
        val parsed = runCatching { slurper.parse(manifestFile) as? Map<*, *> }.getOrNull() ?: return emptyMap()
        val languages = parsed["languages"] as? List<*> ?: return emptyMap()

        val result = linkedMapOf<String, CustomManifestEntry>()
        for (rawItem in languages) {
            val item = rawItem as? Map<*, *> ?: continue
            val name = (item["name"] as? String)?.takeIf { it.isNotBlank() } ?: continue
            val embeddedMap = item["embeddedLanguages"] as? Map<*, *>
            val embedded = embeddedMap?.values
                ?.mapNotNull { (it as? String)?.takeIf(String::isNotBlank) }
                .orEmpty()
            result[name] = CustomManifestEntry(
                name = name,
                scopeName = item["scopeName"] as? String,
                grammarPath = item["grammar"] as? String,
                languageConfiguration = item["languageConfiguration"] as? String,
                embedded = embedded
            )
        }
        return result
    }

    private fun grammarIdFromFileName(fileName: String): String =
        fileName.removeSuffix(".tmLanguage.json").removeSuffix(".json")

    private fun sanitizeAndCopyTheme(
        slurper: JsonSlurper,
        source: File,
        target: File
    ): Map<*, *>? {
        val raw = runCatching { slurper.parse(source) as? Map<*, *> }.getOrNull() ?: return null
        val root = LinkedHashMap<String, Any?>()
        raw.forEach { (k, v) -> root[k.toString()] = v }

        val colors = root["colors"] as? Map<*, *>
        if (colors != null) {
            val sanitizedColors = LinkedHashMap<String, String>()
            colors.forEach { (k, v) ->
                val key = k?.toString() ?: return@forEach
                val value = v as? String ?: return@forEach
                normalizeColorForAndroid(value)?.let { sanitizedColors[key] = it }
            }
            root["colors"] = sanitizedColors
        }

        sanitizeTokenRules(root["tokenColors"])?.let { root["tokenColors"] = it }
        sanitizeTokenRules(root["settings"])?.let { root["settings"] = it }

        target.writeText(JsonOutput.toJson(root))
        return root
    }

    private fun sanitizeTokenRules(rules: Any?): List<Any?>? {
        val list = rules as? List<*> ?: return null
        return list.map { item ->
            val map = item as? Map<*, *> ?: return@map item
            val settings = map["settings"] as? Map<*, *> ?: return@map item
            val copy = LinkedHashMap<String, Any?>()
            map.forEach { (k, v) -> copy[k.toString()] = v }

            val sanitizedSettings = LinkedHashMap<String, Any?>()
            settings.forEach { (k, v) ->
                val key = k.toString()
                if ((key == "foreground" || key == "background") && v is String) {
                    normalizeColorForTm4e(v)?.let { sanitizedSettings[key] = it }
                } else {
                    sanitizedSettings[key] = v
                }
            }
            copy["settings"] = sanitizedSettings
            copy
        }
    }

    private fun normalizeColorForAndroid(raw: String): String? {
        val value = raw.trim()
        if (value.isEmpty()) return null
        if (value.equals("transparent", ignoreCase = true)) return "#00000000"

        if (value.startsWith("#")) {
            val hex = value.substring(1)
            if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
            val upper = hex.uppercase(Locale.US)
            return when (upper.length) {
                3 -> "#${upper[0]}${upper[0]}${upper[1]}${upper[1]}${upper[2]}${upper[2]}"
                4 -> "#${upper[3]}${upper[3]}${upper[0]}${upper[0]}${upper[1]}${upper[1]}${upper[2]}${upper[2]}"
                6 -> "#$upper"
                8 -> "#${upper.substring(6, 8)}${upper.substring(0, 6)}"
                else -> null
            }
        }

        val rgbaRegex = Regex(
            """rgba?\(\s*(\d{1,3})\s*,\s*(\d{1,3})\s*,\s*(\d{1,3})\s*(?:,\s*([0-9]*\.?[0-9]+)\s*)?\)""",
            RegexOption.IGNORE_CASE
        )
        val match = rgbaRegex.matchEntire(value) ?: return null
        val r = match.groupValues[1].toIntOrNull()?.coerceIn(0, 255) ?: return null
        val g = match.groupValues[2].toIntOrNull()?.coerceIn(0, 255) ?: return null
        val b = match.groupValues[3].toIntOrNull()?.coerceIn(0, 255) ?: return null
        val aRaw = match.groupValues[4]
        return if (aRaw.isEmpty()) {
            String.format(Locale.US, "#%02X%02X%02X", r, g, b)
        } else {
            val a = Math.round((aRaw.toDoubleOrNull() ?: 1.0).coerceIn(0.0, 1.0) * 255.0).toInt()
            String.format(Locale.US, "#%02X%02X%02X%02X", a, r, g, b)
        }
    }

    private fun normalizeColorForTm4e(raw: String): String? {
        val value = raw.trim()
        if (!value.startsWith("#")) return null
        val hex = value.substring(1)
        if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        val upper = hex.uppercase(Locale.US)
        return when (upper.length) {
            3 -> "#${upper[0]}${upper[0]}${upper[1]}${upper[1]}${upper[2]}${upper[2]}"
            4 -> "#${upper[0]}${upper[0]}${upper[1]}${upper[1]}${upper[2]}${upper[2]}${upper[3]}${upper[3]}"
            6, 8 -> "#$upper"
            else -> null
        }
    }

    private data class IndexEntryMeta(
        val displayName: String? = null,
        val type: String? = null,
        val aliases: List<String> = emptyList(),
        val embedded: List<String> = emptyList()
    )

    private fun extractStringField(block: String, key: String): String? {
        val regex = Regex("""["']?$key["']?\s*:\s*(?:"([^"]*)"|'([^']*)')""")
        val match = regex.find(block) ?: return null
        return (match.groupValues[1].ifEmpty { match.groupValues[2] }).takeIf { it.isNotBlank() }
    }

    private fun extractStringArray(block: String, key: String): List<String> {
        val arrayRegex = Regex("""["']?$key["']?\s*:\s*\[([^\]]*)]""")
        val body = arrayRegex.find(block)?.groupValues?.get(1) ?: return emptyList()
        val itemRegex = Regex(""""([^"]*)"|'([^']*)'""")
        return itemRegex.findAll(body)
            .map { (it.groupValues[1].ifEmpty { it.groupValues[2] }).trim().lowercase(Locale.US) }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
    }

    private fun prettifyId(id: String): String =
        id.split('-', '_').joinToString(" ") { part ->
            part.replaceFirstChar { ch -> ch.titlecase(Locale.US) }
        }

    private fun copyIfExists(source: File, target: File) {
        if (source.isFile) {
            source.copyTo(target, overwrite = true)
        }
    }
}