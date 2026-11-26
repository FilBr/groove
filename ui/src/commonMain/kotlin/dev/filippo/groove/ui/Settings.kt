package dev.filippo.groove.ui

import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Switch
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import dev.filippo.groove.player.TrackVariant
import dev.filippo.groove.player.VariantDisplay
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
import androidx.compose.ui.text.style.TextOverflow
import dev.filippo.groove.cast.CastTarget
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
            Kicker("Groove")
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

enum class SettingsSection(val title: String) {
    Server("Server"), HomeNetwork("Home network"), Speakers("Speakers"), Playback("Playback"),
    Storage("Storage"), Devices("Devices"), SoulSync("SoulSync"),
}

/** Settings menu: one row per section, each opening its own page. */
@Composable
fun SettingsScreen() {
    val app = LocalApp.current
    val core = app.core
    val creds by core.credentials.collectAsState()
    val hub by core.hub.collectAsState()
    val localSaved by core.localServer.collectAsState()
    val usingLocal by core.usingLocal.collectAsState()
    val homeWifi by core.homeWifi.collectAsState()
    val speakers by core.cast.targets.collectAsState()
    val soulSync by core.soulSync.collectAsState()
    val downloads by core.downloads.state.collectAsState()
    val pad = LocalPagePadding.current
    fun summary(section: SettingsSection): String = when (section) {
        SettingsSection.Server -> creds?.let { "${it.username} · ${it.serverUrl.substringAfter("://")}" } ?: "Not signed in"
        SettingsSection.HomeNetwork -> when {
            localSaved.isBlank() && core.cast.homeAssistant.localUrl.isBlank() -> "No local addresses"
            usingLocal -> "Using the local address"
            else -> "Using the public address"
        } + if (homeWifi.isNotEmpty()) " · ${homeWifi.joinToString(", ")}" else ""
        SettingsSection.Speakers -> if (speakers.isEmpty() && !core.cast.homeAssistant.configured) "None found" else plural(speakers.size, "speaker")
        SettingsSection.Playback -> core.skippedVariants.size.let { if (it == 0) "Nothing skipped" else "Skipping ${plural(it, "kind")} of version" }
        SettingsSection.Storage -> listOfNotNull(
            downloads.collections.size.takeIf { it > 0 }?.let { "${plural(it, "download")} · ${formatBytes(downloads.bytes)}" },
            downloads.cacheBytes.takeIf { it > 0 }?.let { "${formatBytes(it)} cached" },
        ).joinToString(" · ").ifEmpty { "No downloads" }
        SettingsSection.Devices -> hub.deviceName
        SettingsSection.SoulSync -> if (soulSync != null) "Connected" else "Not set up"
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item { PageHeader("Preferences", "Settings", Modifier.padding(horizontal = Metrics.page).padding(top = 24.dp)) }
        item {
            Column(Modifier.padding(horizontal = Metrics.page).fillMaxWidth().glassCard(radius = 22.dp).padding(vertical = 6.dp)) {
                SettingsSection.entries.forEach { section ->
                    Row(
                        Modifier.fillMaxWidth().tap { app.navigate(Screen.SettingsPage(section)) }.padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(section.title, style = display(19.sp, FontWeight.Black))
                            Text(summary(section), Modifier.padding(top = 2.dp), style = body(13.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(22.dp), tint = Ink.secondary)
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsPageScreen(section: SettingsSection) {
    val pad = LocalPagePadding.current
    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item { PageHeader("Settings", section.title, Modifier.padding(horizontal = Metrics.page).padding(top = 24.dp)) }
        val cards: List<@Composable () -> Unit> = when (section) {
            SettingsSection.Server -> listOf({ ServerCard() })
            SettingsSection.HomeNetwork -> listOf({ HomeWifiCard() }, { NavidromeLocalCard() }, { HomeAssistantLocalCard() })
            SettingsSection.Speakers -> listOf({ HomeAssistantCard() }, { SpeakersFoundCard() })
            SettingsSection.Playback -> listOf({ PlaybackCard() }, { VariantDisplayCard() })
            SettingsSection.Storage -> listOf({ DownloadsCard() }, { StorageCard() })
            SettingsSection.Devices -> listOf({ DevicesCard() })
            SettingsSection.SoulSync -> listOf({ SoulSyncCard() })
        }
        cards.forEach { card -> item { Box(Modifier.padding(horizontal = Metrics.page)) { card() } } }
    }
}

@Composable
private fun ServerCard() {
    val app = LocalApp.current
    val creds by app.core.credentials.collectAsState()
    SettingsCard("Account", creds?.username ?: "Not signed in", creds?.serverUrl) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlineButton("Refresh library", Icons.Default.Refresh) { app.refresh() }
            OutlineButton("Sign out", Icons.AutoMirrored.Filled.Logout) { app.logout() }
        }
    }
}

@Composable
private fun HomeWifiCard() {
    val app = LocalApp.current
    val core = app.core
    val homeWifi by core.homeWifi.collectAsState()
    val wifiName by core.wifiName.collectAsState()
    SettingsCard("Home Wi-Fi", "Where you're home", "The local addresses below are used only on these networks, the public ones everywhere else. Leave empty to use them wherever they answer.") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            homeWifi.forEach { name -> FilterChip("$name  ✕", true) { core.saveHomeWifi(homeWifi - name) } }
            val current = wifiName
            when {
                !current.isNullOrEmpty() && current !in homeWifi -> FilterChip("+ Add \"$current\"", false) { core.saveHomeWifi(homeWifi + current) }
                current == null && app.requestWifiName != null -> FilterChip("+ Add current Wi-Fi", false) { app.requestWifiName?.invoke() }
            }
        }
        when {
            wifiName == null -> Text("Allow Location access so the Wi-Fi name can be read; until then local addresses are used wherever they answer.", style = body(12.sp, color = Ink.secondary))
            wifiName == "" -> StatusLine(false, "Not on Wi-Fi")
            else -> StatusLine(wifiName in homeWifi || homeWifi.isEmpty(), "On \"$wifiName\"" + if (wifiName in homeWifi) " · home" else "")
        }
    }
}

@Composable
private fun NavidromeLocalCard() {
    val core = LocalApp.current.core
    val saved by core.localServer.collectAsState()
    val usingLocal by core.usingLocal.collectAsState()
    val field = remember(saved) { TextFieldState(saved) }
    var status by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    SettingsCard("Navidrome", "Local address", "Streams straight from the server at home instead of through the public address.") {
        GlassField("Local address", field, placeholder = "http://192.168.1.10:4533", keyboard = KeyboardType.Uri)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AccentButton("Save", Icons.Default.Check, enabled = field.text.toString().trim() != saved) { core.saveLocalServer(field.text.toString()); status = null }
            OutlineButton("Test", null, enabled = field.text.isNotBlank()) {
                status = "Testing…"
                scope.launch { status = core.testLocalServer(field.text.toString()) }
            }
            if (saved.isNotBlank()) OutlineButton("Remove", null) { core.saveLocalServer(""); status = "Local address removed" }
        }
        if (saved.isNotBlank()) StatusLine(true, if (usingLocal) "Now: local address" else "Now: public address")
        status?.let { Text(it, style = body(13.sp, color = Ink.secondary)) }
    }
}

@Composable
private fun HomeAssistantLocalCard() {
    val app = LocalApp.current
    val core = app.core
    val usingLocal by core.cast.haUsingLocal.collectAsState()
    var saved by remember { mutableStateOf(core.cast.homeAssistant.localUrl) }
    val configured = remember { core.cast.homeAssistant.configured }
    val field = remember(saved) { TextFieldState(saved) }
    var status by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    SettingsCard("Home Assistant", "Local address", "Controls Music Assistant speakers through Home Assistant on your network instead of its public address.") {
        if (!configured) {
            Text("Set up Home Assistant under Speakers first.", style = body(13.sp, color = Ink.secondary))
            OutlineButton("Open Speakers", null) { app.navigate(Screen.SettingsPage(SettingsSection.Speakers)) }
            return@SettingsCard
        }
        GlassField("Local address", field, placeholder = "http://192.168.0.40:8123", keyboard = KeyboardType.Uri)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AccentButton("Save", Icons.Default.Check, enabled = field.text.toString().trim() != saved) {
                core.cast.saveHomeAssistantLocal(field.text.toString()); saved = core.cast.homeAssistant.localUrl; status = null
            }
            OutlineButton("Test", null, enabled = field.text.isNotBlank()) {
                status = "Testing…"
                scope.launch { status = core.cast.testHomeAssistantLocal(field.text.toString()) }
            }
            if (saved.isNotBlank()) OutlineButton("Remove", null) { core.cast.saveHomeAssistantLocal(""); saved = ""; status = "Local address removed" }
        }
        if (saved.isNotBlank()) StatusLine(true, if (usingLocal) "Now: local address" else "Now: public address")
        status?.let { Text(it, style = body(13.sp, color = Ink.secondary)) }
    }
}

@Composable
private fun HomeAssistantCard() {
    val core = LocalApp.current.core
    val ha = remember { core.cast.homeAssistant }
    val url = rememberTextFieldState(ha.url)
    val token = rememberTextFieldState(ha.token)
    var status by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(ha.configured) }
    val scope = rememberCoroutineScope()
    SettingsCard("Music Assistant", "Home Assistant", "Optional. At home, speakers that support DLNA are played directly from Navidrome's local address. Music Assistant speakers can also be played through Home Assistant, which also works away from home. Create a long-lived token in Home Assistant under your profile → Security. Its local address is under Home network.") {
        GlassField("Public address", url, placeholder = "https://home.example.com", keyboard = KeyboardType.Uri)
        GlassField("Token", token, secret = true)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AccentButton("Test & save", Icons.Default.Check, enabled = url.text.isNotBlank() && token.text.isNotBlank()) {
                status = "Testing…"
                scope.launch {
                    status = core.cast.testHomeAssistant(url.text.toString().trim(), token.text.toString().trim())
                    core.cast.saveHomeAssistant(url.text.toString().trim(), token.text.toString().trim())
                    saved = true
                }
            }
            if (saved) OutlineButton("Remove", null) {
                core.cast.saveHomeAssistant("", "")
                url.clearText()
                token.clearText()
                saved = false
                status = "Home Assistant removed"
            }
        }
        status?.let { Text(it, style = body(13.sp, color = Ink.secondary)) }
    }
}

@Composable
private fun SpeakersFoundCard() {
    val core = LocalApp.current.core
    val speakers by core.cast.allTargets.collectAsState()
    val hidden by core.cast.hidden.collectAsState()
    val searching by core.cast.searching.collectAsState()
    SettingsCard("Found", "Speakers", if (speakers.isEmpty()) null else "Untick a speaker to leave it out of Play On.") {
        if (speakers.isEmpty()) StatusLine(false, if (searching) "Looking for speakers…" else "No speakers found")
        speakers.forEach { t ->
            StatusLine(t.id !in hidden, "${t.name} · ${t.detail}")
        }
        if (speakers.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            speakers.forEach { t -> FilterChip(t.name, t.id !in hidden) { core.cast.setHidden(t, t.id !in hidden) } }
        }
        OutlineButton(if (searching) "Looking…" else "Look again", Icons.Default.Refresh, enabled = !searching) { core.cast.refresh() }
    }
}

@Composable
private fun PlaybackCard() {
    val core = LocalApp.current.core
    val app = LocalApp.current
    var skipped by remember { mutableStateOf(core.skippedVariants) }
    SettingsCard("Shuffle & autoplay", "Skip versions", "Leave these versions out when shuffling and when autoplay picks similar songs. Recognised from the title, e.g. \"(Live)\".") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TrackVariant.entries.forEach { v ->
                FilterChip(v.label, v in skipped) {
                    core.setVariantSkipped(v, v !in skipped)
                    skipped = core.skippedVariants
                    app.variantRevision++
                }
            }
        }
    }
}

@Composable
private fun VariantDisplayCard() {
    val app = LocalApp.current
    val core = app.core
    var display by remember { mutableStateOf(core.variantDisplay) }
    SettingsCard("Albums & artists", "On album pages", "How album pages and an artist's popular songs show the versions above. Albums made only of them, like live albums, always show everything.") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            VariantDisplay.entries.forEach { d ->
                FilterChip(d.label, d == display) {
                    core.variantDisplay = d
                    display = d
                    app.variantRevision++
                }
            }
        }
    }
}

@Composable
private fun SettingSwitch(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = body(15.sp, FontWeight.Medium))
            Text(detail, style = body(12.sp, color = Ink.secondary))
        }
        Switch(
            checked, onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Color.White, checkedThumbColor = Color.Black, uncheckedTrackColor = Ink.fill, uncheckedBorderColor = Ink.stroke, uncheckedThumbColor = Ink.secondary),
        )
    }
}

@Composable
private fun DownloadsCard() {
    val core = LocalApp.current.core
    val downloads = core.downloads
    val state by downloads.state.collectAsState()
    val wifiOnly by core.downloadsWifiOnly.collectAsState()
    val metered by core.networkMetered.collectAsState()
    val offlineOnly by core.offlineOnly.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    SettingsCard("Storage", "Downloads", "Albums and playlists you download play from this device, with or without a connection.") {
        StatusLine(state.collections.isNotEmpty(), if (state.collections.isEmpty()) "Nothing downloaded" else "${plural(state.collections.size, "album or playlist", "albums and playlists")} · ${formatBytes(state.bytes)}")
        if (state.waitingForWifi && state.progress.values.any { !it.paused }) StatusLine(false, "Waiting for Wi-Fi")
        if (metered != null) SettingSwitch("Download on Wi-Fi only", "Holds downloads on mobile data and metered hotspots.", wifiOnly) { core.setDownloadsWifiOnly(it) }
        SettingSwitch("Offline mode", "Plays only what's downloaded and makes no requests to your server.", offlineOnly) { core.setOfflineOnly(it) }
        val unfinished = state.progress.values
        if (unfinished.any { !it.paused }) OutlineButton("Pause all", Icons.Default.Pause) { downloads.pauseAll() }
        else if (unfinished.any { it.paused }) OutlineButton("Resume all", Icons.Default.PlayArrow) { downloads.resumeAll() }
        OutlineButton("Remove all downloads", Icons.Default.Delete, enabled = state.collections.isNotEmpty()) { confirm = true }
    }
    if (confirm) ConfirmDialog("Remove all downloads?", "They'll stream again while online.", "Remove all", onDismiss = { confirm = false }) { downloads.removeAll() }
}

@Composable
private fun StorageCard() {
    val core = LocalApp.current.core
    val state by core.downloads.state.collectAsState()
    val limit by core.songCacheLimit.collectAsState()
    SettingsCard("Storage", "Song cache", "Songs you play, and the next ones up, are kept on the device so replays don't use data and still play offline. The least recently played go first when it's full.") {
        StatusLine(state.cached.isNotEmpty(), if (limit == 0L) "Off" else "${plural(state.cached.size, "song")} · ${formatBytes(state.cacheBytes)} of ${formatBytes(limit)}")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CACHE_SIZES.forEach { size -> FilterChip(if (size == 0L) "Off" else "${size / GB} GB", limit == size) { core.setSongCacheLimit(size) } }
        }
        OutlineButton("Clear cache", Icons.Default.Delete, enabled = state.cached.isNotEmpty()) { core.downloads.clearCache() }
    }
}

@Composable
private fun DevicesCard() {
    val core = LocalApp.current.core
    val hub by core.hub.collectAsState()
    val continuity by core.continuity.collectAsState()
    val name = remember(hub) { TextFieldState(hub.deviceName) }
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

@Composable
private fun SoulSyncCard() {
    val app = LocalApp.current
    val core = app.core
    val ss = remember { core.soulSyncSettings }
    val url = remember { TextFieldState(ss.url) }
    val key = remember { TextFieldState(ss.apiKey) }
    var status by remember { mutableStateOf<String?>(null) }
    val soulSync by core.soulSync.collectAsState()
    val scope = rememberCoroutineScope()
    SettingsCard("SoulSync", "Find missing music", "Shows releases you don't own yet and lets you request them.") {
        GlassField("SoulSync URL", url, placeholder = "https://soulsync.example.com", keyboard = KeyboardType.Uri)
        GlassField("API key", key, secret = true)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AccentButton("Test & save", Icons.Default.Check, enabled = url.text.isNotBlank() && key.text.isNotBlank()) {
                status = "Testing…"
                scope.launch {
                    status = runCatching {
                        val version = core.testSoulSync(url.text.toString().trim(), key.text.toString().trim())
                        core.saveSoulSync(url.text.toString().trim(), key.text.toString().trim())
                        if (version.isEmpty()) "Connected" else "Connected · SoulSync $version"
                    }.getOrElse { it.message ?: "Failed" }
                }
            }
            if (soulSync != null) OutlineButton("Remove", null) {
                core.saveSoulSync("", "")
                url.clearText()
                key.clearText()
                status = "SoulSync removed"
            }
        }
        status?.let { Text(it, style = body(13.sp, color = Ink.secondary)) }
        if (soulSync != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Show missing music on pages", Modifier.weight(1f), style = body(14.sp, FontWeight.Medium))
            FilterChip(if (app.showMissing) "On" else "Off", app.showMissing) { app.updateShowMissing(!app.showMissing) }
        }
    }
}

private const val GB = 1024L * 1024 * 1024
private val CACHE_SIZES = listOf(0L, 1 * GB, 2 * GB, 5 * GB, 10 * GB, 20 * GB)

private fun formatBytes(bytes: Long): String = when {
    bytes >= GB -> "${(bytes * 10 / GB) / 10.0} GB"
    else -> "${bytes / (1024 * 1024)} MB"
}
