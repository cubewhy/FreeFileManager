package dev.cubewhy.freefilemanager.vfs.remote

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ImpersonationLevel
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.security.bc.BCSecurityProvider
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.NamedPipe
import com.hierynomus.smbj.share.PipeShare
import dev.cubewhy.freefilemanager.vfs.remote.protocols.SmbOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.EnumSet
import java.util.concurrent.TimeUnit

data class SmbShareInfo(
    val name: String,
    val remark: String = "",
    val isHidden: Boolean = false
)

object SmbShareEnumerator {
    private const val STYPE_DISKTREE = 0x00000000
    private const val STYPE_MASK = 0x0FFFFFFF
    private const val STYPE_SPECIAL = 0x80000000.toInt()

    private const val PTYPE_REQUEST = 0
    private const val PTYPE_RESPONSE = 2
    private const val PTYPE_FAULT = 3
    private const val PTYPE_BIND = 11
    private const val PTYPE_BIND_ACK = 12

    private const val PFC_FIRST_FRAG = 0x01
    private const val PFC_LAST_FRAG = 0x02

    // srvsvc UUID: 4b324fc8-1670-01d3-1278-5a47bf6ee188 v3.0
    private val SRVSVC_UUID = byteArrayOf(
        0xC8.toByte(), 0x4F, 0x32, 0x4B,
        0x70, 0x16,
        0xD3.toByte(), 0x01,
        0x12, 0x78,
        0x5A, 0x47, 0xBF.toByte(), 0x6E, 0xE1.toByte(), 0x88.toByte()
    )

    // NDR Transfer Syntax UUID: 8a885d04-1ceb-11c9-9fe8-08002b104860 v2.0
    private val NDR_UUID = byteArrayOf(
        0x04, 0x5D, 0x88.toByte(), 0x8A.toByte(),
        0xEB.toByte(), 0x1C,
        0xC9.toByte(), 0x11,
        0x9F.toByte(), 0xE8.toByte(),
        0x08, 0x00, 0x2B, 0x10, 0x48, 0x60
    )

    suspend fun enumerateShares(options: SmbOptions): List<SmbShareInfo> = withContext(Dispatchers.IO) {
        val host = options.host.trim()
        if (host.isEmpty()) throw IOException("Host is required")
        val port = options.port.takeIf { it in 1..65535 } ?: 445

        val config = SmbConfig.builder()
            .withSecurityProvider(BCSecurityProvider())
            .withTimeout(10, TimeUnit.SECONDS)
            .withSoTimeout(15, TimeUnit.SECONDS)
            .withDfsEnabled(false)
            .build()

        val authCandidates = buildAuthCandidates(options)
        var lastError: Throwable? = null

        for (auth in authCandidates) {
            val client = SMBClient(config)
            try {
                client.connect(host, port).use { connection ->
                    connection.authenticate(auth).use { session ->
                        return@withContext querySharesOverSrvsvc(session, host)
                    }
                }
            } catch (t: Throwable) {
                lastError = t
            } finally {
                try { client.close() } catch (_: Throwable) {}
            }
        }

        throw (lastError as? IOException)
            ?: IOException(lastError?.message ?: "Failed to enumerate SMB shares", lastError)
    }

    private fun buildAuthCandidates(options: SmbOptions): List<AuthenticationContext> = when {
        options.anonymous -> listOf(
            AuthenticationContext.guest(),
            AuthenticationContext.anonymous()
        )
        options.username.isBlank() && options.password.isEmpty() -> listOf(
            AuthenticationContext.anonymous(),
            AuthenticationContext.guest()
        )
        else -> listOf(
            AuthenticationContext(
                options.username.trim(),
                options.password.toCharArray(),
                options.domain.trim().ifEmpty { null }
            )
        )
    }

    private fun querySharesOverSrvsvc(session: Session, host: String): List<SmbShareInfo> {
        val ipcShare = session.connectShare("IPC$") as? PipeShare
            ?: throw IOException("Failed to connect to IPC$ share")

        ipcShare.use { share ->
            val pipe = share.open(
                "srvsvc",
                SMB2ImpersonationLevel.Impersonation,
                EnumSet.of(AccessMask.GENERIC_READ, AccessMask.GENERIC_WRITE),
                null,
                SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OPEN,
                null
            )
            pipe.use { namedPipe ->
                val reader = PipeReader(namedPipe)

                // Step 1: DCE/RPC Bind to srvsvc v3.0
                namedPipe.write(buildBindPdu(callId = 1))
                val bindAck = reader.readSingleFragment()
                if (bindAck.size < 16 || (bindAck[2].toInt() and 0xFF) != PTYPE_BIND_ACK) {
                    throw IOException("DCE/RPC bind to srvsvc failed")
                }

                // Step 2: DCE/RPC NetrShareEnum (opnum 15, Level 1)
                val requestStub = buildNetShareEnumStub(host)
                namedPipe.write(buildRequestPdu(callId = 2, opnum = 15, stub = requestStub))
                val responseStub = reader.readReassembledResponseStub()

                return parseNetShareEnumLevel1Response(responseStub)
            }
        }
    }

    private fun buildBindPdu(callId: Int): ByteArray {
        val buf = ByteBuffer.allocate(72).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(5) // rpc_vers
        buf.put(0) // rpc_vers_minor
        buf.put(PTYPE_BIND.toByte())
        buf.put((PFC_FIRST_FRAG or PFC_LAST_FRAG).toByte())
        buf.putInt(0x00000010) // packed_drep: little-endian, ASCII, IEEE
        buf.putShort(72) // frag_length
        buf.putShort(0) // auth_length
        buf.putInt(callId)
        buf.putShort(4280) // max_xmit_frag
        buf.putShort(4280) // max_recv_frag
        buf.putInt(0) // assoc_group_id
        buf.put(1) // p_context_elem.n_context_elem
        buf.put(0); buf.put(0); buf.put(0) // reserved
        buf.putShort(0) // p_cont_id
        buf.put(1) // n_transfer_syn
        buf.put(0) // reserved
        buf.put(SRVSVC_UUID)
        buf.putInt(3) // srvsvc v3.0
        buf.put(NDR_UUID)
        buf.putInt(2) // NDR v2.0
        return buf.array()
    }

    private fun buildRequestPdu(callId: Int, opnum: Int, stub: ByteArray): ByteArray {
        val totalLen = 24 + stub.size
        val buf = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(5) // rpc_vers
        buf.put(0) // rpc_vers_minor
        buf.put(PTYPE_REQUEST.toByte())
        buf.put((PFC_FIRST_FRAG or PFC_LAST_FRAG).toByte())
        buf.putInt(0x00000010) // packed_drep
        buf.putShort(totalLen.toShort())
        buf.putShort(0) // auth_length
        buf.putInt(callId)
        buf.putInt(stub.size) // alloc_hint
        buf.putShort(0) // p_cont_id
        buf.putShort(opnum.toShort())
        buf.put(stub)
        return buf.array()
    }

    private fun buildNetShareEnumStub(serverName: String): ByteArray {
        val out = ByteArrayOutputStream()

        fun writeU32(v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 24) and 0xFF)
        }

        fun align4() {
            val rem = out.size() and 3
            if (rem != 0) repeat(4 - rem) { out.write(0) }
        }

        // ServerName ([in, string, unique] LPWSTR)
        val unc = "\\\\${serverName.trimStart('\\')}"
        val charCount = unc.length + 1
        writeU32(0x00020000) // Referent ID
        writeU32(charCount)  // MaxCount
        writeU32(0)          // Offset
        writeU32(charCount)  // ActualCount
        for (ch in unc) {
            val c = ch.code
            out.write(c and 0xFF)
            out.write((c ushr 8) and 0xFF)
        }
        out.write(0); out.write(0) // NUL terminator
        align4()

        // InfoStruct (SHARE_ENUM_STRUCT)
        writeU32(1)          // Level = 1
        writeU32(1)          // Union switch = 1
        writeU32(0x00020004) // ShareInfo1 referent ID
        writeU32(0)          // EntriesRead = 0
        writeU32(0)          // Buffer = NULL

        // PreferedMaximumLength
        writeU32(-1)         // 0xFFFFFFFF

        // ResumeHandle ([in, out, unique] DWORD*)
        writeU32(0x00020008) // Referent ID
        writeU32(0)          // ResumeHandle = 0

        return out.toByteArray()
    }

    private fun parseNetShareEnumLevel1Response(stub: ByteArray): List<SmbShareInfo> {
        val buf = ByteBuffer.wrap(stub).order(ByteOrder.LITTLE_ENDIAN)

        fun align4() {
            val rem = buf.position() and 3
            if (rem != 0) {
                val next = buf.position() + (4 - rem)
                if (next <= buf.limit()) buf.position(next)
            }
        }

        fun readConformantVaryingString(): String {
            align4()
            if (buf.remaining() < 12) return ""
            buf.int // maxCount
            val offset = buf.int
            val actualCount = buf.int
            if (actualCount <= 0) return ""
            val byteLen = actualCount * 2
            if (byteLen > buf.remaining()) return ""
            val bytes = ByteArray(byteLen)
            buf.get(bytes)
            val str = String(bytes, Charsets.UTF_16LE)
            val end = str.indexOf('\u0000')
            return (if (end >= 0) str.substring(0, end) else str).drop(offset.coerceAtLeast(0))
        }

        if (buf.remaining() < 20) return emptyList()
        val level = buf.int
        val switchVal = buf.int
        if (level != 1 || switchVal != 1) return emptyList()

        val containerRef = buf.int
        if (containerRef == 0) return emptyList()

        val entriesRead = buf.int
        val bufferRef = buf.int
        if (entriesRead <= 0 || bufferRef == 0) return emptyList()

        if (buf.remaining() < 4) return emptyList()
        val maxCount = buf.int
        val count = minOf(entriesRead, maxCount).coerceAtLeast(0)

        data class RawEntry(val nameRef: Int, val type: Int, val remarkRef: Int)
        val rawEntries = ArrayList<RawEntry>(count)
        repeat(count) {
            if (buf.remaining() < 12) return@repeat
            rawEntries += RawEntry(
                nameRef = buf.int,
                type = buf.int,
                remarkRef = buf.int
            )
        }

        val shares = mutableListOf<SmbShareInfo>()
        for (entry in rawEntries) {
            val name = if (entry.nameRef != 0) readConformantVaryingString() else ""
            val remark = if (entry.remarkRef != 0) readConformantVaryingString() else ""
            val baseType = entry.type and STYPE_MASK
            if (baseType != STYPE_DISKTREE || name.isBlank()) continue

            val isHidden = (entry.type and STYPE_SPECIAL) != 0 || name.endsWith('$')
            shares += SmbShareInfo(
                name = name,
                remark = remark,
                isHidden = isHidden
            )
        }

        return shares.sortedWith(
            compareBy<SmbShareInfo>({ it.isHidden }, { it.name.lowercase() })
        )
    }

    private class PipeReader(private val pipe: NamedPipe) {
        private var pending = ByteArray(0)
        private val scratch = ByteArray(8192)

        private fun ensureBytes(minCount: Int) {
            while (pending.size < minCount) {
                val read = pipe.read(scratch)
                if (read <= 0) {
                    throw IOException("Unexpected EOF while reading DCE/RPC pipe")
                }
                val combined = ByteArray(pending.size + read)
                System.arraycopy(pending, 0, combined, 0, pending.size)
                System.arraycopy(scratch, 0, combined, pending.size, read)
                pending = combined
            }
        }

        fun readSingleFragment(): ByteArray {
            ensureBytes(16)
            val fragLength = (pending[8].toInt() and 0xFF) or ((pending[9].toInt() and 0xFF) shl 8)
            if (fragLength < 16) throw IOException("Invalid DCE/RPC fragment length: $fragLength")
            ensureBytes(fragLength)
            val frag = pending.copyOfRange(0, fragLength)
            pending = if (pending.size > fragLength) {
                pending.copyOfRange(fragLength, pending.size)
            } else {
                ByteArray(0)
            }
            return frag
        }

        fun readReassembledResponseStub(): ByteArray {
            val stubOut = ByteArrayOutputStream()
            while (true) {
                val frag = readSingleFragment()
                val ptype = frag[2].toInt() and 0xFF
                val flags = frag[3].toInt() and 0xFF
                val authLength = (frag[10].toInt() and 0xFF) or ((frag[11].toInt() and 0xFF) shl 8)

                if (ptype == PTYPE_FAULT) {
                    throw IOException("SMB server returned DCE/RPC fault")
                }
                if (ptype != PTYPE_RESPONSE || frag.size < 24) {
                    throw IOException("Unexpected DCE/RPC response packet type: $ptype")
                }

                val trailer = if (authLength > 0) authLength + 8 else 0
                val stubEnd = (frag.size - trailer).coerceAtLeast(24)
                stubOut.write(frag, 24, stubEnd - 24)

                if ((flags and PFC_LAST_FRAG) != 0) break
            }
            return stubOut.toByteArray()
        }
    }
}