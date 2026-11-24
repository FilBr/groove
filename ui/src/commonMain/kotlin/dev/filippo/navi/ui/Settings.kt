package dev.filippo.navi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import dev.filippo.navi.player.TrackVariant
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** Labelled glass text field; [contentType] lets password managers autofill it. */
@Composable
fun GlassField(
    label: String,
    state: TextFieldState,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    secret: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
    contentType: ContentType? = null,
) {
    Column(modifier.fillMaxWidth()) {
        Kicker(label, Modifier.padding(start = 4.dp, bottom = 6.dp))
        Box(
            Modifier.fillMaxWidth().heightIn(min = 46.dp).clip(RoundedCornerShape(14.dp))
                .background(Color.Black.copy(alpha = 0.28f)).border(1.dp, Ink.stroke, RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (state.text.isEmpty()) Text(placeholder, style = body(15.sp, color = Ink.tertiary))
            val field = Modifier.fillMaxWidth().then(if (contentType != null) Modifier.semantics { this.contentType = contentType } else Modifier)
            if (secret) {
                BasicSecureTextField(
                    state, field, textStyle = body(15.sp), cursorBrush = SolidColor(Color.White),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
            } else {
                BasicTextField(
                    state, field, textStyle = body(15.sp), cursorBrush = SolidColor(Color.White),
                    lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(minHeightInLines = 2),
                    keyboardOptions = KeyboardOptions(keyboardType = keyboard),
                )
            }
        }
    }
}

@Composable
fun LoginScreen(app: AppState) {
    val saved = remember { app.core.savedServer }
    val server = rememberTextFieldState(saved?.url.orEmpty())
    val user = rememberTextFieldState(saved?.username.orEmpty())
    val password = rememberTextFieldState()
    val headers = rememberTextFieldState(saved?.headers.orEmpty())
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val autofill = LocalAutofillManager.current

    Box(Modifier.fillMaxSize().statusBarsPadding().imePadding().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 440.dp).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Kicker("Navi Player")
            Text("Connect to\nNavidrome", style = display(40.sp, FontWeight.Black))
            TitleRule()
            Column(Modifier.glassCard(radius = 22.dp).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                GlassField("Server", server, placeholder = "https://music.example.com", keyboard = KeyboardType.Uri)
                GlassField("Username", user, contentType = ContentType.Username)
                GlassField("Password", password, secret = true, contentType = ContentType.Password)
                var advanced by remember { mutableStateOf(false) }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).tap { advanced = !advanced }.padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Kicker("Optional", Modifier.weight(1f))
                    Icon(if (advanced) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, if (advanced) "Hide" else "Show", Modifier.size(20.dp), tint = Ink.secondary)
                }
                if (advanced) GlassField("Extra headers", headers, placeholder = "Header-Name: value", singleLine = false)
            }
            error?.let { Text(it, style = body(13.sp, color = Color(0xFFFF8A80))) }
            AccentButton(
                if (busy) "Connecting…" else "Connect", null, Modifier.fillMaxWidth(),
                enabled = !busy && server.text.isNotBlank() && user.text.isNotBlank(),
            ) {
                busy = true
                error = null
                scope.launch {
                    try {
                        val parsed = headers.text.lines().mapNotNull { l ->
                            val i = l.indexOf(':')
                            if (i <= 0) null else l.substring(0, i).trim() to l.substring(i + 1).trim()
                        }.toMap()
                        app.core.login(server.text.toString(), user.text.toString(), password.text.toString(), parsed)
                        autofill?.commit()
                    } catch (e: Exception) {
                        error = e.message ?: "Could not connect"
                    } finally {
                        busy = false
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(kicker: String, title: String, subtitle: String?, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().glassCard(radius = 22.dp).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column {
            Kicker(kicker)
            Text(title, Modifier.padding(top = 4.dp), style = display(22.sp, FontWeight.Black))
            if (subtitle != null) Text(subtitle, Modifier.padding(top = 4.dp), style = body(13.sp, color = Ink.secondary))
        }
        content()
    }
}

@Composable
private fun StatusLine(ok: Boolean, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (ok) Color(0xFF6EE7A0) else Color(0xFFFF8A80)))
        Text(text, style = body(13.sp, FontWeight.Medium, Ink.secondary))
    }
}

@Composable
fun SettingsScreen() {
    val app = LocalApp.current
    val core = app.core
    val creds by core.credentials.collectAsState()
    val hub by core.hub.collectAsState()
    val continuity by core.continuity.collectAsState()
    val name = remember(hub) { TextFieldState(hub.deviceName) }
    val ss = remember { core.soulSyncSettings }
    val ssUrl = remember { TextFieldState(ss.url) }
    val ssKey = remember { TextFieldState(ss.apiKey) }
    var ssStatus by remember { mutableStateOf<String?>(null) }
    var showMissing by remember { mutableStateOf(core.showMissing) }
    var skipped by remember { mutableStateOf(core.skippedVariants) }
    val localSaved by core.localServer.collectAsState()
    val usingLocal by core.usingLocal.collectAsState()
    val local = remember(localSaved) { TextFieldState(localSaved) }
    var localStatus by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val pad = LocalPagePadding.current

    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item { PageHeader("Preferences", "Settings", Modifier.padding(horizontal = Metrics.page).padding(top = 24.dp)) }
        item {
            Box(Modifier.padding(horizontal = Metrics.page)) {
                SettingsCard("Server", creds?.username ?: "Not signed in", creds?.serverUrl) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlineButton("Refresh library", Icons.Default.Refresh) { app.refresh() }
                        OutlineButton("Sign out", Icons.AutoMirrored.Filled.Logout) { app.logout() }
                    }
                }
            }
        }
        item {
            Box(Modifier.padding(horizontal = Metrics.page)) {
                SettingsCard("Home network", "Local address", "Used instead of the public address whenever it answers, e.g. at home on Wi-Fi. Checked again when the network changes.") {
                    GlassField("Local address", local, placeholder = "http://192.168.1.10:4533", keyboard = KeyboardType.Uri)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AccentButton("Save", Icons.Default.Check, enabled = local.text.toString().trim() != localSaved) {
                            core.saveLocalServer(local.text.toString()); localStatus = null
                        }
                        OutlineButton("Test", null, enabled = local.text.isNotBlank()) {
                            localStatus = "Testing…"
                            scope.launch { localStatus = core.testLocalServer(local.text.toString()) }
                        }
                    }
                    if (localSaved.isNotBlank()) StatusLine(true, if (usingLocal) "Connected through the local address" else "Using the public address")
                    localStatus?.let { Text(it, style = body(13.sp, color = Ink.secondary)) }
                }
            }
        }
        item {
            Box(Modifier.padding(horizontal = Metrics.page)) {
                SettingsCard("Playback", "Shuffle & autoplay", "Leave these versions out when shuffling and when autoplay picks similar songs. Recognised from the title, e.g. \"(Live)\".") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TrackVariant.entries.forEach { v ->
                            FilterChip(v.label, v in skipped) {
                                core.setVariantSkipped(v, v !in skipped)
                                skipped = core.skippedVariants
                            }
                        }
                    }
                }
            }
        }
        app.streamCache?.let { cache ->
            item {
                Box(Modifier.padding(horizontal = Metrics.page)) {
                    var used by remember { mutableStateOf(cache.usedBytes()) }
                    SettingsCard("Storage", "Song cache", "Recently played songs are kept on the device (up to ${cache.maxBytes / GB} GB), so replays don't use data and still play offline.") {
                        StatusLine(true, "${formatBytes(used)} used")
                        OutlineButton("Clear cache", Icons.Default.Delete, enabled = used > 0) {
                            scope.launch { cache.clear(); used = cache.usedBytes() }
                        }
                    }
                }
            }
        }
        item {
            Box(Modifier.padding(horizontal = Metrics.page)) {
                SettingsCard("Continuity", "Play on other devices", "Devices signed in to the same server can hand playback to each other and act as remotes.") {
                    GlassField("This device's name", name)
                    AccentButton("Save", Icons.Default.Check, enabled = name.text.isNotBlank() && name.text.toString().trim() != hub.deviceName) {
                        core.saveHub(hub.copy(deviceName = name.text.toString().trim()))
                    }
                    continuity?.let { c ->
                        val connected by c.connected.collectAsState()
                        val error by c.lastError.collectAsState()
                        val devices by c.devices.collectAsState()
                        val others = devices.size - 1
                        StatusLine(connected, if (connected) (if (others == 0) "No other devices online" else "${plural(others, "other device")} online") else "Not connected" + (error?.let { ": $it" } ?: ""))
                    }
                }
            }
        }
        item {
            Box(Modifier.padding(horizontal = Metrics.page)) {
                SettingsCard("SoulSync", "Find missing music", "Shows releases you don't own yet and lets you request them.") {
                    GlassField("SoulSync URL", ssUrl, placeholder = "https://soulsync.example.com", keyboard = KeyboardType.Uri)
                    GlassField("API key", ssKey, secret = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AccentButton("Save", Icons.Default.Check) { core.saveSoulSync(ssUrl.text.toString().trim(), ssKey.text.toString().trim()); ssStatus = "Saved" }
                        OutlineButton("Test", null, enabled = ssUrl.text.isNotBlank()) {
                            ssStatus = "Testing…"
                            scope.launch { ssStatus = runCatching { core.testSoulSync(ssUrl.text.toString().trim(), ssKey.text.toString().trim()) }.getOrElse { it.message ?: "Failed" } }
                        }
                    }
                    ssStatus?.let { Text(it, style = body(13.sp, color = Ink.secondary)) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Show missing music on pages", Modifier.weight(1f), style = body(14.sp, FontWeight.Medium))
                        FilterChip(if (showMissing) "On" else "Off", showMissing) { showMissing = !showMissing; core.showMissing = showMissing }
                    }
                }
            }
        }
    }
}

private const val GB = 1024L * 1024 * 1024

private fun formatBytes(bytes: Long): String = when {
    bytes >= GB -> "${(bytes * 10 / GB) / 10.0} GB"
    else -> "${bytes / (1024 * 1024)} MB"
}
