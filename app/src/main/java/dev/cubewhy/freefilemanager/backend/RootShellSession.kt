package dev.cubewhy.freefilemanager.backend

import android.os.ParcelFileDescriptor
import android.os.Process as AndroidProcess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.UUID

data class ShellResult(
    val exitCode: Int,
    val output: String
)

data class RootPipeHandle(
    val inputStream: InputStream,
    val pid: Int?
)

class RootShellSession {
    private val mutex = Mutex()
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var process: Process? = null
    private var writer: BufferedWriter? = null
    private var reader: BufferedReader? = null

    fun isAlive(): Boolean = process?.isAlive == true

    @Synchronized
    fun ensureConnected(): Boolean {
        if (isAlive()) return true
        close()

        val candidates = listOf(
            listOf("su", "--mount-master"),
            listOf("su")
        )

        for (cmd in candidates) {
            val proc = try {
                ProcessBuilder(cmd)
                    .redirectErrorStream(true)
                    .start()
            } catch (_: Throwable) {
                continue
            }

            try {
                val out = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))
                val inp = BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8))

                out.write("id\n")
                out.flush()

                val line = inp.readLine()
                if (line != null && line.contains("uid=0")) {
                    this.process = proc
                    this.writer = out
                    this.reader = inp
                    return true
                }
            } catch (_: Throwable) {
            }

            runCatching { proc.destroy() }
        }

        close()
        return false
    }

    suspend fun exec(command: String): ShellResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAliveLocked()
            execLocked(command)
        }
    }

    suspend fun startBackgroundPipe(command: String): RootPipeHandle = withContext(Dispatchers.IO) {
        val pipe = ParcelFileDescriptor.createPipe()
        val myPid = AndroidProcess.myPid()
        val writeFd = pipe[1].fd

        val setupCmd = """
            if exec 3>/proc/$myPid/fd/$writeFd 2>/dev/null; then
              (
                $command
              ) >&3 2>/dev/null </dev/null &
              printf '%d\n' "${'$'}!"
              exec 3>&-
              true
            else
              false
            fi
        """.trimIndent()

        val result = try {
            exec(setupCmd)
        } catch (t: Throwable) {
            runCatching { pipe[0].close() }
            runCatching { pipe[1].close() }
            throw t
        } finally {
            runCatching { pipe[1].close() }
        }

        if (result.exitCode != 0) {
            runCatching { pipe[0].close() }
            throw IOException("Failed to open root stream pipe")
        }

        val childPid = result.output.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            ?.toIntOrNull()

        RootPipeHandle(
            inputStream = ParcelFileDescriptor.AutoCloseInputStream(pipe[0]),
            pid = childPid
        )
    }

    fun killBackgroundAsync(pid: Int) {
        if (pid <= 0 || !isAlive()) return
        cleanupScope.launch {
            runCatching {
                exec("pkill -TERM -P $pid 2>/dev/null; kill -TERM $pid 2>/dev/null; true")
            }
        }
    }

    fun close() {
        cleanupScope.launch {
            mutex.withLock {
                destroyLocked()
            }
        }
    }

    private fun ensureAliveLocked() {
        if (process?.isAlive == true && writer != null && reader != null) return
        destroyLocked()

        val proc = ProcessBuilder("su")
            .redirectErrorStream(true)
            .start()
        val w = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))
        val r = BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8))

        process = proc
        writer = w
        reader = r

        val verify = runCatching { execLocked("id -u") }.getOrNull()
        if (verify == null || verify.exitCode != 0 || verify.output.trim() != "0") {
            destroyLocked()
            throw IOException("Root access denied")
        }
    }

    private fun execLocked(command: String): ShellResult {
        val w = writer ?: throw IOException("Root shell is not connected")
        val r = reader ?: throw IOException("Root shell is not connected")

        val token = UUID.randomUUID().toString().replace("-", "")
        val markerPrefix = "__FFM_DONE_${token}:"
        val markerSuffix = "__"

        try {
            w.write("{\n")
            w.write(command)
            w.write("\n}\n")
            w.write("__ffm_rc=\$?\n")
            w.write("printf '\\n${markerPrefix}%d${markerSuffix}\\n' \"\$__ffm_rc\"\n")
            w.flush()

            val sb = StringBuilder()
            while (true) {
                val line = r.readLine() ?: run {
                    destroyLocked()
                    throw IOException("Root shell terminated unexpectedly")
                }
                if (line.startsWith(markerPrefix) && line.endsWith(markerSuffix)) {
                    val codeStr = line.substring(markerPrefix.length, line.length - markerSuffix.length)
                    val exitCode = codeStr.toIntOrNull() ?: 1
                    return ShellResult(exitCode, sb.toString())
                }
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(line)
            }
        } catch (e: IOException) {
            destroyLocked()
            throw e
        }
    }

    private fun destroyLocked() {
        runCatching {
            writer?.write("exit\n")
            writer?.flush()
        }
        runCatching { writer?.close() }
        runCatching { reader?.close() }
        runCatching { process?.destroy() }
        writer = null
        reader = null
        process = null
    }
}