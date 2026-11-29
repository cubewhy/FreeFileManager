package dev.cubewhy.freefilemanager.viewer

enum class ViewerType {
    TEXT,
    HEX,
    IMAGE,
    ARCHIVE,
    UNKNOWN
}

object FileTypeResolver {
    private val textExtensions = setOf(
        "txt", "md", "log", "json", "xml", "yaml", "yml", "toml", "ini", "cfg", "conf",
        "properties", "gradle", "kts", "kt", "java", "c", "cpp", "h", "hpp", "rs", "go",
        "py", "js", "ts", "jsx", "tsx", "html", "htm", "css", "scss", "sh", "bash", "zsh",
        "nix", "sql", "csv", "smali", "gitignore", "env", "mk", "cmake"
    )

    private val imageExtensions = setOf(
        "png", "jpg", "jpeg", "webp", "bmp", "gif"
    )

    private val archiveExtensions = setOf(
        "zip", "apk", "jar", "aar", "tar", "tgz", "gz", "7z"
    )

    fun resolve(fileName: String): ViewerType {
        val lower = fileName.lowercase()
        if (lower.endsWith(".tar.gz")) return ViewerType.ARCHIVE
        val ext = lower.substringAfterLast('.', "")
        return when {
            ext in archiveExtensions -> ViewerType.ARCHIVE
            ext in textExtensions -> ViewerType.TEXT
            ext in imageExtensions -> ViewerType.IMAGE
            else -> ViewerType.UNKNOWN
        }
    }
}