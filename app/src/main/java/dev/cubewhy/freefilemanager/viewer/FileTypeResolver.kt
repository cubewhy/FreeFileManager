package dev.cubewhy.freefilemanager.viewer

enum class ViewerType {
    TEXT,
    HEX,
    IMAGE,
    AUDIO,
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
        "png", "jpg", "jpeg", "webp", "bmp", "gif", "heic", "heif", "svg"
    )

    private val audioExtensions = setOf(
        "mp3", "flac", "wav", "ogg", "opus", "m4a", "aac", "amr", "mid", "midi", "aiff", "wma"
    )

    private val archiveExtensions = setOf(
        "zip", "apk", "jar", "aar", "tar", "tgz", "gz", "7z"
    )

    fun resolve(fileName: String): ViewerType {
        val lower = fileName.lowercase()
        if (lower.endsWith(".tar.gz")) return ViewerType.ARCHIVE
        val ext = lower.substringAfterLast('.', "")
        return when (ext) {
            in archiveExtensions -> ViewerType.ARCHIVE
            in textExtensions -> ViewerType.TEXT
            in imageExtensions -> ViewerType.IMAGE
            in audioExtensions -> ViewerType.AUDIO
            else -> ViewerType.UNKNOWN
        }
    }
}