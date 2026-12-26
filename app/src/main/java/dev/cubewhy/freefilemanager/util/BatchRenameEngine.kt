package dev.cubewhy.freefilemanager.util

import dev.cubewhy.freefilemanager.vfs.VfsNode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class BatchRenameMode {
    NAME,
    FULL_NAME,
    EXTENSION,
    REGEX
}

enum class BatchRenameCaseMode {
    NONE,
    UPPERCASE,
    LOWERCASE,
    CAPITALIZE
}

data class BatchRenameConfig(
    val pattern: String = "",
    val regexReplacement: String = "",
    val mode: BatchRenameMode = BatchRenameMode.FULL_NAME,
    val caseMode: BatchRenameCaseMode = BatchRenameCaseMode.NONE,
    val removeChars: String = "",
    val numberFormat: String = "(%01d)",
    val isPrefix: Boolean = false,
    val startIndex: Int = 1
)

data class BatchRenamePreviewItem(
    val node: VfsNode,
    val newName: String,
    val isInvalid: Boolean = false,
    val isDuplicate: Boolean = false
) {
    val isChanged: Boolean get() = newName != node.name
}

data class BatchRenamePlan(
    val items: List<BatchRenamePreviewItem>,
    val regexError: String? = null
) {
    val hasErrors: Boolean
        get() = regexError != null || items.any { it.isInvalid || it.isDuplicate }

    val changedCount: Int
        get() = items.count { it.isChanged && !it.isInvalid && !it.isDuplicate }

    val canConfirm: Boolean
        get() = !hasErrors && changedCount > 0
}

object BatchRenameEngine {

    private val DATE_FORMAT = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd", Locale.US)
    }

    private val TIME_FORMAT = ThreadLocal.withInitial {
        SimpleDateFormat("HH-mm-ss", Locale.US)
    }

    fun buildPlan(
        nodes: List<VfsNode>,
        config: BatchRenameConfig,
        nowMillis: Long = System.currentTimeMillis()
    ): BatchRenamePlan {
        if (nodes.isEmpty()) return BatchRenamePlan(emptyList())

        val compiledRegex = if (config.mode == BatchRenameMode.REGEX && config.pattern.isNotEmpty()) {
            try {
                Regex(config.pattern)
            } catch (e: Exception) {
                return BatchRenamePlan(
                    items = nodes.map { BatchRenamePreviewItem(it, it.name) },
                    regexError = e.message ?: "Invalid regex"
                )
            }
        } else {
            null
        }

        val hasExplicitNumberToken = config.pattern.contains("%A") ||
                (config.mode == BatchRenameMode.REGEX && config.regexReplacement.contains("%A"))
        val hasPerFileToken = config.pattern.contains("%F") ||
                config.pattern.contains("%N") ||
                config.pattern.contains("%E") ||
                config.pattern.contains("%D") ||
                config.pattern.contains("%T") ||
                config.pattern.contains("%S")

        val shouldAutoNumber = nodes.size > 1 &&
                !hasExplicitNumberToken &&
                config.mode != BatchRenameMode.EXTENSION &&
                config.mode != BatchRenameMode.REGEX &&
                config.pattern.isNotEmpty() &&
                (!hasPerFileToken || config.isPrefix)

        val rawNames = nodes.mapIndexed { index, node ->
            val number = config.startIndex + index
            val formattedNumber = formatNumber(config.numberFormat, number)
            val (stem, extNoDot, extWithDot) = splitName(node)

            var computed = when (config.mode) {
                BatchRenameMode.FULL_NAME -> {
                    if (config.pattern.isEmpty()) {
                        node.name
                    } else {
                        val expanded = expandTokens(config.pattern, node, stem, extNoDot, formattedNumber, nowMillis)
                        if (shouldAutoNumber) {
                            applyNumbering(expanded, formattedNumber, config.isPrefix, keepExtension = !node.isDirectory)
                        } else {
                            expanded
                        }
                    }
                }

                BatchRenameMode.NAME -> {
                    val newStem = if (config.pattern.isEmpty()) {
                        stem
                    } else {
                        val expanded = expandTokens(config.pattern, node, stem, extNoDot, formattedNumber, nowMillis)
                        if (shouldAutoNumber) {
                            if (config.isPrefix) "$formattedNumber$expanded" else "$expanded$formattedNumber"
                        } else {
                            expanded
                        }
                    }
                    newStem + extWithDot
                }

                BatchRenameMode.EXTENSION -> {
                    if (node.isDirectory) {
                        node.name
                    } else {
                        val expandedExt = expandTokens(config.pattern, node, stem, extNoDot, formattedNumber, nowMillis)
                            .trimStart('.')
                        if (expandedExt.isEmpty()) stem else "$stem.$expandedExt"
                    }
                }

                BatchRenameMode.REGEX -> {
                    if (compiledRegex == null) {
                        node.name
                    } else {
                        val expandedReplacement = expandTokens(
                            config.regexReplacement,
                            node,
                            stem,
                            extNoDot,
                            formattedNumber,
                            nowMillis
                        )
                        try {
                            compiledRegex.replace(node.name, expandedReplacement)
                        } catch (_: Exception) {
                            compiledRegex.replace(node.name, Regex.escapeReplacement(expandedReplacement))
                        }
                    }
                }
            }

            computed = applyPostProcessing(computed, node.isDirectory, config)
            computed.trim()
        }

        // Detect duplicate targets (case-sensitive match within the same batch)
        val nameCounts = rawNames.groupingBy { it }.eachCount()

        val items = nodes.mapIndexed { index, node ->
            val candidate = rawNames[index]
            val invalid = isInvalidFileName(candidate)
            val duplicate = !invalid && (nameCounts[candidate] ?: 0) > 1
            BatchRenamePreviewItem(
                node = node,
                newName = candidate,
                isInvalid = invalid,
                isDuplicate = duplicate
            )
        }

        return BatchRenamePlan(items = items)
    }

    private fun splitName(node: VfsNode): Triple<String, String, String> {
        if (node.isDirectory) return Triple(node.name, "", "")
        val lastDot = node.name.lastIndexOf('.')
        return if (lastDot > 0) {
            val stem = node.name.substring(0, lastDot)
            val extWithDot = node.name.substring(lastDot)
            val extNoDot = node.name.substring(lastDot + 1)
            Triple(stem, extNoDot, extWithDot)
        } else {
            Triple(node.name, "", "")
        }
    }

    private fun applyNumbering(
        name: String,
        formattedNumber: String,
        isPrefix: Boolean,
        keepExtension: Boolean
    ): String {
        if (isPrefix) return "$formattedNumber$name"
        if (!keepExtension) return "$name$formattedNumber"
        val lastDot = name.lastIndexOf('.')
        return if (lastDot > 0) {
            name.substring(0, lastDot) + formattedNumber + name.substring(lastDot)
        } else {
            "$name$formattedNumber"
        }
    }

    private fun applyPostProcessing(
        name: String,
        isDirectory: Boolean,
        config: BatchRenameConfig
    ): String {
        val transformPart: (String) -> String = { input ->
            var s = input
            if (config.removeChars.isNotEmpty()) {
                val toRemove = config.removeChars.toSet()
                s = s.filterNot { it in toRemove }
            }
            when (config.caseMode) {
                BatchRenameCaseMode.NONE -> s
                BatchRenameCaseMode.UPPERCASE -> s.uppercase(Locale.getDefault())
                BatchRenameCaseMode.LOWERCASE -> s.lowercase(Locale.getDefault())
                BatchRenameCaseMode.CAPITALIZE -> capitalizeWords(s)
            }
        }

        if (config.removeChars.isEmpty() && config.caseMode == BatchRenameCaseMode.NONE) {
            return name
        }

        return when (config.mode) {
            BatchRenameMode.NAME -> {
                if (isDirectory) {
                    transformPart(name)
                } else {
                    val lastDot = name.lastIndexOf('.')
                    if (lastDot > 0) {
                        transformPart(name.substring(0, lastDot)) + name.substring(lastDot)
                    } else {
                        transformPart(name)
                    }
                }
            }

            BatchRenameMode.EXTENSION -> {
                if (isDirectory) {
                    name
                } else {
                    val lastDot = name.lastIndexOf('.')
                    if (lastDot > 0) {
                        val transformedExt = transformPart(name.substring(lastDot + 1))
                        if (transformedExt.isEmpty()) name.substring(0, lastDot)
                        else "${name.substring(0, lastDot)}.$transformedExt"
                    } else {
                        name
                    }
                }
            }

            BatchRenameMode.FULL_NAME, BatchRenameMode.REGEX -> transformPart(name)
        }
    }

    private fun capitalizeWords(input: String): String {
        if (input.isEmpty()) return input
        val sb = StringBuilder(input.length)
        var capitalizeNext = true
        for (ch in input) {
            if (capitalizeNext && ch.isLetter()) {
                sb.append(ch.titlecaseChar())
                capitalizeNext = false
            } else {
                sb.append(ch.lowercaseChar())
                capitalizeNext = ch.isWhitespace() || ch == '_' || ch == '-' || ch == '.'
            }
        }
        return sb.toString()
    }

    private fun expandTokens(
        template: String,
        node: VfsNode,
        stem: String,
        extNoDot: String,
        formattedNumber: String,
        nowMillis: Long
    ): String {
        if (!template.contains('%')) return template
        val timestamp = if (node.lastModified > 0L) node.lastModified else nowMillis
        val date = Date(timestamp)
        val sb = StringBuilder(template.length + 16)
        var i = 0
        while (i < template.length) {
            val ch = template[i]
            if (ch == '%' && i + 1 < template.length) {
                when (template[i + 1]) {
                    'A' -> {
                        sb.append(formattedNumber)
                        i += 2
                        continue
                    }
                    'F' -> {
                        sb.append(node.name)
                        i += 2
                        continue
                    }
                    'N' -> {
                        sb.append(stem)
                        i += 2
                        continue
                    }
                    'E' -> {
                        sb.append(extNoDot)
                        i += 2
                        continue
                    }
                    'D' -> {
                        sb.append(DATE_FORMAT.get()?.format(date).orEmpty())
                        i += 2
                        continue
                    }
                    'T' -> {
                        sb.append(TIME_FORMAT.get()?.format(date).orEmpty())
                        i += 2
                        continue
                    }
                    'S' -> {
                        sb.append(node.size.coerceAtLeast(0L).toString())
                        i += 2
                        continue
                    }
                }
            }
            sb.append(ch)
            i++
        }
        return sb.toString()
    }

    fun formatNumber(format: String, number: Int): String {
        if (format.isEmpty()) return number.toString()
        return try {
            String.format(Locale.US, format, number)
        } catch (_: Exception) {
            number.toString()
        }
    }

    fun isInvalidFileName(name: String): Boolean {
        return name.isEmpty() ||
                name == "." ||
                name == ".." ||
                name.contains('/') ||
                name.contains('\\') ||
                name.contains('\u0000')
    }
}
