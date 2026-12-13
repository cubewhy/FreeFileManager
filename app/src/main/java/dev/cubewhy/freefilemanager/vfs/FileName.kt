package dev.cubewhy.freefilemanager.vfs

/**
 * The name of a single entry inside a directory.
 *
 * Construction is the only place a name is checked: holding a [FileName] proves that joining it
 * onto a parent addresses a direct child of that parent and nothing else. Every VFS operation that
 * turns a name into a location takes a [FileName], so untrusted strings (remote listings, archive
 * entries, user input) must be parsed at the boundary where they enter.
 */
@JvmInline
value class FileName private constructor(val value: String) {
    override fun toString(): String = value

    companion object {
        /** Parses [raw], failing fast with [IllegalArgumentException] if it is not a single component. */
        fun of(raw: String): FileName =
            requireNotNull(ofOrNull(raw)) { "Invalid file name: $raw" }

        fun ofOrNull(raw: String): FileName? =
            if (isSingleComponent(raw)) FileName(raw) else null

        /** Parses a '/'-separated relative path, or returns null unless every segment is a [FileName]. */
        fun pathOrNull(raw: String): List<FileName>? =
            raw.split('/').map { ofOrNull(it) ?: return null }

        private fun isSingleComponent(raw: String): Boolean =
            raw.isNotEmpty() &&
                    raw != "." &&
                    raw != ".." &&
                    raw.none { it == '/' || it == '\\' || it == '\u0000' }
    }
}
