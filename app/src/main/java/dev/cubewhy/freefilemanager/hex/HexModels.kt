package dev.cubewhy.freefilemanager.hex

import android.util.Base64
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.util.Locale

enum class HexPaneFocus {
    HEX,
    ASCII
}

enum class HexEndianness(val label: String) {
    LITTLE("LE"),
    BIG("BE");

    fun toByteOrder(): ByteOrder =
        if (this == LITTLE) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
}

enum class HexSearchFormat(
    val label: String,
    val supportsEndianness: Boolean = false,
    val supportsCaseInsensitive: Boolean = false
) {
    HEX("Hex (supports ??)"),
    ASCII("ASCII", supportsCaseInsensitive = true),
    UNICODE("Unicode (UTF-16)", supportsEndianness = true, supportsCaseInsensitive = true),
    UTF8("UTF-8", supportsCaseInsensitive = true),
    GBK("GBK / GB18030", supportsCaseInsensitive = true),
    UTF32("UTF-32", supportsEndianness = true, supportsCaseInsensitive = true),
    SHIFT_JIS("Shift_JIS", supportsCaseInsensitive = true),
    INT8("Int8 (1B)"),
    INT16("Int16 (2B)", supportsEndianness = true),
    INT32("Int32 (4B)", supportsEndianness = true),
    INT64("Int64 (8B)", supportsEndianness = true),
    FLOAT32("Float32 (4B)", supportsEndianness = true),
    FLOAT64("Float64 (8B)", supportsEndianness = true)
}

enum class AddressFormat {
    HEX_PREFIX,
    HEX_PLAIN,
    DECIMAL,
    OCTAL,
    HEX_PERCENT;

    fun next(): AddressFormat {
        val values = entries
        return values[(ordinal + 1) % values.size]
    }

    fun format(offset: Long, fileSize: Long): String {
        val safe = offset.coerceAtLeast(0L)
        val width = if (fileSize > 0xFFFF_FFFFL) 10 else 8
        return when (this) {
            HEX_PREFIX -> "0x" + safe.toString(16).uppercase(Locale.US).padStart(width, '0')
            HEX_PLAIN -> safe.toString(16).uppercase(Locale.US).padStart(width, '0')
            DECIMAL -> safe.toString(10)
            OCTAL -> "0o" + safe.toString(8)
            HEX_PERCENT -> {
                val pct = if (fileSize <= 0L) 0.0 else (safe.toDouble() * 100.0 / fileSize.toDouble()).coerceIn(0.0, 100.0)
                val hex = "0x" + safe.toString(16).uppercase(Locale.US).padStart(width, '0')
                String.format(Locale.US, "%s (%.1f%%)", hex, pct)
            }
        }
    }
}

enum class PasteFormat {
    HEX,
    DECIMAL,
    BINARY,
    ASCII,
    BASE64
}

enum class CopyAsFormat(val label: String) {
    HEX_SPACED("Hex (DE AD BE EF)"),
    HEX_COMPACT("Hex (DEADBEEF)"),
    ASCII("ASCII text"),
    DECIMAL("Decimal (222 173 190 239)"),
    BINARY("Binary (11011110 ...)"),
    BASE64("Base64"),
    C_ARRAY("C / C++ Array"),
    KOTLIN_ARRAY("Kotlin ByteArray"),
    PYTHON_BYTES("Python bytes")
}

data class CompiledSearchPattern(
    val bytes: ByteArray,
    val mask: ByteArray,
    val asciiCaseInsensitive: Boolean = false,
    val utf16CaseStep: Int = 0,
    val utf16LittleEndian: Boolean = true
) {
    val length: Int get() = bytes.size

    fun matchesAt(buf: ByteArray, offset: Int): Boolean {
        if (offset < 0 || offset + bytes.size > buf.size) return false
        if (utf16CaseStep > 0) {
            var i = 0
            while (i < bytes.size) {
                val lo = if (utf16LittleEndian) buf[offset + i].toInt() and 0xFF else buf[offset + i + 1].toInt() and 0xFF
                val hi = if (utf16LittleEndian) buf[offset + i + 1].toInt() and 0xFF else buf[offset + i].toInt() and 0xFF
                val pLo = if (utf16LittleEndian) bytes[i].toInt() and 0xFF else bytes[i + 1].toInt() and 0xFF
                val pHi = if (utf16LittleEndian) bytes[i + 1].toInt() and 0xFF else bytes[i].toInt() and 0xFF
                if (hi == 0 && pHi == 0) {
                    if (toLowerAscii(lo) != toLowerAscii(pLo)) return false
                } else {
                    if (hi != pHi || lo != pLo) return false
                }
                i += utf16CaseStep
            }
            return true
        }
        if (asciiCaseInsensitive) {
            for (i in bytes.indices) {
                if (mask[i] == 0.toByte()) continue
                val a = buf[offset + i].toInt() and 0xFF
                val b = bytes[i].toInt() and 0xFF
                if (toLowerAscii(a) != toLowerAscii(b)) return false
            }
            return true
        }
        for (i in bytes.indices) {
            if (mask[i] == 0.toByte()) continue
            if (buf[offset + i] != bytes[i]) return false
        }
        return true
    }

    private fun toLowerAscii(v: Int): Int = if (v in 0x41..0x5A) v + 32 else v
}

object HexFormatCodec {

    fun parseAddress(input: String, currentOffset: Long, fileSize: Long): Long? {
        val raw = input.trim().replace("_", "").replace(" ", "")
        if (raw.isEmpty()) return null

        if (raw.endsWith("%")) {
            val pct = raw.dropLast(1).toDoubleOrNull() ?: return null
            if (pct < 0.0 || pct > 100.0) return null
            if (fileSize <= 0L) return 0L
            return ((fileSize - 1L) * (pct / 100.0)).toLong().coerceIn(0L, fileSize - 1L)
        }

        if (raw.startsWith("+") || raw.startsWith("-")) {
            val sign = if (raw.startsWith("-")) -1L else 1L
            val mag = parseUnsignedAddress(raw.substring(1)) ?: return null
            return (currentOffset + sign * mag).coerceAtLeast(0L)
        }

        return parseUnsignedAddress(raw)
    }

    private fun parseUnsignedAddress(text: String): Long? {
        if (text.isEmpty()) return null
        return when {
            text.startsWith("0x", ignoreCase = true) -> text.substring(2).toLongOrNull(16)
            text.startsWith("0o", ignoreCase = true) -> text.substring(2).toLongOrNull(8)
            text.endsWith("h", ignoreCase = true) -> text.dropLast(1).toLongOrNull(16)
            text.any { it in 'a'..'f' || it in 'A'..'F' } -> text.toLongOrNull(16)
            else -> text.toLongOrNull(16)
        }
    }

    fun parseAddressStrictHexOrDec(input: String): Long? {
        val raw = input.trim().replace("_", "")
        if (raw.isEmpty()) return null
        return when {
            raw.startsWith("0x", ignoreCase = true) -> raw.substring(2).toLongOrNull(16)
            raw.endsWith("h", ignoreCase = true) -> raw.dropLast(1).toLongOrNull(16)
            raw.any { it in 'a'..'f' || it in 'A'..'F' } -> raw.toLongOrNull(16)
            else -> raw.toLongOrNull(10)
        }
    }

    fun compileSearchPattern(
        query: String,
        format: HexSearchFormat,
        endianness: HexEndianness,
        ignoreCase: Boolean
    ): CompiledSearchPattern? {
        if (query.isEmpty()) return null
        return when (format) {
            HexSearchFormat.HEX -> compileHexWildcardPattern(query)
            HexSearchFormat.ASCII -> {
                val bytes = query.toByteArray(Charsets.US_ASCII)
                exactPattern(bytes, asciiCaseInsensitive = ignoreCase)
            }
            HexSearchFormat.UTF8 -> {
                val bytes = query.toByteArray(Charsets.UTF_8)
                exactPattern(bytes, asciiCaseInsensitive = ignoreCase)
            }
            HexSearchFormat.UNICODE -> {
                val cs = if (endianness == HexEndianness.LITTLE) Charsets.UTF_16LE else Charsets.UTF_16BE
                val bytes = query.toByteArray(cs)
                CompiledSearchPattern(
                    bytes = bytes,
                    mask = ByteArray(bytes.size) { 0xFF.toByte() },
                    utf16CaseStep = if (ignoreCase) 2 else 0,
                    utf16LittleEndian = endianness == HexEndianness.LITTLE
                )
            }
            HexSearchFormat.UTF32 -> {
                val csName = if (endianness == HexEndianness.LITTLE) "UTF-32LE" else "UTF-32BE"
                val cs = runCatching { Charset.forName(csName) }.getOrNull() ?: return null
                val text = if (ignoreCase) query.lowercase(Locale.ROOT) else query
                exactPattern(text.toByteArray(cs), asciiCaseInsensitive = false)
            }
            HexSearchFormat.GBK -> {
                val cs = runCatching { Charset.forName("GB18030") }
                    .recoverCatching { Charset.forName("GBK") }
                    .getOrNull() ?: return null
                exactPattern(query.toByteArray(cs), asciiCaseInsensitive = ignoreCase)
            }
            HexSearchFormat.SHIFT_JIS -> {
                val cs = runCatching { Charset.forName("Shift_JIS") }.getOrNull() ?: return null
                exactPattern(query.toByteArray(cs), asciiCaseInsensitive = ignoreCase)
            }
            HexSearchFormat.INT8 -> {
                val v = parseFlexibleLong(query) ?: return null
                if (v < Byte.MIN_VALUE || v > 0xFFL) return null
                exactPattern(byteArrayOf((v and 0xFFL).toByte()))
            }
            HexSearchFormat.INT16 -> {
                val v = parseFlexibleLong(query) ?: return null
                if (v < Short.MIN_VALUE || v > 0xFFFFL) return null
                val bb = ByteBuffer.allocate(2).order(endianness.toByteOrder()).putShort(v.toShort())
                exactPattern(bb.array())
            }
            HexSearchFormat.INT32 -> {
                val v = parseFlexibleLong(query) ?: return null
                if (v < Int.MIN_VALUE || v > 0xFFFF_FFFFL) return null
                val bb = ByteBuffer.allocate(4).order(endianness.toByteOrder()).putInt(v.toInt())
                exactPattern(bb.array())
            }
            HexSearchFormat.INT64 -> {
                val v = parseFlexibleLong(query) ?: return null
                val bb = ByteBuffer.allocate(8).order(endianness.toByteOrder()).putLong(v)
                exactPattern(bb.array())
            }
            HexSearchFormat.FLOAT32 -> {
                val v = query.trim().toFloatOrNull() ?: return null
                val bb = ByteBuffer.allocate(4).order(endianness.toByteOrder()).putFloat(v)
                exactPattern(bb.array())
            }
            HexSearchFormat.FLOAT64 -> {
                val v = query.trim().toDoubleOrNull() ?: return null
                val bb = ByteBuffer.allocate(8).order(endianness.toByteOrder()).putDouble(v)
                exactPattern(bb.array())
            }
        }
    }

    private fun compileHexWildcardPattern(raw: String): CompiledSearchPattern? {
        val tokens = raw.trim()
            .replace(",", " ")
            .replace(";", " ")
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }

        if (tokens.isEmpty()) return null
        val bytes = ArrayList<Byte>()
        val mask = ArrayList<Byte>()

        for (token in tokens) {
            val cleaned = token.removePrefix("0x").removePrefix("0X")
            if (cleaned == "?" || cleaned == "??") {
                bytes.add(0)
                mask.add(0)
                continue
            }
            if (cleaned.length % 2 != 0) {
                if (cleaned.length == 1 && cleaned[0].isHexDigit()) {
                    bytes.add(cleaned.toInt(16).toByte())
                    mask.add(0xFF.toByte())
                    continue
                }
                return null
            }
            var i = 0
            while (i < cleaned.length) {
                val pair = cleaned.substring(i, i + 2)
                if (pair == "??") {
                    bytes.add(0)
                    mask.add(0)
                } else {
                    val v = pair.toIntOrNull(16) ?: return null
                    bytes.add(v.toByte())
                    mask.add(0xFF.toByte())
                }
                i += 2
            }
        }
        if (bytes.isEmpty()) return null
        return CompiledSearchPattern(bytes.toByteArray(), mask.toByteArray())
    }

    private fun exactPattern(
        bytes: ByteArray,
        asciiCaseInsensitive: Boolean = false
    ): CompiledSearchPattern? {
        if (bytes.isEmpty()) return null
        return CompiledSearchPattern(
            bytes = bytes,
            mask = ByteArray(bytes.size) { 0xFF.toByte() },
            asciiCaseInsensitive = asciiCaseInsensitive
        )
    }

    private fun parseFlexibleLong(text: String): Long? {
        val s = text.trim().replace("_", "")
        return when {
            s.startsWith("0x", ignoreCase = true) -> s.substring(2).toLongOrNull(16)
            s.startsWith("-0x", ignoreCase = true) -> s.substring(3).toLongOrNull(16)?.unaryMinus()
            else -> s.toLongOrNull(10)
        }
    }

    fun parsePasteBytes(text: String, format: PasteFormat): ByteArray? {
        return when (format) {
            PasteFormat.HEX -> {
                val cleaned = text.trim()
                    .replace("0x", " ", ignoreCase = true)
                    .replace(Regex("[,;:\\[\\]{}]"), " ")
                val parts = cleaned.split(Regex("\\s+")).filter { it.isNotEmpty() }
                if (parts.isEmpty()) return null
                val out = ArrayList<Byte>()
                for (p in parts) {
                    if (p.length == 1) {
                        val v = p.toIntOrNull(16) ?: return null
                        out.add(v.toByte())
                    } else {
                        if (p.length % 2 != 0) return null
                        var i = 0
                        while (i < p.length) {
                            val v = p.substring(i, i + 2).toIntOrNull(16) ?: return null
                            out.add(v.toByte())
                            i += 2
                        }
                    }
                }
                out.toByteArray()
            }

            PasteFormat.DECIMAL -> {
                val parts = text.trim()
                    .split(Regex("[\\s,;]+"))
                    .filter { it.isNotEmpty() }
                if (parts.isEmpty()) return null
                val out = ByteArray(parts.size)
                for (i in parts.indices) {
                    val v = parts[i].toIntOrNull() ?: return null
                    if (v < -128 || v > 255) return null
                    out[i] = (v and 0xFF).toByte()
                }
                out
            }

            PasteFormat.BINARY -> {
                val bitsOnly = text.replace(Regex("[\\s,;]+"), "")
                if (bitsOnly.isEmpty() || bitsOnly.any { it != '0' && it != '1' }) return null
                val parts = text.trim().split(Regex("[\\s,;]+")).filter { it.isNotEmpty() }
                val out = ArrayList<Byte>()
                if (parts.size > 1 && parts.all { it.length in 1..8 }) {
                    for (p in parts) {
                        out.add(p.toInt(2).toByte())
                    }
                } else {
                    if (bitsOnly.length % 8 != 0) return null
                    var i = 0
                    while (i < bitsOnly.length) {
                        out.add(bitsOnly.substring(i, i + 8).toInt(2).toByte())
                        i += 8
                    }
                }
                out.toByteArray()
            }

            PasteFormat.ASCII -> {
                if (text.isEmpty()) null else text.toByteArray(Charsets.UTF_8)
            }

            PasteFormat.BASE64 -> {
                val cleaned = text.trim()
                if (cleaned.isEmpty()) return null
                runCatching { Base64.decode(cleaned, Base64.DEFAULT) }
                    .recoverCatching { Base64.decode(cleaned, Base64.URL_SAFE) }
                    .getOrNull()
                    ?.takeIf { it.isNotEmpty() }
            }
        }
    }

    fun formatBytes(bytes: ByteArray, format: CopyAsFormat): String {
        return when (format) {
            CopyAsFormat.HEX_SPACED ->
                bytes.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }

            CopyAsFormat.HEX_COMPACT ->
                bytes.joinToString("") { "%02X".format(it.toInt() and 0xFF) }

            CopyAsFormat.ASCII -> buildString(bytes.size) {
                for (b in bytes) {
                    val v = b.toInt() and 0xFF
                    append(if (v in 0x20..0x7E) v.toChar() else '.')
                }
            }

            CopyAsFormat.DECIMAL ->
                bytes.joinToString(" ") { (it.toInt() and 0xFF).toString() }

            CopyAsFormat.BINARY ->
                bytes.joinToString(" ") {
                    (it.toInt() and 0xFF).toString(2).padStart(8, '0')
                }

            CopyAsFormat.BASE64 ->
                Base64.encodeToString(bytes, Base64.NO_WRAP)

            CopyAsFormat.C_ARRAY -> {
                val body = bytes.joinToString(", ") { "0x%02X".format(it.toInt() and 0xFF) }
                "unsigned char data[${bytes.size}] = { $body };"
            }

            CopyAsFormat.KOTLIN_ARRAY -> {
                val body = bytes.joinToString(", ") { "0x%02X.toByte()".format(it.toInt() and 0xFF) }
                "byteArrayOf($body)"
            }

            CopyAsFormat.PYTHON_BYTES -> {
                val body = bytes.joinToString("") { "\\x%02x".format(it.toInt() and 0xFF) }
                "b\"$body\""
            }
        }
    }

    private fun Char.isHexDigit(): Boolean =
        this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
}