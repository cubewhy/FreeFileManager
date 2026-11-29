package dev.cubewhy.freefilemanager.search

import android.content.Context
import org.json.JSONArray
import androidx.core.content.edit

class SearchHistoryStore(context: Context) {
    private val prefs = context.getSharedPreferences("ffm_search_history", Context.MODE_PRIVATE)

    fun load(): List<String> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            List(array.length()) { idx -> array.getString(idx) }
        }.getOrDefault(emptyList())
    }

    fun record(query: String): List<String> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return load()
        val updated = (listOf(trimmed) + load().filterNot { it == trimmed }).take(MAX_ITEMS)
        save(updated)
        return updated
    }

    fun remove(query: String): List<String> {
        val updated = load().filterNot { it == query }
        save(updated)
        return updated
    }

    fun clear() {
        prefs.edit { remove(KEY_HISTORY) }
    }

    private fun save(items: List<String>) {
        val array = JSONArray()
        items.forEach { array.put(it) }
        prefs.edit { putString(KEY_HISTORY, array.toString()) }
    }

    companion object {
        private const val KEY_HISTORY = "queries"
        private const val MAX_ITEMS = 20
    }
}