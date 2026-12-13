package com.shivateja.astrax

import android.content.ContentResolver
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.ByteArrayOutputStream
import java.net.URI

private const val MAX_BACKUP_BYTES = 8 * 1024 * 1024

internal fun readBrowserBackup(resolver: ContentResolver, uri: Uri): JSONObject =
    resolver.openInputStream(uri)?.use { input ->
        val text = readBounded(input, MAX_BACKUP_BYTES).toString(Charsets.UTF_8).removePrefix("\uFEFF")
        JSONObject(text).also { backup ->
            require(backup.optString("format") == "astrax-browser-backup" && backup.optInt("version") == 1)
            require(listOf("bookmarks", "adExceptions", "userscripts").all { backup.opt(it) is JSONArray })
            require(backup.opt("settings") is JSONObject)
        }
    } ?: error("Unable to open the backup file")

internal fun writeBrowserBackup(resolver: ContentResolver, uri: Uri, backup: JSONObject) {
    val bytes = backup.toString(2).toByteArray(Charsets.UTF_8)
    require(bytes.size <= MAX_BACKUP_BYTES) { "Backup is too large" }
    val stream = resolver.openOutputStream(uri, "wt") ?: error("Unable to write the backup file")
    stream.use { it.write(bytes) }
}

private fun readBounded(input: InputStream, limit: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        require(output.size() + count <= limit) { "Backup is too large" }
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}

internal fun isRegularWebUrl(url: String): Boolean = runCatching {
    val uri = URI(url)
    (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) &&
        uri.host != null && uri.rawUserInfo == null
}.getOrDefault(false)

internal fun JSONArray.objects(): List<JSONObject> =
    (0 until length()).mapNotNull(::optJSONObject)

internal fun JSONArray.strings(): List<String> =
    (0 until length()).mapNotNull { opt(it) as? String }
