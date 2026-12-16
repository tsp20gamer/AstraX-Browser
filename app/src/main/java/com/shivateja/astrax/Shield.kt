package com.shivateja.astrax

import android.content.Context
import android.webkit.WebView
import androidx.compose.runtime.*
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject

/** Only accept single, literal ad names. Never run JavaScript supplied by a filter list. */
internal class YoutubeRules {
    private val add = linkedSetOf<String>()
    private val except = mutableSetOf<String>()

    fun parse(line: String) {
        if (line.length > 240 || !line.startsWith("youtube.com#")) return
        val rule = line.substringAfter("youtube.com")
        val permit = rule.startsWith("#@#") || rule.startsWith("#@%#")
        val body = rule.replaceFirst("#@", "#")
        val name = when {
            body.startsWith("##+js(json-prune,") && body.endsWith(")") ->
                body.substringAfter(',').dropLast(1).trim()
            body.startsWith("#%#//scriptlet(") && body.endsWith(")") -> {
                val args = body.substringAfter('(').dropLast(1).split(',').map { it.trim().trim('\'', '"') }
                if (args.size != 2 || args.first() != "json-prune") return
                args.last()
            }
            else -> return
        }
        if (!adKey.matches(name)) return
        val dest = if (permit) except else add
        if (dest.size < 64) dest.add(name)
    }
    fun active() = (add - except).toList()

    companion object {
        private val adKey = Regex("""(?:ad[A-Z]|playerAd|promoted[A-Z]|shortsAd|reelAd)[a-zA-Z0-9_]{0,60}""")
    }
}

internal class Shield(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("liquid", Context.MODE_PRIVATE)
    private val script by lazy { ctx.assets.open("shield-youtube.js").bufferedReader().use { it.readText() } }
    var mode by mutableIntStateOf(prefs.getInt("shield_mode", 0).coerceIn(0, 2))
        private set
    var custom by mutableIntStateOf(prefs.getInt("shield_options", STANDARD) and ALL)
        private set
    val options get() = when (mode) { 1 -> ALL; 2 -> custom; else -> STANDARD }
    var blocked by mutableLongStateOf(prefs.getLong("yt_blocked", 0))
        private set
    var skipped by mutableLongStateOf(prefs.getLong("yt_skipped", 0))
        private set
    var failures by mutableLongStateOf(prefs.getLong("yt_failures", 0))
        private set
    var revision by mutableIntStateOf(0)
        private set

    fun configure(index: Int, mask: Int = custom) {
        mode = index.coerceIn(0, 2)
        custom = mask and ALL
        prefs.edit().putInt("shield_mode", mode).putInt("shield_options", custom).apply()
        revision++
    }
    fun rulesChanged() { revision++ }

    fun javascript(engine: FilterEngine): String {
        val keys = JSONArray(engine.youtubeKeys)
        return "\n;(" + script + ")(" + options + "," + keys + ");\n"
    }

    fun extraCssJs(): String {
        if (options and EXTRA == 0) return ""
        return """(function(){
          if(document.getElementById('ax-ad-slots'))return;
          var s=document.createElement('style');s.id='ax-ad-slots';
          s.textContent='ins.adsbygoogle,[data-ad-slot][data-ad-client],div[id^="div-gpt-ad-"],iframe[id^="google_ads_iframe_"]{display:none!important}';
          (document.head||document.documentElement).appendChild(s);
        })();"""
    }

    private fun persist() {
        prefs.edit().putLong("yt_blocked", blocked).putLong("yt_skipped", skipped)
            .putLong("yt_failures", failures).apply()
    }

    fun reset() {
        blocked = 0L
        skipped = 0L
        failures = 0L
        persist()
    }

    // Accept bounded counts only from top-level YouTube HTTPS documents, never private tabs.
    fun attach(view: WebView, enabled: () -> Boolean) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        var last = -1000L
        runCatching {
            WebViewCompat.addWebMessageListener(view, "AstraXShieldStats",
                setOf("https://youtube.com", "https://*.youtube.com", "https://*.youtube-nocookie.com")
            ) { _, message, _, main, _ ->
                val now = android.os.SystemClock.elapsedRealtime()
                if (main && now - last >= 400 && enabled()) {
                    runCatching {
                        val raw = message.data.orEmpty()
                        if (raw.length in 7..32) {
                            val counts = JSONArray(raw)
                            if (counts.length() == 3) {
                                blocked += counts.getInt(0).coerceIn(0, 200)
                                skipped += counts.getInt(1).coerceIn(0, 10)
                                failures += counts.getInt(2).coerceIn(0, 10)
                                last = now
                                persist()
                            }
                        }
                    }
                }
            }
        }
    }

    companion object {
        const val PLAYER = 1
        const val FEED = 2
        const val SHORTS = 4
        const val SKIP = 8
        const val FAST = 16
        const val EXTRA = 32
        const val STANDARD = PLAYER or FEED or SHORTS or SKIP
        const val ALL = STANDARD or FAST or EXTRA
        fun youtube(host: String): Boolean {
            val h = host.lowercase()
            return h == "youtube.com" || h.endsWith(".youtube.com") || h == "youtu.be" ||
                h == "youtube-nocookie.com" || h.endsWith(".youtube-nocookie.com")
        }
    }
}
