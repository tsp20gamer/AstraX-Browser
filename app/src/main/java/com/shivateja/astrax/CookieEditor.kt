package com.shivateja.astrax

import android.webkit.CookieManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// ── Inbuilt Cookie Editor ────────────────────────────────────────────────────
// Android's CookieManager only exposes "name=value" pairs for a URL: it does
// not report a cookie's Domain / Path / Expires / HttpOnly / SameSite
// attributes. So this editor lists every cookie the current site would
// receive, lets the user add or overwrite one (with attributes they choose),
// delete one (expire it on the host and parent-domain variants), or clear
// the whole site. Editing a session cookie can log the user out — the sheet
// says so up front.

internal data class SiteCookie(val name: String, val value: String)

internal object CookieEditorEngine {
    private fun origins(host: String): List<String> {
        val h = host.trim().lowercase().removePrefix("www.")
        if (h.isEmpty()) return emptyList()
        return listOf("https://$h/", "https://www.$h/", "http://$h/")
    }

    fun list(host: String): List<SiteCookie> {
        val cm = runCatching { CookieManager.getInstance() }.getOrNull() ?: return emptyList()
        val byName = LinkedHashMap<String, SiteCookie>()
        origins(host).forEach { origin ->
            val raw = runCatching { cm.getCookie(origin) }.getOrNull() ?: return@forEach
            raw.split(';').forEach { pair ->
                val name = pair.substringBefore('=').trim()
                if (name.isNotEmpty() && name !in byName) {
                    byName[name] = SiteCookie(name, pair.substringAfter('=', "").trim())
                }
            }
        }
        return byName.values.sortedBy { it.name.lowercase() }
    }

    /** Returns an error message, or null when the cookie was written. */
    fun save(
        host: String,
        name: String,
        value: String,
        domain: String,
        path: String,
        expiresDays: Int?,
        secure: Boolean,
        sameSite: String?
    ): String? {
        val n = name.trim()
        if (n.isEmpty()) return "Cookie name is empty"
        if (n.any { it.isWhitespace() || it == '=' || it == ';' || it == ',' }) {
            return "Cookie name cannot contain spaces, = ; or ,"
        }
        if (value.any { it == ';' || it == '\n' || it == '\r' }) {
            return "Cookie value cannot contain ; or line breaks"
        }
        val h = host.trim().lowercase().removePrefix("www.")
        val d = domain.trim().lowercase()
        if (d.isNotEmpty() && d.removePrefix(".") != h && !h.endsWith("." + d.removePrefix("."))) {
            return "Domain must be $h or a parent of it"
        }
        val p = path.trim().ifEmpty { "/" }
        if (!p.startsWith("/")) return "Path must start with /"
        val cm = runCatching { CookieManager.getInstance() }.getOrNull()
            ?: return "Cookie store unavailable"
        val sb = StringBuilder("$n=$value; Path=$p")
        if (d.isNotEmpty()) sb.append("; Domain=$d")
        if (expiresDays != null && expiresDays > 0) {
            val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
            fmt.timeZone = TimeZone.getTimeZone("GMT")
            sb.append("; Expires=").append(
                fmt.format(Date(System.currentTimeMillis() + expiresDays * 86_400_000L))
            )
        }
        if (secure) sb.append("; Secure")
        if (!sameSite.isNullOrBlank()) sb.append("; SameSite=$sameSite")
        // SameSite=None is only honoured together with Secure.
        if (sameSite == "None" && !secure) sb.append("; Secure")
        runCatching {
            cm.setCookie("https://$h/", sb.toString())
            cm.flush()
        }.onFailure { return "Could not save cookie" }
        return null
    }

    fun delete(host: String, name: String) {
        val h = host.trim().lowercase().removePrefix("www.")
        if (h.isEmpty() || name.isBlank()) return
        runCatching {
            val cm = CookieManager.getInstance()
            val expired = "$name=; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Max-Age=0"
            origins(h).forEach { origin ->
                cm.setCookie(origin, "$expired; Path=/")
                cm.setCookie(origin, "$expired; Domain=.$h; Path=/")
                cm.setCookie(origin, "$expired; Domain=$h; Path=/")
            }
            cm.flush()
        }
    }
}

@Composable
internal fun CookieEditorSheet(s: BrowserState, tab: Tab, onDismiss: () -> Unit) {
    val host = hostOf(tab.url).lowercase().removePrefix("www.")
    var refresh by remember { mutableIntStateOf(0) }
    val cookies = remember(host, refresh) { CookieEditorEngine.list(host) }
    var editing by remember { mutableStateOf<SiteCookie?>(null) }
    var adding by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val shown = cookies.filter {
        query.isBlank() || it.name.contains(query, true) || it.value.contains(query, true)
    }

    BackHandler(enabled = true) {
        if (editing != null || adding) { editing = null; adding = false } else onDismiss()
    }
    GlassLiveWindowLease(active = true)
    val scrimColor = scrim(0.46f)

    Box(
        Modifier
            .fillMaxSize()
            .drawBehind { drawRect(scrimColor) }
            .clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 16.dp)
                .widthIn(max = 400.dp)
                .heightIn(max = 680.dp)
                .liquidGlass(CardShape, 1.24f, 0.06f, reactive = false, blurProgress = { 1f })
                .clickable(remember { MutableInteractionSource() }, null) {}
                .padding(14.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(38.dp).glassTile(CircleShape, 0.18f, LocalGlassStyle.current.accent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(AppleIcons.Cookie, null, tint = LocalGlassStyle.current.accent, modifier = Modifier.size(19.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Cookie Editor", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "$host · ${cookies.size} cookie${if (cookies.size == 1) "" else "s"}",
                        color = TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                GlassIconButton(AppleIcons.Close, "Close", onClick = onDismiss, size = 32.dp, iconSize = 15.dp, filled = false)
            }

            Spacer(Modifier.height(8.dp))
            Text(
                "Editing a session cookie can log you out. Android does not expose a cookie's domain, path or expiry, so edits write the attributes you pick below.",
                color = TextTertiary, fontSize = 11.5.sp, lineHeight = 15.sp
            )
            Spacer(Modifier.height(10.dp))

            val formTarget = editing
            if (adding || formTarget != null) {
                CookieForm(
                    host = host,
                    initial = formTarget,
                    onCancel = { editing = null; adding = false },
                    onSaved = { newName ->
                        // Renaming = write new, expire old.
                        if (formTarget != null && newName != formTarget.name) {
                            CookieEditorEngine.delete(host, formTarget.name)
                        }
                        editing = null; adding = false; refresh++
                        s.notify("Cookie saved for $host")
                    },
                    onError = { s.notify(it) }
                )
            } else {
                CookieField(query, { query = it }, "Search cookies")
                Spacer(Modifier.height(8.dp))
                Column(
                    Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (shown.isEmpty()) {
                        Text(
                            if (cookies.isEmpty()) "No cookies for this site yet." else "No cookies match \"$query\".",
                            color = TextTertiary, fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 12.dp)
                        )
                    }
                    shown.forEach { cookie ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(TextPrimary.copy(alpha = 0.05f), RoundedCornerShape(14.dp))
                                .clickableHaptic { editing = cookie }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(cookie.name, color = TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(cookie.value.ifEmpty { "(empty)" }, color = TextTertiary, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            GlassIconButton(
                                AppleIcons.Delete, "Delete ${cookie.name}",
                                onClick = {
                                    CookieEditorEngine.delete(host, cookie.name)
                                    refresh++
                                    s.notify("Deleted ${cookie.name}")
                                },
                                size = 30.dp, iconSize = 15.dp, filled = false
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPillButton("Add cookie", onClick = { adding = true }, icon = AppleIcons.Add, accent = true, modifier = Modifier.weight(1f))
                    GlassPillButton("Reload page", onClick = { tab.web?.reload(); onDismiss() }, icon = AppleIcons.Refresh)
                }
                Spacer(Modifier.height(8.dp))
                GlassPillButton(
                    "Clear all cookies for $host",
                    onClick = { s.clearCookiesForSite(host); refresh++ },
                    icon = AppleIcons.DeleteSweep,
                    accentColor = Bad,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun CookieForm(
    host: String,
    initial: SiteCookie?,
    onCancel: () -> Unit,
    onSaved: (newName: String) -> Unit,
    onError: (String) -> Unit
) {
    var name by remember(initial) { mutableStateOf(initial?.name ?: "") }
    var value by remember(initial) { mutableStateOf(initial?.value ?: "") }
    var domain by remember(initial) { mutableStateOf(".$host") }
    var path by remember(initial) { mutableStateOf("/") }
    var expiresDays by remember(initial) { mutableStateOf("30") }
    var secure by remember(initial) { mutableStateOf(true) }
    var sameSiteIdx by remember(initial) { mutableIntStateOf(1) } // Lax
    val sameSiteOptions = listOf("None", "Lax", "Strict")

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            if (initial == null) "New cookie" else "Edit ${initial.name}",
            color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold
        )
        CookieField(name, { name = it }, "Name")
        CookieField(value, { value = it }, "Value")
        CookieField(domain, { domain = it }, "Domain (blank = host only)")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { CookieField(path, { path = it }, "Path") }
            Box(Modifier.weight(1f)) { CookieField(expiresDays, { expiresDays = it.filter(Char::isDigit) }, "Expires (days, blank = session)") }
        }
        Row(
            Modifier.fillMaxWidth().clickableHaptic { secure = !secure }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Secure (HTTPS only)", color = TextPrimary, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
            GlassToggle(secure)
        }
        Text("SameSite", color = TextSecondary, fontSize = 12.5.sp)
        GlassSegmented(sameSiteOptions, sameSiteIdx, { sameSiteIdx = it }, Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassPillButton("Cancel", onClick = onCancel, modifier = Modifier.weight(1f))
            GlassPillButton("Save cookie", accent = true, modifier = Modifier.weight(1f), onClick = {
                val err = CookieEditorEngine.save(
                    host = host,
                    name = name,
                    value = value,
                    domain = domain,
                    path = path,
                    expiresDays = expiresDays.toIntOrNull(),
                    secure = secure,
                    sameSite = sameSiteOptions[sameSiteIdx]
                )
                if (err != null) onError(err) else onSaved(name.trim())
            })
        }
    }
}

@Composable
private fun CookieField(value: String, onChange: (String) -> Unit, placeholder: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(13.dp))
            .background(TextPrimary.copy(alpha = 0.07f), RoundedCornerShape(13.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(color = TextPrimary, fontSize = 14.sp),
            cursorBrush = SolidColor(LocalGlassStyle.current.accent),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty()) Text(placeholder, color = TextTertiary, fontSize = 14.sp)
                    inner()
                }
            }
        )
    }
}
