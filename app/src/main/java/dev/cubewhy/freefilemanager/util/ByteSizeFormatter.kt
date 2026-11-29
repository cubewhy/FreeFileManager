package dev.cubewhy.freefilemanager.util

import java.util.Locale

object ByteSizeFormatter {
    private val units = arrayOf("B", "KiB", "MiB", "GiB", "TiB", "PiB")

    fun format(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        if (safe < 1024L) return "${safe}B"
        var value = safe.toDouble()
        var unitIndex = 0
        while (value >= 1024.0 && unitIndex < units.lastIndex) {
            value /= 1024.0
            unitIndex++
        }
        return String.format(Locale.US, "%.2f%s", value, units[unitIndex])
    }
}