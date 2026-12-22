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
        versionCode = 20
        versionName = "1.9.0"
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

        val outTextMate = outputDir.get().asFile.resolve("textmate")
        outTextMate.deleteRecursively()
        val outGrammars = outTextMate.resolve("grammars").apply { mkdirs() }
        val outThemes = outTextMate.resolve("themes").apply { mkdirs() }
        val outLicenses = outTextMate.resolve("licenses").apply { mkdirs() }

        val slurper = JsonSlurper()
        val grammarIndexMeta = parseShikiIndexMeta(repoRoot.resolve("packages/tm-grammars/index.mjs"))
        val themeIndexMeta = parseShikiIndexMeta(repoRoot.resolve("packages/tm-themes/index.mjs"))

        val grammarEntries = buildGrammarCatalog(tmGrammarsDir, outGrammars, slurper, grammarIndexMeta)
        val themeEntries = buildThemeCatalog(tmThemesDir, outThemes, slurper, themeIndexMeta)

        copyIfExists(repoRoot.resolve("packages/tm-grammars/NOTICE"), outLicenses.resolve("GRAMMARS-NOTICE"))
        copyIfExists(repoRoot.resolve("packages/tm-themes/NOTICE"), outLicenses.resolve("THEMES-NOTICE"))

        outTextMate.resolve("grammars-catalog.json").writeText(
            JsonOutput.toJson(mapOf("grammars" to grammarEntries))
        )
        outTextMate.resolve("themes-catalog.json").writeText(
            JsonOutput.toJson(mapOf("themes" to themeEntries))
        )
    }

    private fun buildGrammarCatalog(
        srcDir: File,
        outDir: File,
        slurper: JsonSlurper,
        indexMeta: Map<String, IndexEntryMeta>
    ): List<Map<String, Any?>> {
        val files = srcDir.listFiles { file -> file.isFile && file.extension == "json" }
            ?.sortedBy { it.name }
            .orEmpty()

        val result = mutableListOf<Map<String, Any?>>()
        for (file in files) {
            val id = file.nameWithoutExtension
            val parsed = runCatching { slurper.parse(file) as? Map<*, *> }.getOrNull() ?: continue
            val scopeName = (parsed["scopeName"] as? String)?.takeIf { it.isNotBlank() } ?: continue
            val meta = indexMeta[id]

            val displayName = (meta?.displayName)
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
                meta?.aliases?.forEach { add(it) }
                (parsed["name"] as? String)?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() }?.let(::add)
                add(id.lowercase(Locale.US))
            }.toList()

            val embedded = meta?.embedded.orEmpty()
            val firstLineMatch = (parsed["firstLineMatch"] as? String)?.takeIf { it.isNotBlank() }

            file.copyTo(outDir.resolve(file.name), overwrite = true)

            result.add(
                linkedMapOf<String, Any?>(
                    "id" to id,
                    "displayName" to displayName,
                    "scopeName" to scopeName,
                    "path" to "textmate/grammars/${file.name}",
                    "extensions" to extensions,
                    "aliases" to aliases,
                    "embedded" to embedded,
                    "firstLineMatch" to firstLineMatch
                )
            )
        }
        return result.sortedBy { (it["displayName"] as String).lowercase(Locale.US) }
    }

    private fun buildThemeCatalog(
        srcDir: File,
        outDir: File,
        slurper: JsonSlurper,
        indexMeta: Map<String, IndexEntryMeta>
    ): List<Map<String, Any>> {
        val files = srcDir.listFiles { file -> file.isFile && file.extension == "json" }
            ?.sortedBy { it.name }
            .orEmpty()

        val result = mutableListOf<Map<String, Any>>()
        for (file in files) {
            val id = file.nameWithoutExtension
            val parsed = sanitizeAndCopyTheme(slurper, file, outDir.resolve(file.name)) ?: continue
            val meta = indexMeta[id]

            val displayName = (meta?.displayName)
                ?: (parsed["name"] as? String)?.takeIf { it.isNotBlank() }
                ?: prettifyId(id)

            val rawType = (meta?.type ?: (parsed["type"] as? String)).orEmpty().lowercase(Locale.US)
            val isDark = if (rawType == "light") false else if (rawType == "dark") true else !id.contains("light")

            result.add(
                linkedMapOf<String, Any>(
                    "id" to id,
                    "displayName" to displayName,
                    "isDark" to isDark,
                    "path" to "textmate/themes/${file.name}"
                )
            )
        }
        return result.sortedBy { (it["displayName"] as String).lowercase(Locale.US) }
    }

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

    /** Converts CSS/VS Code colors to Android Color.parseColor format (#RRGGBB or #AARRGGBB). */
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
            val a = ((aRaw.toDoubleOrNull() ?: 1.0).coerceIn(0.0, 1.0) * 255.0).roundToInt()
            String.format(Locale.US, "#%02X%02X%02X%02X", a, r, g, b)
        }
    }

    /** Expands #RGB/#RGBA and drops invalid strings while preserving CSS #RRGGBBAA order for TM4E. */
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

    private fun parseShikiIndexMeta(file: File): Map<String, IndexEntryMeta> {
        if (!file.isFile) return emptyMap()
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
                        val block = text.substring(blockStart, i + 1)
                        val name = extractStringField(block, "name")
                        if (!name.isNullOrBlank()) {
                            out[name] = IndexEntryMeta(
                                displayName = extractStringField(block, "displayName"),
                                type = extractStringField(block, "type"),
                                aliases = extractStringArray(block, "aliases"),
                                embedded = extractStringArray(block, "embedded")
                            )
                        }
                        blockStart = -1
                    }
                }
            }
        }
        return out
    }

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