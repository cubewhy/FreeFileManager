package dev.cubewhy.freefilemanager.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Update
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.rememberSliderState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.backend.BackendMode
import dev.cubewhy.freefilemanager.editor.EditorThemeInfo
import dev.cubewhy.freefilemanager.editor.EditorThemeMode
import dev.cubewhy.freefilemanager.editor.EditorThemeSettings
import dev.cubewhy.freefilemanager.editor.TextMateManager
import dev.cubewhy.freefilemanager.ui.components.DirectoryPickerDialog
import dev.cubewhy.freefilemanager.ui.components.DirectoryPickerRoot
import dev.cubewhy.freefilemanager.ui.components.PredictiveBackContainer
import dev.cubewhy.freefilemanager.ui.state.BackButtonBehavior
import dev.cubewhy.freefilemanager.ui.state.PaneSide
import dev.cubewhy.freefilemanager.ui.state.WorkspaceLayoutMode
import dev.cubewhy.freefilemanager.util.performTickHapticFeedback
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsUri
import dev.cubewhy.freefilemanager.vfs.remote.KnownSshHost
import kotlin.math.roundToInt

private data class SettingItemSpec(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val keywords: List<String> = emptyList(),
    val content: @Composable () -> Unit
) {
    fun matches(normalizedQuery: String): Boolean {
        return normalizedQuery.isEmpty() || title.contains(normalizedQuery, ignoreCase = true) ||
                subtitle.contains(normalizedQuery, ignoreCase = true) ||
                keywords.any { it.contains(normalizedQuery, ignoreCase = true) }
    }
}

private data class SettingSectionSpec(
    val id: String,
    val title: String,
    val items: List<SettingItemSpec>
) {
    fun filter(normalizedQuery: String): SettingSectionSpec? {
        if (normalizedQuery.isEmpty()) return this
        if (title.contains(normalizedQuery, ignoreCase = true)) return this
        val matchedItems = items.filter { it.matches(normalizedQuery) }
        return if (matchedItems.isEmpty()) null else copy(items = matchedItems)
    }
}

@Composable
fun SettingsScreen(
    selectedMode: BackendMode,
    availability: Map<BackendMode, Boolean>,
    customSuPath: String,
    leftHomeUri: VfsUri,
    rightHomeUri: VfsUri,
    showHidden: Boolean,
    vfsManager: VfsManager,
    calculateChecksumRemotely: Boolean,
    autoCheckUpdates: Boolean,
    isCheckingUpdate: Boolean,
    autoBackupOnSave: Boolean,
    autoBackupOnRemote: Boolean,
    backButtonBehavior: BackButtonBehavior,
    storageRoots: List<DirectoryPickerRoot> = emptyList(),
    remoteSearchEnabled: Boolean,
    multithreadedCompression: Boolean,
    compressionThreads: Int,
    maxCompressionThreads: Int,
    knownSshHosts: List<KnownSshHost>,
    layoutMode: WorkspaceLayoutMode,
    rememberLastPaths: Boolean,
    showLongPressHints: Boolean = true,
    trashEnabled: Boolean,
    editorThemeSettings: EditorThemeSettings,

    onRemoveKnownSshHost: (String) -> Unit,
    onClearKnownSshHosts: () -> Unit,
    onMessage: (String) -> Unit,
    onSelectMode: (BackendMode) -> Unit,
    onSetCustomSuPath: (String) -> Unit,
    onSetHomeUri: (PaneSide, VfsUri) -> Unit,
    onToggleRemoteChecksum: (Boolean) -> Unit,
    onToggleAutoCheckUpdates: (Boolean) -> Unit,
    onToggleAutoBackupOnSave: (Boolean) -> Unit,
    onToggleAutoBackupOnRemote: (Boolean) -> Unit,
    onToggleRemoteSearch: (Boolean) -> Unit,
    onToggleMultithreadedCompression: (Boolean) -> Unit,
    onToggleTrash: (Boolean) -> Unit,
    onSetCompressionThreads: (Int) -> Unit,
    onSelectBackButtonBehavior: (BackButtonBehavior) -> Unit,
    onSelectLayoutMode: (WorkspaceLayoutMode) -> Unit,
    onToggleRememberLastPaths: (Boolean) -> Unit,
    onToggleShowLongPressHints: (Boolean) -> Unit = {},
    onSetEditorThemeMode: (EditorThemeMode) -> Unit,
    onSetEditorLightTheme: (String) -> Unit,
    onSetEditorDarkTheme: (String) -> Unit,
    onSetEditorFixedTheme: (String) -> Unit,
    onSetEditorFollowAppBackground: (Boolean) -> Unit,
    onCheckForUpdates: () -> Unit,
    onBack: () -> Unit
) {
    var isSearchActive by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    var showAbout by remember { mutableStateOf(false) }
    var pickingHomeForPane by remember { mutableStateOf<PaneSide?>(null) }
    var showSuPathDialog by remember { mutableStateOf(false) }
    var showKnownSshHosts by remember { mutableStateOf(false) }

    var pickingEditorThemeSlot by remember { mutableStateOf<EditorThemePickerSlot?>(null) }

    BackHandler(enabled = isSearchActive) {
        isSearchActive = false
        searchQuery = ""
    }

    val sections = buildSettingsSections(
        selectedMode = selectedMode,
        availability = availability,
        customSuPath = customSuPath,
        leftHomeUri = leftHomeUri,
        rightHomeUri = rightHomeUri,
        calculateChecksumRemotely = calculateChecksumRemotely,
        showLongPressHints = showLongPressHints,
        autoCheckUpdates = autoCheckUpdates,
        isCheckingUpdate = isCheckingUpdate,
        autoBackupOnSave = autoBackupOnSave,
        autoBackupOnRemote = autoBackupOnRemote,
        backButtonBehavior = backButtonBehavior,
        remoteSearchEnabled = remoteSearchEnabled,
        multithreadedCompression = multithreadedCompression,
        compressionThreads = compressionThreads,
        maxCompressionThreads = maxCompressionThreads,
        knownSshHostsCount = knownSshHosts.size,
        layoutMode = layoutMode,
        rememberLastPaths = rememberLastPaths,
        trashEnabled = trashEnabled,
        editorThemeSettings = editorThemeSettings,

        onSelectMode = onSelectMode,
        onSelectLayoutMode = onSelectLayoutMode,
        onToggleRememberLastPaths = onToggleRememberLastPaths,
        onToggleShowLongPressHints = onToggleShowLongPressHints,
        onOpenSuPathDialog = { showSuPathDialog = true },
        onPickHomePane = { pickingHomeForPane = it },
        onSelectBackButtonBehavior = onSelectBackButtonBehavior,
        onToggleAutoBackupOnSave = onToggleAutoBackupOnSave,
        onToggleAutoBackupOnRemote = onToggleAutoBackupOnRemote,
        onSetEditorThemeMode = onSetEditorThemeMode,
        onPickEditorThemeSlot = { pickingEditorThemeSlot = it },
        onToggleRemoteChecksum = onToggleRemoteChecksum,
        onToggleRemoteSearch = onToggleRemoteSearch,
        onToggleMultithreadedCompression = onToggleMultithreadedCompression,
        onToggleTrash = onToggleTrash,
        onSetCompressionThreads = onSetCompressionThreads,
        onOpenKnownSshHosts = { showKnownSshHosts = true },
        onSetEditorFollowAppBackground = onSetEditorFollowAppBackground,
        onToggleAutoCheckUpdates = onToggleAutoCheckUpdates,
        onCheckForUpdates = onCheckForUpdates,
        onOpenAbout = { showAbout = true }
    )

    val normalizedQuery = searchQuery.trim()
    val visibleSections = remember(sections, normalizedQuery) {
        sections.mapNotNull { it.filter(normalizedQuery) }
    }

    Scaffold(
        topBar = {
            SettingsTopBar(
                isSearchActive = isSearchActive,
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                onOpenSearch = { isSearchActive = true },
                onCloseSearch = {
                    isSearchActive = false
                    searchQuery = ""
                },
                onBack = onBack
            )
        }
    ) { padding ->
        if (visibleSections.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.settings_search_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                visibleSections.forEachIndexed { index, section ->
                    SettingsSectionBlock(
                        title = section.title,
                        showTopDivider = index > 0
                    ) {
                        section.items.forEach { item ->
                            item.content()
                        }
                    }
                }
            }
        }

        SettingsOverlays(
            showAbout = showAbout,
            onDismissAbout = { showAbout = false },
            showKnownSshHosts = showKnownSshHosts,
            onDismissKnownSshHosts = { showKnownSshHosts = false },
            knownSshHosts = knownSshHosts,
            onRemoveKnownSshHost = onRemoveKnownSshHost,
            onClearKnownSshHosts = onClearKnownSshHosts,
            onMessage = onMessage,
            pickingHomeForPane = pickingHomeForPane,
            onDismissHomePicker = { pickingHomeForPane = null },
            leftHomeUri = leftHomeUri,
            rightHomeUri = rightHomeUri,
            showHidden = showHidden,
            vfsManager = vfsManager,
            storageRoots = storageRoots,
            onSetHomeUri = onSetHomeUri,
            showSuPathDialog = showSuPathDialog,
            onDismissSuPathDialog = { showSuPathDialog = false },
            customSuPath = customSuPath,
            onSetCustomSuPath = onSetCustomSuPath,
            pickingEditorThemeSlot = pickingEditorThemeSlot,
            onDismissEditorThemePicker = { pickingEditorThemeSlot = null },
            editorThemeSettings = editorThemeSettings,
            onSetEditorLightTheme = onSetEditorLightTheme,
            onSetEditorDarkTheme = onSetEditorDarkTheme,
            onSetEditorFixedTheme = onSetEditorFixedTheme
        )
    }
}

@Composable
private fun buildSettingsSections(
    selectedMode: BackendMode,
    availability: Map<BackendMode, Boolean>,
    customSuPath: String,
    leftHomeUri: VfsUri,
    rightHomeUri: VfsUri,
    calculateChecksumRemotely: Boolean,
    autoCheckUpdates: Boolean,
    isCheckingUpdate: Boolean,
    autoBackupOnSave: Boolean,
    autoBackupOnRemote: Boolean,
    backButtonBehavior: BackButtonBehavior,
    remoteSearchEnabled: Boolean,
    multithreadedCompression: Boolean,
    compressionThreads: Int,
    maxCompressionThreads: Int,
    knownSshHostsCount: Int,
    layoutMode: WorkspaceLayoutMode,
    rememberLastPaths: Boolean,
    showLongPressHints: Boolean,
    trashEnabled: Boolean,
    editorThemeSettings: EditorThemeSettings,

    onSelectMode: (BackendMode) -> Unit,
    onSelectLayoutMode: (WorkspaceLayoutMode) -> Unit,
    onToggleRememberLastPaths: (Boolean) -> Unit,
    onToggleShowLongPressHints: (Boolean) -> Unit,
    onOpenSuPathDialog: () -> Unit,
    onPickHomePane: (PaneSide) -> Unit,
    onSelectBackButtonBehavior: (BackButtonBehavior) -> Unit,
    onToggleAutoBackupOnSave: (Boolean) -> Unit,
    onToggleAutoBackupOnRemote: (Boolean) -> Unit,
    onSetEditorThemeMode: (EditorThemeMode) -> Unit,
    onPickEditorThemeSlot: (EditorThemePickerSlot) -> Unit,
    onToggleRemoteChecksum: (Boolean) -> Unit,
    onToggleRemoteSearch: (Boolean) -> Unit,
    onToggleMultithreadedCompression: (Boolean) -> Unit,
    onToggleTrash: (Boolean) -> Unit,
    onSetCompressionThreads: (Int) -> Unit,
    onOpenKnownSshHosts: () -> Unit,
    onSetEditorFollowAppBackground: (Boolean) -> Unit,
    onToggleAutoCheckUpdates: (Boolean) -> Unit,
    onCheckForUpdates: () -> Unit,
    onOpenAbout: () -> Unit
): List<SettingSectionSpec> {
    val backendSectionTitle = stringResource(R.string.settings_backend_section)
    val backendSelectLabel = stringResource(R.string.backend_select_label)
    val selectedBackendDesc = backendDescription(selectedMode)
    val customSuTitle = stringResource(R.string.settings_custom_su_path_title)
    val customSuSubtitle = customSuPath.ifBlank {
        stringResource(R.string.settings_custom_su_path_auto)
    }

    val homeSectionTitle = stringResource(R.string.settings_home_section)
    val leftHomeTitle = stringResource(R.string.settings_home_left_pane)
    val leftHomePath = leftHomeUri.displayPath()
    val rightHomeTitle = stringResource(R.string.settings_home_right_pane)
    val rightHomePath = rightHomeUri.displayPath()
    val rememberLastPathsTitle = stringResource(R.string.settings_remember_last_paths_title)
    val rememberLastPathsDesc = stringResource(R.string.settings_remember_last_paths_desc)
    val longPressHintsTitle = stringResource(R.string.settings_long_press_hints_title)
    val longPressHintsDesc = stringResource(R.string.settings_long_press_hints_desc)

    val navSectionTitle = stringResource(R.string.settings_navigation_section)
    val backBehaviorLabel = stringResource(R.string.settings_back_behavior_label)
    val backBehaviorDesc = backBehaviorTitle(backButtonBehavior)

    val layoutModeLabel = stringResource(R.string.settings_layout_mode_label)
    val layoutModeDesc = workspaceLayoutModeTitle(layoutMode)
    val defaultTabHomeTitle = stringResource(R.string.settings_home_default_tab)

    val backupSectionTitle = stringResource(R.string.settings_backup_section)
    val autoBackupTitle = stringResource(R.string.settings_auto_backup_title)
    val autoBackupDesc = stringResource(R.string.settings_auto_backup_desc)
    val autoBackupRemoteTitle = stringResource(R.string.settings_auto_backup_remote_title)
    val autoBackupRemoteDesc = stringResource(R.string.settings_auto_backup_remote_desc)

    val trashSectionTitle = stringResource(R.string.settings_trash_section)
    val trashEnableTitle = stringResource(R.string.settings_trash_enable_title)
    val trashEnableDesc = stringResource(R.string.settings_trash_enable_desc)

    val checksumSectionTitle = stringResource(R.string.settings_checksum_section)
    val remoteChecksumTitle = stringResource(R.string.settings_remote_checksum_title)
    val remoteChecksumDesc = stringResource(R.string.settings_remote_checksum_desc)

    val searchSectionTitle = stringResource(R.string.settings_search_section)
    val remoteSearchTitle = stringResource(R.string.settings_remote_search_title)
    val remoteSearchDesc = stringResource(R.string.settings_remote_search_desc)

    val compressionSectionTitle = stringResource(R.string.settings_compression_section)
    val multithreadedTitle = stringResource(R.string.settings_multithreaded_compression_title)
    val multithreadedDesc = stringResource(R.string.settings_multithreaded_compression_desc)
    val threadsTitle = stringResource(R.string.settings_compression_threads_title)

    val editorSectionTitle = stringResource(R.string.settings_editor_section)
    val editorThemeModeLabel = stringResource(R.string.settings_editor_theme_mode_label)
    val editorThemeModeDesc = editorThemeModeTitle(editorThemeSettings.mode)
    val editorLightThemeTitle = stringResource(R.string.settings_editor_theme_light)
    val editorDarkThemeTitle = stringResource(R.string.settings_editor_theme_dark)
    val editorFixedThemeTitle = stringResource(R.string.settings_editor_theme_fixed)
    val editorFollowAppBgTitle = stringResource(R.string.settings_editor_follow_app_bg_title)
    val editorFollowAppBgDesc = stringResource(R.string.settings_editor_follow_app_bg_desc)

    val securitySectionTitle = stringResource(R.string.settings_security_section)
    val knownHostsTitle = stringResource(R.string.ssh_known_hosts_title)
    val knownHostsSubtitle = if (knownSshHostsCount == 0) {
        stringResource(R.string.ssh_known_hosts_empty)
    } else {
        stringResource(R.string.ssh_known_hosts_count, knownSshHostsCount)
    }

    val updateSectionTitle = stringResource(R.string.settings_update_section)
    val autoUpdateTitle = stringResource(R.string.settings_auto_update_title)
    val autoUpdateDesc = stringResource(R.string.settings_auto_update_desc)
    val checkUpdateTitle = stringResource(R.string.settings_check_update_now)
    val checkingSubtitle = if (isCheckingUpdate) stringResource(R.string.update_checking) else ""
    val aboutTitle = stringResource(R.string.settings_about)
    val aboutSubtitle = stringResource(R.string.settings_about_subtitle)

    return listOf(
        SettingSectionSpec(
            id = "backend",
            title = backendSectionTitle,
            items = listOf(
                SettingItemSpec(
                    id = "backend_mode",
                    title = backendSelectLabel,
                    subtitle = selectedBackendDesc,
                    keywords = listOf("root", "shizuku", "no root", "privilege", "backend"),
                    content = {
                        BackendModeSelector(
                            selectedMode = selectedMode,
                            availability = availability,
                            onSelectMode = onSelectMode
                        )
                    }
                ),
                SettingItemSpec(
                    id = "custom_su_path",
                    title = customSuTitle,
                    subtitle = customSuSubtitle,
                    keywords = listOf("su", "root", "magisk", "kernelsu", "apatch", "binary"),
                    content = {
                        Spacer(modifier = Modifier.height(6.dp))
                        SettingsNavigationRow(
                            title = customSuTitle,
                            subtitle = customSuSubtitle,
                            icon = Icons.Default.Terminal,
                            onClick = onOpenSuPathDialog
                        )
                    }
                )
            )
        ),
        SettingSectionSpec(
            id = "home",
            title = homeSectionTitle,
            items = listOf(
                SettingItemSpec(
                    id = "remember_last_paths",
                    title = rememberLastPathsTitle,
                    subtitle = rememberLastPathsDesc,
                    keywords = listOf("remember", "restore", "last", "session", "pane", "tab", "path", "startup", "directory", "folder"),
                    content = {
                        SettingsSwitchRow(
                            title = rememberLastPathsTitle,
                            description = rememberLastPathsDesc,
                            checked = rememberLastPaths,
                            onCheckedChange = onToggleRememberLastPaths
                        )
                    }
                )
            ) + if (layoutMode == WorkspaceLayoutMode.TABBED) {
                listOf(
                    SettingItemSpec(
                        id = "default_tab_home",
                        title = defaultTabHomeTitle,
                        subtitle = leftHomePath,
                        keywords = listOf("tab", "home", "startup", "directory", "folder", "path"),
                        content = {
                            SettingsNavigationRow(
                                title = defaultTabHomeTitle,
                                subtitle = leftHomePath,
                                icon = Icons.Default.Home,
                                onClick = { onPickHomePane(PaneSide.LEFT) }
                            )
                        }
                    )
                )
            } else {
                listOf(
                    SettingItemSpec(
                        id = "left_home",
                        title = leftHomeTitle,
                        subtitle = leftHomePath,
                        keywords = listOf("left", "pane", "startup", "directory", "folder", "path"),
                        content = {
                            SettingsNavigationRow(
                                title = leftHomeTitle,
                                subtitle = leftHomePath,
                                icon = Icons.Default.Home,
                                onClick = { onPickHomePane(PaneSide.LEFT) }
                            )
                        }
                    ),
                    SettingItemSpec(
                        id = "right_home",
                        title = rightHomeTitle,
                        subtitle = rightHomePath,
                        keywords = listOf("right", "pane", "startup", "directory", "folder", "path"),
                        content = {
                            SettingsNavigationRow(
                                title = rightHomeTitle,
                                subtitle = rightHomePath,
                                icon = Icons.Default.Home,
                                onClick = { onPickHomePane(PaneSide.RIGHT) }
                            )
                        }
                    )
                )
            }
        ),
        SettingSectionSpec(
            id = "navigation",
            title = navSectionTitle,
            items = listOf(
                SettingItemSpec(
                    id = "layout_mode",
                    title = layoutModeLabel,
                    subtitle = layoutModeDesc,
                    keywords = listOf("dual", "pane", "tab", "tabs", "layout", "mode", "mixplorer"),
                    content = {
                        Spacer(modifier = Modifier.height(6.dp))
                        SettingsDropdownField(
                            label = layoutModeLabel,
                            selectedValue = layoutMode,
                            options = WorkspaceLayoutMode.entries,
                            valueLabel = { workspaceLayoutModeTitle(it) },
                            onSelect = onSelectLayoutMode
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                ),
                SettingItemSpec(
                    id = "back_behavior",
                    title = backBehaviorLabel,
                    subtitle = backBehaviorDesc,
                    keywords = listOf("back", "gesture", "history", "parent", "directory"),
                    content = {
                        Spacer(modifier = Modifier.height(6.dp))
                        SettingsDropdownField(
                            label = backBehaviorLabel,
                            selectedValue = backButtonBehavior,
                            options = BackButtonBehavior.entries,
                            valueLabel = { backBehaviorTitle(it) },
                            onSelect = onSelectBackButtonBehavior
                        )
                    }
                ),
                SettingItemSpec(
                    id = "long_press_hints",
                    title = longPressHintsTitle,
                    subtitle = longPressHintsDesc,
                    keywords = listOf("long", "press", "hint", "dot", "badge", "menu"),
                    content = {
                        SettingsSwitchRow(
                            title = longPressHintsTitle,
                            description = longPressHintsDesc,
                            checked = showLongPressHints,
                            onCheckedChange = onToggleShowLongPressHints
                        )
                    }
                )
            )
        ),
        SettingSectionSpec(
            id = "backup",
            title = backupSectionTitle,
            items = listOf(
                SettingItemSpec(
                    id = "auto_backup_save",
                    title = autoBackupTitle,
                    subtitle = autoBackupDesc,
                    keywords = listOf("bak", "editor", "save", "backup"),
                    content = {
                        SettingsSwitchRow(
                            title = autoBackupTitle,
                            description = autoBackupDesc,
                            checked = autoBackupOnSave,
                            onCheckedChange = onToggleAutoBackupOnSave
                        )
                    }
                ),
                SettingItemSpec(
                    id = "auto_backup_remote",
                    title = autoBackupRemoteTitle,
                    subtitle = autoBackupRemoteDesc,
                    keywords = listOf("sftp", "ftp", "smb", "webdav", "remote", "backup"),
                    content = {
                        SettingsSwitchRow(
                            title = autoBackupRemoteTitle,
                            description = autoBackupRemoteDesc,
                            checked = autoBackupOnRemote,
                            enabled = autoBackupOnSave,
                            onCheckedChange = onToggleAutoBackupOnRemote
                        )
                    }
                )
            )
        ),
        SettingSectionSpec(
            id = "trash",
            title = trashSectionTitle,
            items = listOf(
                SettingItemSpec(
                    id = "trash_enabled",
                    title = trashEnableTitle,
                    subtitle = trashEnableDesc,
                    keywords = listOf("trash", "recycle", "bin", "delete", "restore"),
                    content = {
                        SettingsSwitchRow(
                            title = trashEnableTitle,
                            description = trashEnableDesc,
                            checked = trashEnabled,
                            onCheckedChange = onToggleTrash
                        )
                    }
                )
            )
        ),
        SettingSectionSpec(
            id = "checksum",
            title = checksumSectionTitle,
            items = listOf(
                SettingItemSpec(
                    id = "remote_checksum",
                    title = remoteChecksumTitle,
                    subtitle = remoteChecksumDesc,
                    keywords = listOf("hash", "md5", "sha1", "sha256", "sha512", "crc32", "ssh"),
                    content = {
                        SettingsSwitchRow(
                            title = remoteChecksumTitle,
                            description = remoteChecksumDesc,
                            checked = calculateChecksumRemotely,
                            onCheckedChange = onToggleRemoteChecksum
                        )
                    }
                )
            )
        ),
        SettingSectionSpec(
            id = "search",
            title = searchSectionTitle,
            items = listOf(
                SettingItemSpec(
                    id = "remote_search",
                    title = remoteSearchTitle,
                    subtitle = remoteSearchDesc,
                    keywords = listOf("find", "sftp", "smb", "webdav", "ftp", "remote"),
                    content = {
                        SettingsSwitchRow(
                            title = remoteSearchTitle,
                            description = remoteSearchDesc,
                            checked = remoteSearchEnabled,
                            onCheckedChange = onToggleRemoteSearch
                        )
                    }
                )
            )
        ),
        SettingSectionSpec(
            id = "compression",
            title = compressionSectionTitle,
            items = listOf(
                SettingItemSpec(
                    id = "multithreaded_compression",
                    title = multithreadedTitle,
                    subtitle = "$multithreadedDesc $threadsTitle",
                    keywords = listOf("archive", "zip", "7z", "tar", "zstd", "xz", "threads", "cpu"),
                    content = {
                        SettingsSwitchRow(
                            title = multithreadedTitle,
                            description = multithreadedDesc,
                            checked = multithreadedCompression,
                            onCheckedChange = onToggleMultithreadedCompression
                        )
                        if (maxCompressionThreads >= 2) {
                            CompressionThreadsControl(
                                visible = multithreadedCompression,
                                threads = compressionThreads,
                                maxThreads = maxCompressionThreads,
                                onSetThreads = onSetCompressionThreads
                            )
                        }
                    }
                )
            )
        ),
        SettingSectionSpec(
            id = "text_editor",
            title = editorSectionTitle,
            items = buildList {
                add(
                    SettingItemSpec(
                        id = "editor_theme_mode",
                        title = editorThemeModeLabel,
                        subtitle = editorThemeModeDesc,
                        keywords = listOf("editor", "text", "theme", "color", "syntax", "dark", "light"),
                        content = {
                            Spacer(modifier = Modifier.height(6.dp))
                            SettingsDropdownField(
                                label = editorThemeModeLabel,
                                selectedValue = editorThemeSettings.mode,
                                options = EditorThemeMode.entries,
                                valueLabel = { editorThemeModeTitle(it) },
                                onSelect = onSetEditorThemeMode
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                    )
                )
                if (editorThemeSettings.mode == EditorThemeMode.FOLLOW_SYSTEM) {
                    val lightName = TextMateManager.resolveTheme(
                        isSystemDark = false,
                        settings = editorThemeSettings
                    )?.displayName.orEmpty()
                    val darkName = TextMateManager.resolveTheme(
                        isSystemDark = true,
                        settings = editorThemeSettings
                    )?.displayName.orEmpty()
                    add(
                        SettingItemSpec(
                            id = "editor_theme_light",
                            title = editorLightThemeTitle,
                            subtitle = lightName,
                            keywords = listOf("editor", "theme", "light"),
                            content = {
                                SettingsNavigationRow(
                                    title = editorLightThemeTitle,
                                    subtitle = lightName,
                                    icon = Icons.Default.Palette,
                                    onClick = { onPickEditorThemeSlot(EditorThemePickerSlot.LIGHT) }
                                )
                            }
                        )
                    )
                    add(
                        SettingItemSpec(
                            id = "editor_theme_dark",
                            title = editorDarkThemeTitle,
                            subtitle = darkName,
                            keywords = listOf("editor", "theme", "dark"),
                            content = {
                                SettingsNavigationRow(
                                    title = editorDarkThemeTitle,
                                    subtitle = darkName,
                                    icon = Icons.Default.Palette,
                                    onClick = { onPickEditorThemeSlot(EditorThemePickerSlot.DARK) }
                                )
                            }
                        )
                    )
                } else {
                    val fixedName = TextMateManager.resolveTheme(
                        isSystemDark = true,
                        settings = editorThemeSettings
                    )?.displayName.orEmpty()
                    add(
                        SettingItemSpec(
                            id = "editor_theme_fixed",
                            title = editorFixedThemeTitle,
                            subtitle = fixedName,
                            keywords = listOf("editor", "theme", "syntax", "color"),
                            content = {
                                SettingsNavigationRow(
                                    title = editorFixedThemeTitle,
                                    subtitle = fixedName,
                                    icon = Icons.Default.Palette,
                                    onClick = { onPickEditorThemeSlot(EditorThemePickerSlot.FIXED) }
                                )
                            }
                        )
                    )
                }
                add(
                    SettingItemSpec(
                        id = "editor_theme_follow_app_bg",
                        title = editorFollowAppBgTitle,
                        subtitle = editorFollowAppBgDesc,
                        keywords = listOf("editor", "theme", "background", "material", "surface"),
                        content = {
                            SettingsSwitchRow(
                                title = editorFollowAppBgTitle,
                                description = editorFollowAppBgDesc,
                                checked = editorThemeSettings.followAppBackground,
                                onCheckedChange = onSetEditorFollowAppBackground
                            )
                        }
                    )
                )
            }
        ),
        SettingSectionSpec(
            id = "security",
            title = securitySectionTitle,
            items = listOf(
                SettingItemSpec(
                    id = "known_ssh_hosts",
                    title = knownHostsTitle,
                    subtitle = knownHostsSubtitle,
                    keywords = listOf("ssh", "sftp", "known_hosts", "fingerprint", "host key"),
                    content = {
                        SettingsNavigationRow(
                            title = knownHostsTitle,
                            subtitle = knownHostsSubtitle,
                            icon = Icons.Default.Fingerprint,
                            onClick = onOpenKnownSshHosts
                        )
                    }
                )
            )
        ),
        SettingSectionSpec(
            id = "update_about",
            title = updateSectionTitle,
            items = listOf(
                SettingItemSpec(
                    id = "auto_check_updates",
                    title = autoUpdateTitle,
                    subtitle = autoUpdateDesc,
                    keywords = listOf("release", "github", "version", "update"),
                    content = {
                        SettingsSwitchRow(
                            title = autoUpdateTitle,
                            description = autoUpdateDesc,
                            checked = autoCheckUpdates,
                            onCheckedChange = onToggleAutoCheckUpdates
                        )
                    }
                ),
                SettingItemSpec(
                    id = "check_update_now",
                    title = checkUpdateTitle,
                    subtitle = checkingSubtitle,
                    keywords = listOf("update", "version", "upgrade"),
                    content = {
                        SettingsNavigationRow(
                            title = checkUpdateTitle,
                            subtitle = checkingSubtitle,
                            icon = Icons.Default.Update,
                            enabled = !isCheckingUpdate,
                            showArrow = false,
                            trailing = if (isCheckingUpdate) {
                                {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.dp
                                    )
                                }
                            } else {
                                null
                            },
                            onClick = onCheckForUpdates
                        )
                    }
                ),
                SettingItemSpec(
                    id = "about",
                    title = aboutTitle,
                    subtitle = aboutSubtitle,
                    keywords = listOf("license", "author", "open source", "version", "info"),
                    content = {
                        SettingsNavigationRow(
                            title = aboutTitle,
                            subtitle = aboutSubtitle,
                            icon = Icons.Default.Info,
                            onClick = onOpenAbout
                        )
                    }
                )
            )
        )
    )
}

@Composable
private fun SettingsTopBar(
    isSearchActive: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onBack: () -> Unit
) {
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(isSearchActive) {
        if (isSearchActive) {
            focusRequester.requestFocus()
        }
    }

    TopAppBar(
        title = {
            if (isSearchActive) {
                TextField(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.settings_search_hint)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        disabledContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                )
            } else {
                Text(stringResource(R.string.settings_title))
            }
        },
        navigationIcon = {
            IconButton(
                onClick = {
                    if (isSearchActive) onCloseSearch() else onBack()
                }
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back)
                )
            }
        },
        actions = {
            if (isSearchActive) {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchQueryChange("") }) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.settings_search_clear)
                        )
                    }
                }
            } else {
                IconButton(onClick = onOpenSearch) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = stringResource(R.string.settings_search_hint)
                    )
                }
            }
        }
    )
}

@Composable
private fun SettingsSectionBlock(
    title: String,
    showTopDivider: Boolean,
    content: @Composable ColumnScope.() -> Unit
) {
    if (showTopDivider) {
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
    }
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary
    )
    Spacer(modifier = Modifier.height(6.dp))
    Column(modifier = Modifier.fillMaxWidth(), content = content)
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    val contentAlpha = if (enabled) 1f else 0.38f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha)
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun SettingsNavigationRow(
    title: String,
    subtitle: String,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    showArrow: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.width(16.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge
            )
            if (subtitle.isNotEmpty()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(12.dp))
            trailing()
        } else if (showArrow) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun <T> SettingsDropdownField(
    label: String,
    selectedValue: T,
    options: List<T>,
    valueLabel: @Composable (T) -> String,
    optionTrailing: (@Composable (T) -> Unit)? = null,
    onSelect: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded }
    ) {
        OutlinedTextField(
            value = valueLabel(selectedValue),
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = {
                ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
            },
            modifier = Modifier
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth()
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = valueLabel(option),
                                modifier = Modifier.weight(1f)
                            )
                            if (optionTrailing != null) {
                                Spacer(modifier = Modifier.width(8.dp))
                                optionTrailing(option)
                            }
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    }
                )
            }
        }
    }
}

@Composable
private fun BackendModeSelector(
    selectedMode: BackendMode,
    availability: Map<BackendMode, Boolean>,
    onSelectMode: (BackendMode) -> Unit
) {
    val isAvailable = availability[selectedMode] ?: (selectedMode == BackendMode.NO_ROOT)

    Spacer(modifier = Modifier.height(6.dp))
    SettingsDropdownField(
        label = stringResource(R.string.backend_select_label),
        selectedValue = selectedMode,
        options = BackendMode.entries,
        valueLabel = { backendTitle(it) },
        optionTrailing = { mode ->
            val modeAvailable = availability[mode] ?: (mode == BackendMode.NO_ROOT)
            AvailabilityBadge(available = modeAvailable, compact = true)
        },
        onSelect = onSelectMode
    )

    Spacer(modifier = Modifier.height(10.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        AvailabilityBadge(available = isAvailable, compact = false)
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = backendDescription(selectedMode),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun AvailabilityBadge(available: Boolean, compact: Boolean) {
    Text(
        text = if (available) {
            stringResource(R.string.backend_status_available)
        } else {
            stringResource(R.string.backend_status_unavailable)
        },
        style = if (compact) {
            MaterialTheme.typography.labelSmall
        } else {
            MaterialTheme.typography.labelMedium
        },
        color = if (available) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.error
        }
    )
}

@Composable
private fun CompressionThreadsControl(
    visible: Boolean,
    threads: Int,
    maxThreads: Int,
    onSetThreads: (Int) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val clampedThreads = threads.coerceIn(2, maxThreads)

    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(
            animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
            expandFrom = Alignment.Top
        ) + fadeIn(animationSpec = tween(durationMillis = 120)),
        exit = shrinkVertically(
            animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing),
            shrinkTowards = Alignment.Top
        ) + fadeOut(animationSpec = tween(durationMillis = 100))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, bottom = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.settings_compression_threads_title),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                AnimatedContent(
                    targetState = clampedThreads,
                    transitionSpec = {
                        val direction = if (targetState >= initialState) 1 else -1
                        (slideInVertically(
                            animationSpec = tween(
                                durationMillis = 160,
                                easing = FastOutSlowInEasing
                            )
                        ) { fullHeight -> direction * fullHeight } +
                                fadeIn(animationSpec = tween(durationMillis = 140)))
                            .togetherWith(
                                slideOutVertically(
                                    animationSpec = tween(
                                        durationMillis = 160,
                                        easing = FastOutSlowInEasing
                                    )
                                ) { fullHeight -> -direction * fullHeight } +
                                        fadeOut(animationSpec = tween(durationMillis = 120))
                            )
                            .using(SizeTransform(clip = true))
                    },
                    label = "compression_threads_text"
                ) { count ->
                    Text(
                        text = stringResource(R.string.settings_compression_threads_value, count),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            val sliderState = key(maxThreads) {
                rememberSliderState(
                    value = clampedThreads.toFloat(),
                    steps = (maxThreads - 3).coerceAtLeast(0),
                    trackRange = 2f..maxThreads.toFloat()
                )
            }
            LaunchedEffect(clampedThreads, sliderState) {
                if (!sliderState.isDragging) {
                    sliderState.value = clampedThreads.toFloat()
                }
            }
            Slider(
                state = sliderState,
                onValueChange = { raw ->
                    val nextThreads = raw.roundToInt().coerceIn(2, maxThreads)
                    sliderState.value = nextThreads.toFloat()
                    if (nextThreads != clampedThreads) {
                        haptic.performTickHapticFeedback()
                        onSetThreads(nextThreads)
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun SettingsOverlays(
    showAbout: Boolean,
    onDismissAbout: () -> Unit,
    showKnownSshHosts: Boolean,
    onDismissKnownSshHosts: () -> Unit,
    knownSshHosts: List<KnownSshHost>,
    onRemoveKnownSshHost: (String) -> Unit,
    onClearKnownSshHosts: () -> Unit,
    onMessage: (String) -> Unit,
    pickingHomeForPane: PaneSide?,
    onDismissHomePicker: () -> Unit,
    leftHomeUri: VfsUri,
    rightHomeUri: VfsUri,
    showHidden: Boolean,
    vfsManager: VfsManager,
    storageRoots: List<DirectoryPickerRoot>,
    onSetHomeUri: (PaneSide, VfsUri) -> Unit,
    showSuPathDialog: Boolean,
    onDismissSuPathDialog: () -> Unit,
    customSuPath: String,
    onSetCustomSuPath: (String) -> Unit,
    pickingEditorThemeSlot: EditorThemePickerSlot?,
    onDismissEditorThemePicker: () -> Unit,
    editorThemeSettings: EditorThemeSettings,
    onSetEditorLightTheme: (String) -> Unit,
    onSetEditorDarkTheme: (String) -> Unit,
    onSetEditorFixedTheme: (String) -> Unit
) {
    if (showAbout) {
        PredictiveBackContainer(onBack = onDismissAbout) {
            AboutScreen(onBack = onDismissAbout)
        }
    }

    if (showKnownSshHosts) {
        PredictiveBackContainer(onBack = onDismissKnownSshHosts) {
            SshKnownHostsScreen(
                hosts = knownSshHosts,
                onRemoveHost = onRemoveKnownSshHost,
                onClearAll = onClearKnownSshHosts,
                onMessage = onMessage,
                onBack = onDismissKnownSshHosts
            )
        }
    }

    pickingHomeForPane?.let { targetPane ->
        val initialDir = if (targetPane == PaneSide.LEFT) leftHomeUri else rightHomeUri
        DirectoryPickerDialog(
            initialDir = initialDir,
            showHidden = showHidden,
            vfsManager = vfsManager,
            requireWritable = false,
            storageRoots = storageRoots,
            onDismiss = onDismissHomePicker,
            onSelect = { selectedUri ->
                onDismissHomePicker()
                onSetHomeUri(targetPane, selectedUri)
            }
        )
    }

    if (showSuPathDialog) {
        CustomSuPathDialog(
            currentPath = customSuPath,
            onDismiss = onDismissSuPathDialog,
            onConfirm = { newPath ->
                onDismissSuPathDialog()
                onSetCustomSuPath(newPath)
            }
        )
    }

    pickingEditorThemeSlot?.let { slot ->
        val (titleRes, themes, selectedId, onSelect) = when (slot) {
            EditorThemePickerSlot.LIGHT -> ThemePickerData(
                titleRes = R.string.settings_editor_theme_light,
                themes = TextMateManager.lightThemes(),
                selectedId = TextMateManager.resolveTheme(false, editorThemeSettings)?.id.orEmpty(),
                onSelect = onSetEditorLightTheme
            )
            EditorThemePickerSlot.DARK -> ThemePickerData(
                titleRes = R.string.settings_editor_theme_dark,
                themes = TextMateManager.darkThemes(),
                selectedId = TextMateManager.resolveTheme(true, editorThemeSettings)?.id.orEmpty(),
                onSelect = onSetEditorDarkTheme
            )
            EditorThemePickerSlot.FIXED -> ThemePickerData(
                titleRes = R.string.settings_editor_theme_fixed,
                themes = TextMateManager.themes(),
                selectedId = TextMateManager.resolveTheme(true, editorThemeSettings)?.id.orEmpty(),
                onSelect = onSetEditorFixedTheme
            )
        }
        EditorThemePickerDialog(
            title = stringResource(titleRes),
            themes = themes,
            selectedThemeId = selectedId,
            onDismiss = onDismissEditorThemePicker,
            onSelect = { themeId ->
                onDismissEditorThemePicker()
                onSelect(themeId)
            }
        )
    }
}

@Composable
private fun CustomSuPathDialog(
    currentPath: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var draft by remember(currentPath) { mutableStateOf(currentPath) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_custom_su_path_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.settings_custom_su_path_label)) },
                    placeholder = { Text(stringResource(R.string.settings_custom_su_path_hint)) },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.settings_custom_su_path_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(draft) }) {
                Text(stringResource(R.string.action_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
private fun backBehaviorTitle(behavior: BackButtonBehavior): String = when (behavior) {
    BackButtonBehavior.HISTORY_STACK -> stringResource(R.string.settings_back_behavior_history)
    BackButtonBehavior.PARENT_DIRECTORY -> stringResource(R.string.settings_back_behavior_parent)
}

@Composable
private fun backendTitle(mode: BackendMode): String = when (mode) {
    BackendMode.NO_ROOT -> stringResource(R.string.backend_no_root)
    BackendMode.ROOT -> stringResource(R.string.backend_root)
    BackendMode.SHIZUKU -> stringResource(R.string.backend_shizuku)
}

@Composable
private fun backendDescription(mode: BackendMode): String = when (mode) {
    BackendMode.NO_ROOT -> stringResource(R.string.backend_no_root_desc)
    BackendMode.ROOT -> stringResource(R.string.backend_root_desc)
    BackendMode.SHIZUKU -> stringResource(R.string.backend_shizuku_desc)
}

@Composable
private fun workspaceLayoutModeTitle(mode: WorkspaceLayoutMode): String = when (mode) {
    WorkspaceLayoutMode.DUAL_PANE -> stringResource(R.string.settings_layout_mode_dual_pane)
    WorkspaceLayoutMode.TABBED -> stringResource(R.string.settings_layout_mode_tabbed)
}

private enum class EditorThemePickerSlot {
    LIGHT, DARK, FIXED
}

private data class ThemePickerData(
    val titleRes: Int,
    val themes: List<EditorThemeInfo>,
    val selectedId: String,
    val onSelect: (String) -> Unit
)

@Composable
private fun editorThemeModeTitle(mode: EditorThemeMode): String = when (mode) {
    EditorThemeMode.FOLLOW_SYSTEM -> stringResource(R.string.settings_editor_theme_mode_system)
    EditorThemeMode.FIXED -> stringResource(R.string.settings_editor_theme_mode_fixed)
}

@Composable
private fun EditorThemePickerDialog(
    title: String,
    themes: List<EditorThemeInfo>,
    selectedThemeId: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(themes, query) {
        val q = query.trim()
        if (q.isEmpty()) themes else themes.filter {
            it.displayName.contains(q, ignoreCase = true) ||
                    it.id.contains(q, ignoreCase = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.editor_picker_search_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                ) {
                    items(filtered, key = { it.id }) { theme ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(theme.id) }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = theme.id == selectedThemeId,
                                onClick = { onSelect(theme.id) }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(theme.displayName)
                                Text(
                                    text = stringResource(
                                        if (theme.isDark) R.string.editor_theme_dark_tag
                                        else R.string.editor_theme_light_tag
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}