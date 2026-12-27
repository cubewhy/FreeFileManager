package dev.cubewhy.freefilemanager.viewer

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.content.ContextCompat
import dev.cubewhy.freefilemanager.backend.BackendManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.atomic.AtomicInteger

enum class ApkInstallBackend {
    PACKAGE_INSTALLER,
    ROOT,
    SHIZUKU;

    val isPrivileged: Boolean
        get() = this == ROOT || this == SHIZUKU
}

data class ApkInstallOptions(
    val replaceExisting: Boolean = true,
    val allowDowngrade: Boolean = false,
    val grantAllPermissions: Boolean = false,
    val allowTestPackages: Boolean = false,
    val bypassLowTargetSdk: Boolean = false,
    val installerPackageName: String = ""
) {
    fun toPmArgs(): List<String> = buildList {
        if (replaceExisting) add("-r")
        if (allowDowngrade) add("-d")
        if (grantAllPermissions) add("-g")
        if (allowTestPackages) add("-t")
        if (bypassLowTargetSdk && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            add("--bypass-low-target-sdk-block")
        }
        val source = installerPackageName.trim()
        if (source.isNotEmpty()) {
            add("-i")
            add(source)
        }
    }
}

sealed interface ApkInstallResult {
    data object Success : ApkInstallResult
    data object Cancelled : ApkInstallResult
    data class DowngradeConflict(val detail: String) : ApkInstallResult
    data class SignatureConflict(val detail: String) : ApkInstallResult
    data class Error(val message: String) : ApkInstallResult
}

object ApkInstaller {
    private val requestCodeCounter = AtomicInteger(4000)
    private val sessionIdRegex = Regex("""\[(\d+)]""")

    suspend fun install(
        context: Context,
        apkFile: File,
        backend: ApkInstallBackend,
        options: ApkInstallOptions,
        backendManager: BackendManager
    ): ApkInstallResult = install(
        context = context,
        apkFiles = listOf(apkFile),
        backend = backend,
        options = options,
        backendManager = backendManager
    )

    suspend fun install(
        context: Context,
        apkFiles: List<File>,
        backend: ApkInstallBackend,
        options: ApkInstallOptions,
        backendManager: BackendManager
    ): ApkInstallResult {
        if (apkFiles.isEmpty()) {
            return ApkInstallResult.Error("No APK files to install")
        }
        return when (backend) {
            ApkInstallBackend.PACKAGE_INSTALLER -> installWithPackageInstaller(context, apkFiles)
            ApkInstallBackend.ROOT -> installWithRoot(apkFiles, options)
            ApkInstallBackend.SHIZUKU -> installWithShizuku(apkFiles, options, backendManager)
        }
    }

    suspend fun uninstall(
        context: Context,
        packageName: String,
        backend: ApkInstallBackend,
        backendManager: BackendManager
    ): ApkInstallResult = when (backend) {
        ApkInstallBackend.PACKAGE_INSTALLER -> uninstallWithPackageInstaller(context, packageName)
        ApkInstallBackend.ROOT -> uninstallWithRoot(packageName)
        ApkInstallBackend.SHIZUKU -> uninstallWithShizuku(packageName, backendManager)
    }

    @SuppressLint("RequestInstallPackagesPolicy")
    private suspend fun installWithPackageInstaller(
        context: Context,
        apkFiles: List<File>
    ): ApkInstallResult = withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        val action = "${context.packageName}.APK_INSTALL_RESULT_${requestCodeCounter.incrementAndGet()}"
        val resultDeferred = CompletableDeferred<ApkInstallResult>()

        val receiver = object : BroadcastReceiver() {
            @SuppressLint("UnsafeIntentLaunch")
            override fun onReceive(ctx: Context, intent: Intent) {
                val status = intent.getIntExtra(
                    PackageInstaller.EXTRA_STATUS,
                    PackageInstaller.STATUS_FAILURE
                )
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                when (status) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        val confirmIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(Intent.EXTRA_INTENT)
                        }
                        if (confirmIntent != null) {
                            confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { context.startActivity(confirmIntent) }
                                .onFailure {
                                    resultDeferred.complete(
                                        ApkInstallResult.Error(it.message ?: "Cannot open installer")
                                    )
                                }
                        } else {
                            resultDeferred.complete(ApkInstallResult.Error("Missing confirmation intent"))
                        }
                    }
                    PackageInstaller.STATUS_SUCCESS -> {
                        resultDeferred.complete(ApkInstallResult.Success)
                    }
                    PackageInstaller.STATUS_FAILURE_ABORTED -> {
                        resultDeferred.complete(ApkInstallResult.Cancelled)
                    }
                    else -> {
                        resultDeferred.complete(
                            classifyFailure(msg.ifEmpty { "Install failed (status=$status)" })
                        )
                    }
                }
            }
        }

        val appCtx = context.applicationContext
        ContextCompat.registerReceiver(
            appCtx,
            receiver,
            IntentFilter(action),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        var session: PackageInstaller.Session? = null
        try {
            val totalSize = apkFiles.sumOf { it.length() }
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setSize(totalSize)
            }
            val sessionId = installer.createSession(params)
            session = installer.openSession(sessionId)

            apkFiles.forEachIndexed { index, file ->
                val splitName = if (index == 0) "base.apk" else "split_$index.apk"
                FileInputStream(file).use { input ->
                    session.openWrite(splitName, 0, file.length()).use { out ->
                        input.copyTo(out, 64 * 1024)
                        session.fsync(out)
                    }
                }
            }

            val callbackIntent = Intent(action).setPackage(appCtx.packageName)
            val pendingFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pendingIntent = PendingIntent.getBroadcast(
                appCtx,
                sessionId,
                callbackIntent,
                pendingFlags
            )
            session.commit(pendingIntent.intentSender)
            session.close()
            session = null

            resultDeferred.await()
        } catch (t: Throwable) {
            try { session?.abandon() } catch (_: Throwable) {}
            try { session?.close() } catch (_: Throwable) {}
            ApkInstallResult.Error(t.message ?: "PackageInstaller error")
        } finally {
            try { appCtx.unregisterReceiver(receiver) } catch (_: Throwable) {}
        }
    }

    private suspend fun uninstallWithPackageInstaller(
        context: Context,
        packageName: String
    ): ApkInstallResult = withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        val action = "${context.packageName}.APK_UNINSTALL_RESULT_${requestCodeCounter.incrementAndGet()}"
        val resultDeferred = CompletableDeferred<ApkInstallResult>()

        val receiver = object : BroadcastReceiver() {
            @SuppressLint("UnsafeIntentLaunch")
            override fun onReceive(ctx: Context, intent: Intent) {
                val status = intent.getIntExtra(
                    PackageInstaller.EXTRA_STATUS,
                    PackageInstaller.STATUS_FAILURE
                )
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                when (status) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        val confirmIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(Intent.EXTRA_INTENT)
                        }
                        if (confirmIntent != null) {
                            confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { context.startActivity(confirmIntent) }
                                .onFailure {
                                    resultDeferred.complete(
                                        ApkInstallResult.Error(it.message ?: "Cannot open uninstaller")
                                    )
                                }
                        }
                    }
                    PackageInstaller.STATUS_SUCCESS -> resultDeferred.complete(ApkInstallResult.Success)
                    PackageInstaller.STATUS_FAILURE_ABORTED -> resultDeferred.complete(ApkInstallResult.Cancelled)
                    else -> resultDeferred.complete(ApkInstallResult.Error(msg.ifEmpty { "Uninstall failed" }))
                }
            }
        }

        val appCtx = context.applicationContext
        ContextCompat.registerReceiver(
            appCtx,
            receiver,
            IntentFilter(action),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        try {
            val callbackIntent = Intent(action).setPackage(appCtx.packageName)
            val pendingFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pendingIntent = PendingIntent.getBroadcast(
                appCtx,
                requestCodeCounter.incrementAndGet(),
                callbackIntent,
                pendingFlags
            )
            installer.uninstall(packageName, pendingIntent.intentSender)
            resultDeferred.await()
        } catch (t: Throwable) {
            ApkInstallResult.Error(t.message ?: "Uninstall error")
        } finally {
            try { appCtx.unregisterReceiver(receiver) } catch (_: Throwable) {}
        }
    }

    private suspend fun installWithRoot(
        apkFiles: List<File>,
        options: ApkInstallOptions
    ): ApkInstallResult = withContext(Dispatchers.IO) {
        val argsJoined = options.toPmArgs().joinToString(" ") { shellQuote(it) }

        // Fast path for a single APK
        if (apkFiles.size == 1) {
            val apkFile = apkFiles.first()
            val command = "cmd package install $argsJoined -S ${apkFile.length()}"
            return@withContext runCatching {
                val (exitCode, output) = execSuWithStdin(command, apkFile)
                parseShellInstallResult(exitCode, output)
            }.getOrElse { err ->
                ApkInstallResult.Error(err.message ?: "Root install failed")
            }
        }

        // Multi-APK session installation (install-create -> install-write -> install-commit)
        val totalSize = apkFiles.sumOf { it.length() }
        var sessionId: String? = null
        try {
            val createCmd = "cmd package install-create $argsJoined -S $totalSize"
            val (createExit, createOut) = execSu(createCmd)
            sessionId = sessionIdRegex.find(createOut)?.groupValues?.get(1)
            if (createExit != 0 || sessionId == null) {
                return@withContext classifyFailure(
                    createOut.ifEmpty { "Root install-create failed (exit=$createExit)" }
                )
            }

            apkFiles.forEachIndexed { index, file ->
                val splitName = if (index == 0) "base.apk" else "split_$index.apk"
                val writeCmd = "cmd package install-write -S ${file.length()} $sessionId $splitName -"
                val (writeExit, writeOut) = execSuWithStdin(writeCmd, file)
                if (writeExit != 0 || !writeOut.contains("Success", ignoreCase = true)) {
                    try { execSu("cmd package install-abandon $sessionId") } catch (_: Throwable) {}
                    return@withContext classifyFailure(
                        writeOut.ifEmpty { "Root install-write failed for $splitName (exit=$writeExit)" }
                    )
                }
            }

            val (commitExit, commitOut) = execSu("cmd package install-commit $sessionId")
            parseShellInstallResult(commitExit, commitOut)
        } catch (t: Throwable) {
            sessionId?.let { id -> try { execSu("cmd package install-abandon $id") } catch (_: Throwable) {} }
            ApkInstallResult.Error(t.message ?: "Root install failed")
        }
    }

    private fun execSu(command: String): Pair<Int, String> {
        val process = ProcessBuilder("su", "-c", command)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
        val exitCode = process.waitFor()
        return exitCode to output
    }

    private fun execSuWithStdin(command: String, inputFile: File): Pair<Int, String> {
        val process = ProcessBuilder("su", "-c", command)
            .redirectErrorStream(true)
            .start()
        FileInputStream(inputFile).use { input ->
            process.outputStream.use { out ->
                input.copyTo(out, 64 * 1024)
                out.flush()
            }
        }
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
        val exitCode = process.waitFor()
        return exitCode to output
    }

    private suspend fun uninstallWithRoot(packageName: String): ApkInstallResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val (exitCode, output) = execSu("cmd package uninstall ${shellQuote(packageName)}")
                if (exitCode == 0 && output.contains("Success", ignoreCase = true)) {
                    ApkInstallResult.Success
                } else {
                    ApkInstallResult.Error(output.ifEmpty { "Root uninstall failed (exit=$exitCode)" })
                }
            }.getOrElse { err ->
                ApkInstallResult.Error(err.message ?: "Root uninstall failed")
            }
        }

    private suspend fun installWithShizuku(
        apkFiles: List<File>,
        options: ApkInstallOptions,
        backendManager: BackendManager
    ): ApkInstallResult = withContext(Dispatchers.IO) {
        val args = options.toPmArgs().toTypedArray()

        if (apkFiles.size == 1) {
            val apkFile = apkFiles.first()
            val pfd = ParcelFileDescriptor.open(apkFile, ParcelFileDescriptor.MODE_READ_ONLY)
            return@withContext try {
                val raw = backendManager.installApkViaShizuku(
                    pfd = pfd,
                    size = apkFile.length(),
                    args = args
                )
                parseShizukuInstallRaw(raw)
            } catch (t: Throwable) {
                ApkInstallResult.Error(t.message ?: "Shizuku install failed")
            } finally {
                try { pfd.close() } catch (_: Throwable) {}
            }
        }

        val pfds = mutableListOf<ParcelFileDescriptor>()
        try {
            apkFiles.forEach { file ->
                pfds += ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            val sizes = apkFiles.map { it.length() }.toLongArray()
            val raw = backendManager.installApksViaShizuku(
                pfds = pfds.toTypedArray(),
                sizes = sizes,
                args = args
            )
            parseShizukuInstallRaw(raw)
        } catch (t: Throwable) {
            ApkInstallResult.Error(t.message ?: "Shizuku split install failed")
        } finally {
            pfds.forEach { try { it.close() } catch (_: Throwable) {} }
        }
    }

    private fun parseShizukuInstallRaw(raw: String): ApkInstallResult {
        val exitCode = raw.substringBefore('\n').toIntOrNull() ?: -1
        val output = raw.substringAfter('\n', "").trim()
        return parseShellInstallResult(exitCode, output)
    }

    private suspend fun uninstallWithShizuku(
        packageName: String,
        backendManager: BackendManager
    ): ApkInstallResult = withContext(Dispatchers.IO) {
        runCatching {
            val raw = backendManager.uninstallViaShizuku(packageName)
            val exitCode = raw.substringBefore('\n').toIntOrNull() ?: -1
            val output = raw.substringAfter('\n', "").trim()
            if (exitCode == 0 && output.contains("Success", ignoreCase = true)) {
                ApkInstallResult.Success
            } else {
                ApkInstallResult.Error(output.ifEmpty { "Shizuku uninstall failed" })
            }
        }.getOrElse { err ->
            ApkInstallResult.Error(err.message ?: "Shizuku uninstall failed")
        }
    }

    private fun parseShellInstallResult(exitCode: Int, output: String): ApkInstallResult {
        if (exitCode == 0 && output.contains("Success", ignoreCase = true)) {
            return ApkInstallResult.Success
        }
        return classifyFailure(output.ifEmpty { "Install failed (exit=$exitCode)" })
    }

    private fun classifyFailure(message: String): ApkInstallResult {
        val upper = message.uppercase()
        return when {
            upper.contains("INSTALL_FAILED_VERSION_DOWNGRADE") ||
                    upper.contains("VERSION_DOWNGRADE") ->
                ApkInstallResult.DowngradeConflict(message)
            upper.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE") ||
                    upper.contains("INSTALL_PARSE_FAILED_INCONSISTENT_CERTIFICATES") ||
                    upper.contains("SIGNATURES DO NOT MATCH") ||
                    upper.contains("UPDATE_INCOMPATIBLE") ->
                ApkInstallResult.SignatureConflict(message)
            else -> ApkInstallResult.Error(message)
        }
    }

    private fun shellQuote(arg: String): String = "'${arg.replace("'", "'\"'\"'")}'"
}