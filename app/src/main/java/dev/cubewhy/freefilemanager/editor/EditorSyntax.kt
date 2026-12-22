package dev.cubewhy.freefilemanager.editor

import io.github.rosemoe.sora.lang.EmptyLanguage
import io.github.rosemoe.sora.lang.Language
import java.util.Locale

data class SyntaxDefinition(
    val id: String,
    val displayName: String,
    val scopeName: String? = null,
    val extensions: Set<String> = emptySet(),
    val aliases: Set<String> = emptySet(),
    val firstLineMatch: String? = null,
    val grammarPath: String? = null,
    val languageConfigurationPath: String? = null,
    val embedded: List<String> = emptyList()
)

object SyntaxRegistry {
    const val PLAIN_ID = "plain"

    val PLAIN = SyntaxDefinition(
        id = PLAIN_ID,
        displayName = "Plain Text",
        extensions = setOf("txt", "log", "csv")
    )

    val ALL: List<SyntaxDefinition>
        get() = listOf(PLAIN) + TextMateManager.grammars()

    val supportedExtensions: Set<String>
        get() = buildSet {
            addAll(PLAIN.extensions)
            TextMateManager.grammars().forEach { def ->
                addAll(def.extensions)
                addAll(def.aliases.filter { it.length <= 12 && it.none(Char::isWhitespace) })
            }
        }

    fun findById(id: String): SyntaxDefinition {
        if (id == PLAIN_ID) return PLAIN
        val grammars = TextMateManager.grammars()
        return grammars.firstOrNull { it.id == id }
            ?: grammars.firstOrNull { it.scopeName == id }
            ?: grammars.firstOrNull { id.lowercase(Locale.US) in it.aliases }
            ?: PLAIN
    }

    fun detectForFileName(fileName: String): SyntaxDefinition {
        val lower = fileName.lowercase(Locale.US)
        val grammars = TextMateManager.grammars()

        // Exact filename match (e.g. Makefile, Dockerfile)
        grammars.firstOrNull { lower == it.id.lowercase(Locale.US) || lower in it.extensions }
            ?.let { return it }

        // File extension match (prefer grammar fileTypes over generic aliases)
        val ext = lower.substringAfterLast('.', "")
        if (ext.isNotEmpty()) {
            grammars.firstOrNull { ext in it.extensions }?.let { return it }
            grammars.firstOrNull { ext in it.aliases }?.let { return it }
            if (ext in PLAIN.extensions) return PLAIN
        }
        return PLAIN
    }

    fun detectForContent(firstLine: String): SyntaxDefinition? {
        if (firstLine.isBlank()) return null
        return TextMateManager.grammars().firstOrNull { def ->
            TextMateManager.firstLineRegex(def)?.containsMatchIn(firstLine) == true
        }
    }

    fun createLanguage(
        syntaxId: String,
        useTabs: Boolean,
        tabSize: Int = 4
    ): Language {
        if (syntaxId == PLAIN_ID) return plainLanguage(useTabs)
        return TextMateManager.createLanguage(syntaxId, useTabs, tabSize)
            ?: plainLanguage(useTabs)
    }

    private fun plainLanguage(useTabs: Boolean): Language = object : EmptyLanguage() {
        override fun useTab(): Boolean = useTabs
    }
}