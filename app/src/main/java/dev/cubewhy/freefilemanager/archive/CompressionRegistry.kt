package dev.cubewhy.freefilemanager.archive

import java.io.File

class CompressionRegistry(cacheDir: File) {
    private val backends: List<CompressionBackend> = listOf(
        ZipCompressionBackend(cacheDir),
        SevenZCompressionBackend(cacheDir),
        TarCompressionBackend(cacheDir)
    )

    fun allBackends(): List<CompressionBackend> = backends

    fun findById(id: String): CompressionBackend =
        backends.firstOrNull { it.id == id } ?: backends.first()
}