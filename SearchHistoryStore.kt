package com.auravyn.music.data

import android.content.Context

/**
 * Keeps strictly the 10 most recent search terms; older entries are automatically evicted.
 */
class SearchHistoryStore(context: Context) {
    private val prefs = context.getSharedPreferences("auravyn_search", Context.MODE_PRIVATE)
    private val key = "history_items"
    private val delimiter = "\u001F"
    private val maxItems = 10

    fun getHistory(): List<String> =
        prefs.getString(key, "")
            ?.split(delimiter)
            ?.filter { it.isNotBlank() }
            .orEmpty()

    fun add(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) return
        val updated = (listOf(clean) + getHistory().filterNot { it.equals(clean, ignoreCase = true) })
            .take(maxItems)
        prefs.edit().putString(key, updated.joinToString(delimiter)).apply()
    }

    fun remove(query: String) {
        val updated = getHistory().filterNot { it.equals(query, ignoreCase = true) }
        prefs.edit().putString(key, updated.joinToString(delimiter)).apply()
    }

    fun clear() {
        prefs.edit().remove(key).apply()
    }
}
