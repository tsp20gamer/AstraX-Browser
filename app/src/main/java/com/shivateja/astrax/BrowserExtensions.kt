package com.shivateja.astrax

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.WebView
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONObject
import org.json.JSONArray
import java.io.IOException
import java.net.URI
import java.nio.ByteBuffer
import java.util.Locale
import java.util.UUID

internal data class ImportedUserscript(val name: String, val source: String)

internal data class Userscript(
    val id: String,
    val name: String,
    val origins: List<String>,
    val source: String,
    val enabled: Boolean
)

internal class BrowserExtensions(context: Context) {
    private val prefs = context.getSharedPreferences("astrax_extensions", Context.MODE_PRIVATE)
    private val entries = mutableStateListOf<Userscript>()
    val scripts: List<Userscript> get() = entries

    init {
        entries.addAll(prefs.all.mapNotNull { (id, value) ->
            runCatching {
                val json = JSONObject(value as String)
                val origins = readOrigins(json)
                if (origins.isEmpty()) null else Userscript(
                    id, json.getString("name"), origins, json.getString("source"), json.optBoolean("enabled")
                )
            }.getOrNull()
        }.sortedBy { it.name.lowercase(Locale.ROOT) })
    }

    fun install(script: ImportedUserscript, origins: List<String>): Boolean {
        if (origins.isEmpty() || entries.any { it.origins.toSet() == origins.toSet() && it.source == script.source }) return false
        val entry = Userscript(UUID.randomUUID().toString(), script.name, origins, script.source, enabled = false)
        persist(entry)
        entries.add(entry)
        return true
    }

    fun updateOrigins(id: String, origins: List<String>) {
        val index = entries.indexOfFirst { it.id == id }
        if (index < 0 || origins.isEmpty()) return
        val updated = entries[index].copy(origins = origins)
        persist(updated)
        entries[index] = updated
    }

    fun exportBackup(): JSONArray = JSONArray(entries.map(::encode))

    fun restoreBackup(data: JSONArray): Int {
        var imported = 0
        data.objects().forEach { obj ->
            val source = obj.optString("source")
            val origins = readOrigins(obj)
            val name = obj.optString("name").trim().take(100).ifEmpty { "Userscript" }
            if (source.isNotBlank() && source.toByteArray(Charsets.UTF_8).size <= MAX_USERSCRIPT_BYTES &&
                '\u0000' !in source && install(ImportedUserscript(name, source), origins)) {
                imported++
            }
        }
        return imported
    }

    private fun readOrigins(json: JSONObject): List<String> =
        (json.optJSONArray("origins")?.strings() ?: listOf(json.optString("origin")))
            .mapNotNull(::userscriptSite).distinct().take(MAX_USERSCRIPT_SITES)

    fun setEnabled(id: String, enabled: Boolean) {
        val index = entries.indexOfFirst { it.id == id }
        if (index < 0 || entries[index].enabled == enabled) return
        val updated = entries[index].copy(enabled = enabled)
        persist(updated)
        entries[index] = updated
    }

    fun remove(id: String) {
        prefs.edit().remove(id).apply()
        entries.removeAll { it.id == id }
    }

    private fun encode(script: Userscript): JSONObject = JSONObject()
        .put("name", script.name)
        .put("origins", JSONArray(script.origins))
        .put("source", script.source)
        .put("enabled", script.enabled)

    private fun persist(script: Userscript) {
        prefs.edit().putString(script.id, encode(script).toString()).apply()
    }

    fun runOnPage(view: WebView, url: String) {
        if (entries.none { it.enabled }) return
        val origin = httpsOrigin(url) ?: return
        for (script in entries) {
            if (!script.enabled || origin !in script.origins) continue
            val marker = JSONObject.quote("__astrax_script_${script.id}")
            val allowedOrigin = JSONObject.quote(origin)
            // Check again in the renderer in case navigation started after onPageFinished.
            val guardedSource = buildString {
                appendLine("if (this !== this.top || this.location.origin !== $allowedOrigin || this[$marker]) throw 'AstraX userscript skipped';")
                appendLine("this[$marker] = true;")
                appendLine("(function () {")
                appendLine(script.source)
                appendLine("}).call(this);")
            }
            view.evaluateJavascript(guardedSource, null)
        }
    }
}

internal const val MAX_USERSCRIPT_SITES = 20
internal val BUILT_IN_USERSCRIPTS = listOf(
    ImportedUserscript("Underline links", "document.querySelectorAll('a[href]').forEach(a => { a.style.textDecoration = 'underline'; });"),
    ImportedUserscript("Highlight headings", "document.querySelectorAll('article h1, article h2, main h1, main h2').forEach(h => { h.style.borderInlineStart = '0.2em solid currentColor'; h.style.paddingInlineStart = '0.45em'; });")
)

internal fun userscriptSites(input: String): List<String>? {
    val entries = input.split(',', '\n').map(String::trim).filter(String::isNotEmpty)
    if (entries.isEmpty() || entries.size > MAX_USERSCRIPT_SITES) return null
    return entries.map { userscriptSite(it) ?: return null }.distinct()
}

private const val MAX_USERSCRIPT_BYTES = 256 * 1024

internal fun readUserscript(resolver: ContentResolver, uri: Uri): ImportedUserscript {
    val filename = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }.orEmpty()
    require(filename.endsWith(".js", ignoreCase = true)) { "Choose a .js or .user.js file." }

    val buffer = ByteArray(MAX_USERSCRIPT_BYTES + 1)
    val size = resolver.openInputStream(uri)?.use { input ->
        var total = 0
        while (total < buffer.size) {
            val count = input.read(buffer, total, buffer.size - total)
            if (count < 0) break
            total += count
        }
        total
    } ?: throw IOException("The selected file could not be opened.")
    require(size <= MAX_USERSCRIPT_BYTES) { "Userscripts must be 256 KB or smaller." }

    val source = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(buffer, 0, size)).toString().removePrefix("\uFEFF")
    require(source.isNotBlank() && '\u0000' !in source) { "Choose a non-empty JavaScript text file." }
    val suffixLength = if (filename.endsWith(".user.js", ignoreCase = true)) 8 else 3
    val name = filename.dropLast(suffixLength).trim().take(100).ifEmpty { "Userscript" }
    return ImportedUserscript(name, source)
}

internal fun userscriptSite(input: String): String? {
    val value = input.trim()
    val uri = parseWebUri(if ("://" in value) value else "https://$value") ?: return null
    if (uri.rawPath !in listOf("", "/") || uri.rawQuery != null || uri.rawFragment != null) return null
    return httpsOrigin(uri)
}

internal fun userscriptPageOrigin(url: String): String? = httpsOrigin(url)

private fun httpsOrigin(url: String): String? = parseWebUri(url)?.let(::httpsOrigin)

private fun parseWebUri(url: String): URI? = runCatching { URI(url) }.getOrNull()

private fun httpsOrigin(uri: URI): String? {
    if (!uri.scheme.equals("https", ignoreCase = true) || uri.rawUserInfo != null) return null
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    if (uri.port == 0 || uri.port > 65535) return null
    return if (uri.port == -1 || uri.port == 443) "https://$host" else "https://$host:${uri.port}"
}
