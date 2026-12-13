package com.shivateja.astrax

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONObject

internal data class OfflineArticle(val url: String, val title: String, val text: String, val savedAt: Long)

internal class OfflineReading(context: Context) {
    private val prefs = context.getSharedPreferences("astrax_offline_reading", Context.MODE_PRIVATE)
    private val items = mutableStateListOf<OfflineArticle>()
    val articles: List<OfflineArticle> get() = items

    init {
        items.addAll(prefs.all.mapNotNull { (url, raw) ->
            runCatching {
                val data = JSONObject(raw as String)
                OfflineArticle(url, data.getString("title"), data.getString("text"), data.getLong("savedAt"))
            }.getOrNull()
        }.sortedByDescending { it.savedAt })
    }

    fun save(url: String, title: String, text: String): Boolean {
        val index = items.indexOfFirst { it.url == url }
        if (index < 0 && items.size >= 100) return false
        val article = OfflineArticle(url, title, text, System.currentTimeMillis())
        val data = JSONObject().put("title", title).put("text", text).put("savedAt", article.savedAt)
        prefs.edit().putString(url, data.toString()).apply()
        if (index >= 0) items.removeAt(index)
        items.add(0, article)
        return true
    }

    fun remove(article: OfflineArticle) {
        if (items.remove(article)) prefs.edit().remove(article.url).apply()
    }
}
