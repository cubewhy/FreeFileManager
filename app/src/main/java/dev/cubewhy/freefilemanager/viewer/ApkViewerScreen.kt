package dev.cubewhy.freefilemanager.viewer

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.archive.ArchivePasswordCancelledException
import dev.cubewhy.freefilemanager.backend.BackendManager
import dev.cubewhy.freefilemanager.backend.BackendMode
import dev.cubewhy.freefilemanager.util.ByteSizeFormatter
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import kotlinx.coroutines.launch

class ApkViewerOpener(
    private val backendManager: BackendManager,
    private val isRootAvailable: () -> Boolean,
    private val isShizukuAvailable: () -> Boolean,
    private val onOpenAsArchive: (VfsNode) -> Unit
) : ViewerOpener {
    override val id: String = "apk"
    override val labelRes: Int = R.string.viewer_apk
    override val icon = Icons.Default.Android
    override val fileIconTint = Color(0xFF3DDC84)
    override val priority: Int = 20
    override val supportsThumbnail: Boolean = true
    override val supportedExtensions: Set<String> = setOf("apk", "apks", "xapk", "apkm")

    override suspend fun loadThumbnail(
        context: Context,
        node: VfsNode,
        vfsManager: VfsManager,
        sizePx: Int
    ): Bitmap? {
        return ApkMetadataParser.loadIconThumbnail(context, node, sizePx)
    }

    @Composable
    override fun Content(
        node: VfsNode,
        vfsManager: VfsManager,
        onClose: () -> Unit,
        onMessage: (String) -> Unit
    ) {
        ApkViewerScreen(
            node = node,
            vfsManager = vfsManager,
            backendManager = backendManager,
            rootAvailable = isRootAvailable(),
            shizukuAvailable = isShizukuAvailable(),
            onOpenAsArchive = { onOpenAsArchive(node) },
            onClose = onClose,
            onMessage = onMessage
        )
    }
}

private enum class ApkConflictType {
    DOWNGRADE,
    SIGNATURE_MISMATCH,
    BOTH
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApkViewerScreen(
    node: VfsNode,
    vfsManager: VfsManager,
    backendManager: BackendManager,
    rootAvailable: Boolean,
    shizukuAvailable: Boolean,
    onOpenAsArchive: () -> Unit,
    onClose: () -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val successMsg = stringResource(R.string.apk_install_success)
    val cancelledMsg = stringResource(R.string.apk_install_cancelled)
    val installingText = stringResource(R.string.apk_installing)
    val uninstallingText = stringResource(R.string.apk_uninstalling)

    var apkInfo by remember(node.uri) { mutableStateOf<ParsedApkInfo?>(null) }

    DisposableEffect(node.uri) {
        onDispose {
            apkInfo?.tempFile?.delete()
            apkInfo?.tempDir?.deleteRecursively()
        }
    }

    var isLoading by remember(node.uri) { mutableStateOf(true) }
    var busyMessage by remember(node.uri) { mutableStateOf<String?>(null) }
    var conflictDialog by remember(node.uri) { mutableStateOf<ApkConflictType?>(null) }
    var showInstallSuccessDialog by remember(node.uri) { mutableStateOf(false) }

    val defaultBackend = remember(backendManager.currentMode, rootAvailable, shizukuAvailable) {
        when (backendManager.currentMode) {
            BackendMode.ROOT -> if (rootAvailable) ApkInstallBackend.ROOT else ApkInstallBackend.PACKAGE_INSTALLER
            BackendMode.SHIZUKU -> if (shizukuAvailable) ApkInstallBackend.SHIZUKU else ApkInstallBackend.PACKAGE_INSTALLER
            BackendMode.NO_ROOT -> ApkInstallBackend.PACKAGE_INSTALLER
        }
    }
    var selectedBackend by remember(defaultBackend) { mutableStateOf(defaultBackend) }
    var advancedExpanded by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(ApkInstallOptions()) }

    LaunchedEffect(node.uri) {
        isLoading = true
        runCatching {
            ApkMetadataParser.parse(context, node, vfsManager)
        }.onSuccess { parsed ->
            apkInfo = parsed
            isLoading = false
        }.onFailure { err ->
            isLoading = false
            if (err is ArchivePasswordCancelledException) {
                onClose()
            } else {
                onMessage(err.message ?: "Error")
            }
        }
    }

    DisposableEffect(node.uri) {
        onDispose {
            apkInfo?.tempFile?.delete()
        }
    }

    fun refreshInstalledComparison() {
        val current = apkInfo ?: return
        val updated = ApkMetadataParser.queryInstalledComparison(
            pm = context.packageManager,
            packageName = current.packageName,
            apkVersionCode = current.versionCode,
            apkSha256Set = current.signatures.map { it.sha256 }.toSet()
        )
        apkInfo = current.copy(installedComparison = updated)
    }

    fun performInstall(effectiveOptions: ApkInstallOptions, fromConflictRetry: Boolean = false) {
        val info = apkInfo ?: return
        scope.launch {
            busyMessage = installingText
            val result = ApkInstaller.install(
                context = context,
                apkFiles = info.apkFiles,
                backend = selectedBackend,
                options = effectiveOptions,
                backendManager = backendManager
            )
            busyMessage = null
            when (result) {
                ApkInstallResult.Success -> {
                    refreshInstalledComparison()
                    showInstallSuccessDialog = true
                }
                ApkInstallResult.Cancelled -> onMessage(cancelledMsg)
                is ApkInstallResult.DowngradeConflict -> {
                    if (fromConflictRetry) {
                        onMessage(result.detail)
                    } else {
                        conflictDialog = ApkConflictType.DOWNGRADE
                    }
                }
                is ApkInstallResult.SignatureConflict -> {
                    if (fromConflictRetry) {
                        onMessage(result.detail)
                    } else {
                        conflictDialog = ApkConflictType.SIGNATURE_MISMATCH
                    }
                }
                is ApkInstallResult.Error -> onMessage(result.message)
            }
        }
    }

    fun triggerInstallWithPrecheck() {
        val info = apkInfo ?: return
        val cmp = info.installedComparison
        if (cmp != null) {
            val needDowngradePrompt = cmp.isDowngrade && !(selectedBackend.isPrivileged && options.allowDowngrade)
            val needSigPrompt = cmp.isSignatureMismatch
            when {
                needDowngradePrompt && needSigPrompt -> {
                    conflictDialog = ApkConflictType.BOTH
                    return
                }
                needSigPrompt -> {
                    conflictDialog = ApkConflictType.SIGNATURE_MISMATCH
                    return
                }
                needDowngradePrompt -> {
                    conflictDialog = ApkConflictType.DOWNGRADE
                    return
                }
            }
        }
        performInstall(options)
    }

    fun uninstallThenInstall() {
        val info = apkInfo ?: return
        conflictDialog = null
        scope.launch {
            busyMessage = uninstallingText
            val uninstallResult = ApkInstaller.uninstall(
                context = context,
                packageName = info.packageName,
                backend = selectedBackend,
                backendManager = backendManager
            )
            if (uninstallResult !is ApkInstallResult.Success) {
                busyMessage = null
                when (uninstallResult) {
                    ApkInstallResult.Cancelled -> onMessage(cancelledMsg)
                    is ApkInstallResult.Error -> onMessage(uninstallResult.message)
                    else -> Unit
                }
                return@launch
            }
            refreshInstalledComparison()
            busyMessage = installingText
            val installResult = ApkInstaller.install(
                context = context,
                apkFiles = info.apkFiles,
                backend = selectedBackend,
                options = options,
                backendManager = backendManager
            )
            busyMessage = null
            when (installResult) {
                ApkInstallResult.Success -> {
                    refreshInstalledComparison()
                    showInstallSuccessDialog = true
                }
                ApkInstallResult.Cancelled -> onMessage(cancelledMsg)
                is ApkInstallResult.DowngradeConflict -> onMessage(installResult.detail)
                is ApkInstallResult.SignatureConflict -> onMessage(installResult.detail)
                is ApkInstallResult.Error -> onMessage(installResult.message)
            }
        }
    }

    fun forceInstall() {
        conflictDialog = null
        val forcedOptions = options.copy(
            replaceExisting = true,
            allowDowngrade = true,
            bypassLowTargetSdk = true
        )
        performInstall(forcedOptions, fromConflictRetry = true)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = node.name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                }
            )
        },
        bottomBar = {
            if (apkInfo != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 3.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedButton(
                            onClick = onOpenAsArchive,
                            enabled = busyMessage == null,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                Icons.Default.FolderZip,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.apk_action_view_zip))
                        }

                        Button(
                            onClick = { triggerInstallWithPrecheck() },
                            enabled = busyMessage == null,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (busyMessage != null) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(busyMessage!!)
                            } else {
                                Icon(
                                    Icons.Default.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.apk_action_install))
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.Center
        ) {
            when {
                isLoading -> CircularProgressIndicator()
                apkInfo == null -> Text(
                    text = stringResource(R.string.apk_parse_failed),
                    color = MaterialTheme.colorScheme.error
                )
                else -> {
                    val info = apkInfo!!
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                tonalElevation = 2.dp,
                                modifier = Modifier.size(60.dp)
                            ) {
                                if (info.icon != null) {
                                    Image(
                                        bitmap = info.icon.asImageBitmap(),
                                        contentDescription = info.appLabel,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(RoundedCornerShape(14.dp))
                                            .padding(4.dp)
                                    )
                                } else {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Default.Android,
                                            contentDescription = null,
                                            tint = Color(0xFF3DDC84),
                                            modifier = Modifier.size(36.dp)
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            SelectionContainer {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = info.appLabel,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = info.packageName,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    info.installedComparison?.let { cmp ->
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = stringResource(
                                                R.string.apk_installed_status,
                                                cmp.versionName,
                                                cmp.versionCode
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }

                        info.installedComparison?.takeIf { it.isDowngrade || it.isSignatureMismatch }?.let { cmp ->
                            Spacer(modifier = Modifier.height(12.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Default.Warning,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column {
                                        if (cmp.isDowngrade) {
                                            Text(
                                                text = stringResource(
                                                    R.string.apk_status_downgrade,
                                                    cmp.versionCode,
                                                    info.versionCode
                                                ),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onErrorContainer
                                            )
                                        }
                                        if (cmp.isSignatureMismatch) {
                                            Text(
                                                text = stringResource(R.string.apk_status_signature_mismatch),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onErrorContainer
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        HorizontalDivider(modifier = Modifier.padding(vertical = 14.dp))

                        SelectionContainer {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                ApkInfoRow(
                                    label = stringResource(R.string.apk_label_package),
                                    value = info.packageName,
                                    monospace = true
                                )
                                ApkInfoRow(
                                    label = stringResource(R.string.apk_label_version),
                                    value = info.versionName
                                )
                                ApkInfoRow(
                                    label = stringResource(R.string.apk_label_version_code),
                                    value = info.versionCode.toString(),
                                    monospace = true
                                )
                                ApkInfoRow(
                                    label = stringResource(R.string.apk_label_file_size),
                                    value = "${ByteSizeFormatter.format(info.fileSize)} (${info.fileSize} B)"
                                )
                                ApkInfoRow(
                                    label = stringResource(R.string.apk_label_min_sdk),
                                    value = formatSdkLevel(info.minSdk)
                                )
                                ApkInfoRow(
                                    label = stringResource(R.string.apk_label_target_sdk),
                                    value = formatSdkLevel(info.targetSdk)
                                )

                                if (info.apkFiles.size > 1) {
                                    ApkInfoRow(
                                        label = "Splits",
                                        value = "${info.apkFiles.size} APKs"
                                    )
                                }

                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = stringResource(R.string.apk_label_signature),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                if (info.signatures.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.apk_label_signature_unsigned),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                } else {
                                    info.signatures.forEachIndexed { index, sig ->
                                        Surface(
                                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 4.dp)
                                        ) {
                                            Column(modifier = Modifier.padding(10.dp)) {
                                                if (info.signatures.size > 1) {
                                                    Text(
                                                        text = "#${index + 1}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.primary
                                                    )
                                                }
                                                if (sig.subject.isNotEmpty()) {
                                                    Text(
                                                        text = sig.subject,
                                                        fontSize = 11.sp,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                    Spacer(modifier = Modifier.height(4.dp))
                                                }
                                                Text(
                                                    text = "SHA-256: ${sig.sha256}",
                                                    fontSize = 11.sp,
                                                    fontFamily = FontFamily.Monospace
                                                )
                                                Spacer(modifier = Modifier.height(2.dp))
                                                Text(
                                                    text = "SHA-1: ${sig.sha1}",
                                                    fontSize = 11.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        HorizontalDivider(modifier = Modifier.padding(vertical = 14.dp))

                        Text(
                            text = stringResource(R.string.apk_install_backend),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = selectedBackend == ApkInstallBackend.PACKAGE_INSTALLER,
                                onClick = { selectedBackend = ApkInstallBackend.PACKAGE_INSTALLER },
                                label = { Text(stringResource(R.string.apk_backend_package_installer)) }
                            )
                            FilterChip(
                                selected = selectedBackend == ApkInstallBackend.ROOT,
                                onClick = { selectedBackend = ApkInstallBackend.ROOT },
                                enabled = rootAvailable,
                                label = { Text(stringResource(R.string.apk_backend_root)) }
                            )
                            FilterChip(
                                selected = selectedBackend == ApkInstallBackend.SHIZUKU,
                                onClick = { selectedBackend = ApkInstallBackend.SHIZUKU },
                                enabled = shizukuAvailable,
                                label = { Text(stringResource(R.string.apk_backend_shizuku)) }
                            )
                        }

                        if (selectedBackend.isPrivileged) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { advancedExpanded = !advancedExpanded }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = stringResource(R.string.apk_advanced_options),
                                            style = MaterialTheme.typography.titleSmall,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Icon(
                                            imageVector = if (advancedExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                            contentDescription = null
                                        )
                                    }

                                    AnimatedVisibility(visible = advancedExpanded) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp)
                                                .padding(bottom = 12.dp)
                                        ) {
                                            OutlinedTextField(
                                                value = options.installerPackageName,
                                                onValueChange = { options = options.copy(installerPackageName = it) },
                                                label = { Text(stringResource(R.string.apk_opt_installer_source)) },
                                                placeholder = { Text(stringResource(R.string.apk_opt_installer_hint)) },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Row(
                                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                listOf(
                                                    "Play Store" to "com.android.vending",
                                                    "Shell" to "com.android.shell",
                                                    "PackageInstaller" to "com.google.android.packageinstaller"
                                                ).forEach { (label, pkg) ->
                                                    FilterChip(
                                                        selected = options.installerPackageName == pkg,
                                                        onClick = {
                                                            options = options.copy(
                                                                installerPackageName = if (options.installerPackageName == pkg) "" else pkg
                                                            )
                                                        },
                                                        label = { Text(label, fontSize = 11.sp) }
                                                    )
                                                }
                                            }

                                            OptionCheckRow(
                                                label = stringResource(R.string.apk_opt_replace),
                                                checked = options.replaceExisting,
                                                onCheckedChange = { options = options.copy(replaceExisting = it) }
                                            )
                                            OptionCheckRow(
                                                label = stringResource(R.string.apk_opt_downgrade),
                                                checked = options.allowDowngrade,
                                                onCheckedChange = { options = options.copy(allowDowngrade = it) }
                                            )
                                            OptionCheckRow(
                                                label = stringResource(R.string.apk_opt_grant_all),
                                                checked = options.grantAllPermissions,
                                                onCheckedChange = { options = options.copy(grantAllPermissions = it) }
                                            )
                                            OptionCheckRow(
                                                label = stringResource(R.string.apk_opt_allow_test),
                                                checked = options.allowTestPackages,
                                                onCheckedChange = { options = options.copy(allowTestPackages = it) }
                                            )
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                                                OptionCheckRow(
                                                    label = stringResource(R.string.apk_opt_bypass_low_sdk),
                                                    checked = options.bypassLowTargetSdk,
                                                    onCheckedChange = { options = options.copy(bypassLowTargetSdk = it) }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                    }
                }
            }
        }
    }

    val activeConflict = conflictDialog
    val currentInfo = apkInfo
    if (activeConflict != null && currentInfo != null) {
        val installedCode = currentInfo.installedComparison?.versionCode ?: 0L
        val titleRes = when (activeConflict) {
            ApkConflictType.DOWNGRADE -> R.string.apk_conflict_downgrade_title
            ApkConflictType.SIGNATURE_MISMATCH, ApkConflictType.BOTH -> R.string.apk_conflict_sig_title
        }
        val message = when (activeConflict) {
            ApkConflictType.DOWNGRADE -> stringResource(
                R.string.apk_conflict_downgrade_msg,
                installedCode,
                currentInfo.versionCode
            )
            ApkConflictType.SIGNATURE_MISMATCH -> stringResource(
                R.string.apk_conflict_sig_msg,
                currentInfo.packageName
            )
            ApkConflictType.BOTH -> stringResource(
                R.string.apk_conflict_both_msg,
                installedCode,
                currentInfo.versionCode
            )
        }

        AlertDialog(
            onDismissRequest = { conflictDialog = null },
            title = { Text(stringResource(titleRes)) },
            text = { Text(message) },
            confirmButton = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.End
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { conflictDialog = null }) {
                            Text(stringResource(R.string.action_cancel))
                        }
                        if (selectedBackend.isPrivileged) {
                            TextButton(onClick = { forceInstall() }) {
                                Text(stringResource(R.string.apk_action_force_install))
                            }
                        }
                        TextButton(onClick = { uninstallThenInstall() }) {
                            Text(
                                text = stringResource(R.string.apk_action_uninstall_reinstall),
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            },
            dismissButton = null
        )
    }

    if (showInstallSuccessDialog && currentInfo != null) {
        val launchIntent = remember(currentInfo.packageName) {
            context.packageManager.getLaunchIntentForPackage(currentInfo.packageName)
        }

        AlertDialog(
            onDismissRequest = { showInstallSuccessDialog = false },
            title = { Text(successMsg) },
            text = {
                Text(
                    text = "${currentInfo.appLabel} (${currentInfo.versionName})",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            dismissButton = {
                TextButton(onClick = { showInstallSuccessDialog = false }) {
                    Text(stringResource(R.string.action_done))
                }
            },
            confirmButton = {
                if (launchIntent != null) {
                    Button(
                        onClick = {
                            showInstallSuccessDialog = false
                            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { context.startActivity(launchIntent) }
                                .onFailure { onMessage(it.message ?: "Failed to launch app") }
                        }
                    ) {
                        Text(stringResource(R.string.action_open))
                    }
                }
            }
        )
    }
}

@Composable
private fun ApkInfoRow(
    label: String,
    value: String,
    monospace: Boolean = false
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(104.dp)
        )
        Text(
            text = value,
            fontSize = 12.sp,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun OptionCheckRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Text(text = label, style = MaterialTheme.typography.bodySmall)
    }
}

private fun formatSdkLevel(api: Int): String {
    if (api <= 0) return "-"
    val androidVersion = when (api) {
        21 -> "5.0"
        22 -> "5.1"
        23 -> "6.0"
        24 -> "7.0"
        25 -> "7.1"
        26 -> "8.0"
        27 -> "8.1"
        28 -> "9"
        29 -> "10"
        30 -> "11"
        31 -> "12"
        32 -> "12L"
        33 -> "13"
        34 -> "14"
        35 -> "15"
        36 -> "16"
        37 -> "17"
        else -> null
    }
    return if (androidVersion != null) "API $api (Android $androidVersion)" else "API $api"
}