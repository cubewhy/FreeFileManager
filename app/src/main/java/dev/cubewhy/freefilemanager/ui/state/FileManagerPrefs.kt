package dev.cubewhy.freefilemanager.ui.state

import android.content.Context
import android.os.Environment
import androidx.core.content.edit
import dev.cubewhy.freefilemanager.archive.ArchiveUtils
import dev.cubewhy.freefilemanager.editor.EditorThemeMode
import dev.cubewhy.freefilemanager.editor.EditorThemeSettings
import dev.cubewhy.freefilemanager.ui.components.QuickSheetTab
import dev.cubewhy.freefilemanager.vfs.Bookmark
import dev.cubewhy.freefilemanager.vfs.VfsUri
import org.json.JSONArray
import org.json.JSONObject

internal data class LastWorkspaceState(
    val leftUri: VfsUri? = null,
    val rightUri: VfsUri? = null,
    val activePane: PaneSide = PaneSide.LEFT,
    val tabUris: List<VfsUri> = emptyList(),
    val activeTabIndex: Int = 0
)

internal class FileManagerPrefs(context: Context) {
    private val settings = context.getSharedPreferences("ffm_settings", Context.MODE_PRIVATE)
    private val bookmarks = context.getSharedPreferences("ffm_bookmarks", Context.MODE_PRIVATE)

    var autoBackupOnSave: Boolean
        get() = settings.getBoolean(KEY_AUTO_BACKUP_ON_SAVE, false)
        set(value) = settings.edit { putBoolean(KEY_AUTO_BACKUP_ON_SAVE, value) }

    var autoBackupOnRemote: Boolean
        get() = settings.getBoolean(KEY_AUTO_BACKUP_ON_REMOTE, false)
        set(value) = settings.edit { putBoolean(KEY_AUTO_BACKUP_ON_REMOTE, value) }

    var remoteSearchEnabled: Boolean
        get() = settings.getBoolean(KEY_REMOTE_SEARCH, true)
        set(value) = settings.edit { putBoolean(KEY_REMOTE_SEARCH, value) }

    var multithreadedCompression: Boolean
        get() = settings.getBoolean(KEY_MULTITHREADED_COMPRESSION, true)
        set(value) = settings.edit { putBoolean(KEY_MULTITHREADED_COMPRESSION, value) }

    var compressionThreads: Int
        get() {
            val max = ArchiveUtils.maxWorkerCount()
            return settings.getInt(KEY_COMPRESSION_THREADS, max)
                .coerceIn(if (max >= 2) 2 else 1, max)
        }
        set(value) = settings.edit { putInt(KEY_COMPRESSION_THREADS, value) }

    var calculateChecksumRemotely: Boolean
        get() = settings.getBoolean(KEY_REMOTE_CHECKSUM, true)
        set(value) = settings.edit { putBoolean(KEY_REMOTE_CHECKSUM, value) }

    var autoCheckUpdates: Boolean
        get() = settings.getBoolean(KEY_AUTO_CHECK_UPDATES, true)
        set(value) = settings.edit { putBoolean(KEY_AUTO_CHECK_UPDATES, value) }

    var showLongPressHints: Boolean
        get() = settings.getBoolean(KEY_SHOW_LONG_PRESS_HINTS, true)
        set(value) = settings.edit { putBoolean(KEY_SHOW_LONG_PRESS_HINTS, value) }

    var longPressHintShown: Boolean
        get() = settings.getBoolean(KEY_LONG_PRESS_HINT_SHOWN, false)
        set(value) = settings.edit { putBoolean(KEY_LONG_PRESS_HINT_SHOWN, value) }

    var ignoredUpdateTag: String?
        get() = settings.getString(KEY_IGNORED_UPDATE_TAG, null)
        set(value) = settings.edit { putString(KEY_IGNORED_UPDATE_TAG, value) }

    var trashEnabled: Boolean
        get() = settings.getBoolean(KEY_TRASH_ENABLED, false)
        set(value) = settings.edit { putBoolean(KEY_TRASH_ENABLED, value) }

    var backButtonBehavior: BackButtonBehavior
        get() = readEnum(KEY_BACK_BUTTON_BEHAVIOR, BackButtonBehavior.HISTORY_STACK)
        set(value) = settings.edit { putString(KEY_BACK_BUTTON_BEHAVIOR, value.name) }

    var workspaceLayoutMode: WorkspaceLayoutMode
        get() = readEnum(KEY_WORKSPACE_LAYOUT_MODE, WorkspaceLayoutMode.DUAL_PANE)
        set(value) = settings.edit { putString(KEY_WORKSPACE_LAYOUT_MODE, value.name) }

    var quickSheetTab: QuickSheetTab
        get() = readEnum(KEY_QUICK_SHEET_TAB, QuickSheetTab.HISTORY)
        set(value) = settings.edit { putString(KEY_QUICK_SHEET_TAB, value.name) }

    var sortMode: SortMode
        get() = readEnum(KEY_SORT_MODE, SortMode.NAME_ASC)
        set(value) = settings.edit { putString(KEY_SORT_MODE, value.name) }

    var showHidden: Boolean
        get() = settings.getBoolean(KEY_SHOW_HIDDEN, false)
        set(value) = settings.edit { putBoolean(KEY_SHOW_HIDDEN, value) }

    var rememberLastPaths: Boolean
        get() = settings.getBoolean(KEY_REMEMBER_LAST_PATHS, false)
        set(value) = settings.edit { putBoolean(KEY_REMEMBER_LAST_PATHS, value) }

    fun loadLastWorkspace(): LastWorkspaceState {
        val leftUri = settings.getString(KEY_LAST_LEFT_URI, null)
            ?.takeIf { it.isNotBlank() }
            ?.let(VfsUri::parse)
        val rightUri = settings.getString(KEY_LAST_RIGHT_URI, null)
            ?.takeIf { it.isNotBlank() }
            ?.let(VfsUri::parse)
        val activePane = readEnum(KEY_LAST_ACTIVE_PANE, PaneSide.LEFT)
        val tabUris = readJsonStringList(KEY_LAST_TAB_URIS)
            .filter { it.isNotBlank() }
            .map(VfsUri::parse)
        val activeTabIndex = settings.getInt(KEY_LAST_ACTIVE_TAB_INDEX, 0)
        return LastWorkspaceState(
            leftUri = leftUri,
            rightUri = rightUri,
            activePane = activePane,
            tabUris = tabUris,
            activeTabIndex = activeTabIndex
        )
    }

    fun saveLastWorkspace(workspace: LastWorkspaceState) {
        val tabArray = JSONArray()
        workspace.tabUris.forEach { tabArray.put(it.toUriString()) }
        settings.edit {
            workspace.leftUri?.let { putString(KEY_LAST_LEFT_URI, it.toUriString()) }
                ?: remove(KEY_LAST_LEFT_URI)
            workspace.rightUri?.let { putString(KEY_LAST_RIGHT_URI, it.toUriString()) }
                ?: remove(KEY_LAST_RIGHT_URI)
            putString(KEY_LAST_ACTIVE_PANE, workspace.activePane.name)
            putString(KEY_LAST_TAB_URIS, tabArray.toString())
            putInt(KEY_LAST_ACTIVE_TAB_INDEX, workspace.activeTabIndex)
        }
    }

    fun clearLastWorkspace() {
        settings.edit {
            remove(KEY_LAST_LEFT_URI)
            remove(KEY_LAST_RIGHT_URI)
            remove(KEY_LAST_ACTIVE_PANE)
            remove(KEY_LAST_TAB_URIS)
            remove(KEY_LAST_ACTIVE_TAB_INDEX)
        }
    }

    fun loadHomeUri(side: PaneSide, fallback: VfsUri): VfsUri {
        val key = if (side == PaneSide.LEFT) KEY_LEFT_HOME_URI else KEY_RIGHT_HOME_URI
        val raw = settings.getString(key, null)?.takeIf { it.isNotBlank() } ?: return fallback
        return VfsUri.parse(raw)
    }

    fun saveHomeUri(side: PaneSide, uri: VfsUri) {
        val key = if (side == PaneSide.LEFT) KEY_LEFT_HOME_URI else KEY_RIGHT_HOME_URI
        settings.edit { putString(key, uri.toUriString()) }
    }

    fun loadEditorThemeSettings(): EditorThemeSettings = EditorThemeSettings(
        mode = readEnum(KEY_EDITOR_THEME_MODE, EditorThemeMode.FOLLOW_SYSTEM),
        lightThemeId = settings.getString(KEY_EDITOR_THEME_LIGHT, "").orEmpty(),
        darkThemeId = settings.getString(KEY_EDITOR_THEME_DARK, "").orEmpty(),
        fixedThemeId = settings.getString(KEY_EDITOR_THEME_FIXED, "").orEmpty(),
        followAppBackground = settings.getBoolean(KEY_EDITOR_THEME_FOLLOW_APP_BG, false)
    )

    fun saveEditorThemeSettings(updated: EditorThemeSettings) {
        settings.edit {
            putString(KEY_EDITOR_THEME_MODE, updated.mode.name)
            putString(KEY_EDITOR_THEME_LIGHT, updated.lightThemeId)
            putString(KEY_EDITOR_THEME_DARK, updated.darkThemeId)
            putString(KEY_EDITOR_THEME_FIXED, updated.fixedThemeId)
            putBoolean(KEY_EDITOR_THEME_FOLLOW_APP_BG, updated.followAppBackground)
        }
    }

    fun loadNavigationHistory(): List<VfsUri> =
        readJsonStringList(KEY_NAV_HISTORY).map(VfsUri::parse)

    fun saveNavigationHistory(items: List<VfsUri>) =
        writeJsonStringList(KEY_NAV_HISTORY, items.map { it.toUriString() })

    fun loadExternalStorageOrder(): List<String> =
        readJsonStringList(KEY_EXTERNAL_STORAGE_ORDER).filter { it.isNotEmpty() }

    fun saveExternalStorageOrder(keys: List<String>) =
        writeJsonStringList(KEY_EXTERNAL_STORAGE_ORDER, keys)

    fun initDefaultBookmarks() {
        if (bookmarks.getBoolean("is_default_initialized", false)) return
        val downloadDir =
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (downloadDir != null && downloadDir.exists() && downloadDir.isDirectory) {
            val defaultBookmark = Bookmark(
                label = downloadDir.name,
                uri = VfsUri.local(downloadDir.path),
                isDirectory = true
            )
            saveBookmarks((loadBookmarks() + defaultBookmark).distinctBy { it.uri.toUriString() })
        }
        bookmarks.edit { putBoolean("is_default_initialized", true) }
    }

    fun loadBookmarks(): List<Bookmark> {
        val orderedRaw = bookmarks.getString(KEY_BOOKMARKS_ORDERED, null)
        if (orderedRaw != null) {
            return runCatching {
                val arr = JSONArray(orderedRaw)
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val uriRaw = obj.optString("uri")
                        if (uriRaw.isNotEmpty()) {
                            add(
                                Bookmark(
                                    label = obj.optString("label"),
                                    uri = VfsUri.parse(uriRaw),
                                    isDirectory = obj.optBoolean("isDirectory", true)
                                )
                            )
                        }
                    }
                }
            }.getOrDefault(emptyList())
        }
        val raw = bookmarks.getStringSet(KEY_BOOKMARKS, emptySet()).orEmpty()
        return raw.mapNotNull { entry ->
            val parts = entry.split('|', limit = 3)
            when (parts.size) {
                3 -> Bookmark(parts[0], VfsUri.parse(parts[2]), parts[1] == "1")
                2 -> Bookmark(parts[0], VfsUri.parse(parts[1]), true)
                else -> null
            }
        }.sortedBy { it.label.lowercase() }
    }

    fun saveBookmarks(list: List<Bookmark>) {
        val arr = JSONArray()
        list.distinctBy { it.uri.toUriString() }.forEach { bookmark ->
            arr.put(
                JSONObject().apply {
                    put("label", bookmark.label)
                    put("uri", bookmark.uri.toUriString())
                    put("isDirectory", bookmark.isDirectory)
                }
            )
        }
        bookmarks.edit {
            putString(KEY_BOOKMARKS_ORDERED, arr.toString())
            remove(KEY_BOOKMARKS)
        }
    }

    private inline fun <reified T : Enum<T>> readEnum(key: String, default: T): T {
        val raw = settings.getString(key, default.name)
        return runCatching { enumValueOf<T>(raw ?: "") }.getOrDefault(default)
    }

    private fun readJsonStringList(key: String): List<String> {
        val raw = settings.getString(key, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { idx -> arr.getString(idx) }
        }.getOrDefault(emptyList())
    }

    private fun writeJsonStringList(key: String, values: List<String>) {
        val arr = JSONArray()
        values.forEach { arr.put(it) }
        settings.edit { putString(key, arr.toString()) }
    }

    companion object {
        private const val KEY_BOOKMARKS = "custom_bookmarks"
        private const val KEY_LEFT_HOME_URI = "home_uri"
        private const val KEY_RIGHT_HOME_URI = "right_home_uri"
        private const val KEY_NAV_HISTORY = "nav_history"
        private const val KEY_QUICK_SHEET_TAB = "quick_sheet_tab"
        private const val KEY_REMOTE_CHECKSUM = "calculate_checksum_remotely"
        private const val KEY_BOOKMARKS_ORDERED = "custom_bookmarks_ordered_v1"
        private const val KEY_EXTERNAL_STORAGE_ORDER = "external_storage_order_v1"
        private const val KEY_AUTO_CHECK_UPDATES = "auto_check_updates"
        private const val KEY_IGNORED_UPDATE_TAG = "ignored_update_tag"
        private const val KEY_AUTO_BACKUP_ON_SAVE = "auto_backup_on_save"
        private const val KEY_AUTO_BACKUP_ON_REMOTE = "auto_backup_on_remote"
        const val KEY_BACK_BUTTON_BEHAVIOR = "back_button_behavior"
        private const val KEY_REMOTE_SEARCH = "remote_search_enabled"
        private const val KEY_MULTITHREADED_COMPRESSION = "multithreaded_compression"
        private const val KEY_COMPRESSION_THREADS = "compression_threads"
        private const val KEY_WORKSPACE_LAYOUT_MODE = "workspace_layout_mode"
        private const val KEY_TRASH_ENABLED = "trash_enabled"
        private const val KEY_EDITOR_THEME_MODE = "editor_theme_mode"
        private const val KEY_EDITOR_THEME_LIGHT = "editor_theme_light"
        private const val KEY_EDITOR_THEME_DARK = "editor_theme_dark"
        private const val KEY_EDITOR_THEME_FIXED = "editor_theme_fixed"
        private const val KEY_EDITOR_THEME_FOLLOW_APP_BG = "editor_theme_follow_app_bg"
        private const val KEY_SORT_MODE = "sort_mode"
        private const val KEY_SHOW_HIDDEN = "show_hidden"
        private const val KEY_REMEMBER_LAST_PATHS = "remember_last_paths"
        private const val KEY_LAST_LEFT_URI = "last_left_uri"
        private const val KEY_LAST_RIGHT_URI = "last_right_uri"
        private const val KEY_LAST_ACTIVE_PANE = "last_active_pane"
        private const val KEY_LAST_TAB_URIS = "last_tab_uris_v1"
        private const val KEY_LAST_ACTIVE_TAB_INDEX = "last_active_tab_index"
        private const val KEY_SHOW_LONG_PRESS_HINTS = "show_long_press_hints"
        private const val KEY_LONG_PRESS_HINT_SHOWN = "long_press_hint_shown"
    }
}