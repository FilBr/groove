package dev.filippo.groove.ui

import dev.filippo.groove.subsonic.Credentials
import dev.filippo.groove.subsonic.redact
import androidx.compose.foundation.horizontalScroll
import kotlin.math.roundToInt
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Slider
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
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.outlined.Info
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Add
import androidx.compose.runtime.key
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Switch
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import dev.filippo.groove.cast.LeavingHome
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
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
            var fromDevice by remember { mutableStateOf(false) }
            Kicker("Groove")
            Text(if (fromDevice) "Set up with\na code" else "Connect to\nNavidrome", style = display(40.sp, FontWeight.Black))
            TitleRule()
            Row(Modifier.fillMaxWidth().glassCard(radius = 50.dp).padding(4.dp)) {
                listOf("Sign in" to false, "Use a setup code" to true).forEach { (label, value) ->
                    val on = fromDevice == value
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(50)).background(if (on) Color.White else Color.Transparent)
                            .tap { fromDevice = value }.padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(label, style = body(14.sp, FontWeight.SemiBold, if (on) Color.Black else Ink.secondary)) }
                }
            }
            if (fromDevice) Column(Modifier.glassCard(radius = 22.dp).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("On a device that's already set up, open Settings → Sync between devices → Add a device, then enter the code it shows. Both need to be on the same network.", style = body(13.sp, color = Ink.secondary))
                JoinWithCode(cancel = false) { fromDevice = false }
            } else Column(Modifier.glassCard(radius = 22.dp).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                GlassField("Server", server, placeholder = "https://music.example.com", keyboard = KeyboardType.Uri)
                GlassField("Username", user, contentType = ContentType.Username)
                GlassField("Password or API key", password, secret = true, contentType = ContentType.Password)
                Text("A Navidrome API key (Navidrome → Players → this device) is safer than your password; with one, the username can stay empty.", style = body(12.sp, color = Ink.secondary))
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
            if (!fromDevice) error?.let { Text(it, style = body(13.sp, color = Color(0xFFFF8A80))) }
            if (!fromDevice) AccentButton(
                if (busy) "Connecting…" else "Connect", null, Modifier.fillMaxWidth(),
                enabled = !busy && server.text.isNotBlank() && (user.text.isNotBlank() || password.text.trim().startsWith(Credentials.API_KEY_PREFIX)),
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
internal fun SettingsCard(title: String, subtitle: String?, info: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().glassCard(radius = 22.dp).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = display(20.sp, FontWeight.Black))
                if (info != null) Icon(
                    Icons.Outlined.Info, "Where to get the keys",
                    Modifier.clip(CircleShape).tap(onClick = info).padding(4.dp).size(22.dp), tint = Ink.secondary,
                )
            }
            if (subtitle != null) Text(subtitle, Modifier.padding(top = 4.dp), style = body(13.sp, color = Ink.secondary))
        }
        content()
    }
}

@Composable
internal fun StatusLine(ok: Boolean, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (ok) Color(0xFF6EE7A0) else Color(0xFFFF8A80)))
        Text(text, style = body(13.sp, FontWeight.Medium, Ink.secondary))
    }
}

enum class SettingsSection(val title: String, val group: String?, val icon: ImageVector) {
    Account("Account & server", null, Icons.Default.Person),
    Playback("Playback", "Listening", Icons.Default.PlayCircle),
    Storage("Downloads & storage", "Listening", Icons.Default.Download),
    Appearance("Appearance", "Look & feel", Icons.Default.Palette),
    NowPlaying("Now Playing", "Look & feel", Icons.Default.GraphicEq),
    Layout("Layout", "Look & feel", Icons.Default.Dashboard),
    Speakers("Speakers", "Connections", Icons.Default.Speaker),
    Devices("Groove Connect", "Connections", Icons.Default.Devices),
    Integrations("Integrations", "Connections", Icons.Default.Extension),
    Sync("Sync between devices", "Connections", Icons.Default.Sync),
}

/** Settings menu: the account on top, then the other sections in groups, each opening its own page. */
@Composable
fun SettingsScreen() {
    val app = LocalApp.current
    val core = app.core
    val prefs = app.prefs
    val creds by core.credentials.collectAsState()
    val hub by core.hub.collectAsState()
    val usingLocal by core.usingLocal.collectAsState()
    val localSaved by core.localServer.collectAsState()
    val speakers by core.cast.targets.collectAsState()
    val soulSync by core.soulSync.collectAsState()
    val downloads by core.downloads.state.collectAsState()
    val sync by core.sync.state.collectAsState()
    val pad = LocalPagePadding.current
    fun summary(section: SettingsSection): String = when (section) {
        SettingsSection.Account -> ""
        SettingsSection.Playback -> listOf(
            if (core.autoplay) "Autoplay on" else "Autoplay off",
            if (prefs.swipeLeft == SwipeChoice.None) "No swipe" else "Swipe left: ${prefs.swipeLeft.label.lowercase()}",
        ).joinToString(" · ")
        SettingsSection.Storage -> listOfNotNull(
            downloads.collections.size.takeIf { it > 0 }?.let { "${plural(it, "download")} · ${formatBytes(downloads.bytes)}" },
            downloads.cacheBytes.takeIf { it > 0 }?.let { "${formatBytes(it)} cached" },
        ).joinToString(" · ").ifEmpty { "No downloads" }
        SettingsSection.Appearance -> listOf(
            prefs.accent.let { if (it == AccentChoice.Art) "Colours from album art" else "${it.label} accent" },
            if (prefs.serif) "serif headings" else "system headings",
        ).joinToString(" · ")
        SettingsSection.NowPlaying -> listOfNotNull(
            if (app.waveform == null) null else if (app.waveformSeekBar) "Waveform" else "Plain seek bar",
            if (prefs.lyricsPreview) "lyrics preview" else "no lyrics preview",
            prefs.background.label.lowercase(),
        ).joinToString(" · ").replaceFirstChar { it.uppercase() }
        SettingsSection.Layout -> "${plural(app.tabs.size, "tab")} · ${plural(prefs.homeSections.size, "Home section")}"
        SettingsSection.Speakers -> if (speakers.isEmpty()) "None found" else plural(speakers.size, "speaker")
        SettingsSection.Devices -> "This device: ${hub.deviceName}"
        SettingsSection.Integrations -> listOfNotNull(
            "SoulSync".takeIf { soulSync != null },
            "Home Assistant".takeIf { core.cast.homeAssistant.configured },
            "Spotify".takeIf { core.spotifyConfigured },
            "YouTube".takeIf { core.youTubeConfigured },
        ).let { if (it.isEmpty()) "SoulSync, Home Assistant, Spotify, YouTube" else it.joinToString(" · ") + " connected" }
        SettingsSection.Sync -> if (sync.paired) "With " + sync.peers.joinToString(", ") { it.name }.ifEmpty { "your other devices" } else "Off"
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { PageHeader("Preferences", "Settings", Modifier.padding(horizontal = Metrics.page).padding(top = 24.dp, bottom = 8.dp)) }
        item {
            Row(
                Modifier.padding(horizontal = Metrics.page).fillMaxWidth().glassCard(radius = 22.dp)
                    .tap { app.navigate(Screen.SettingsPage(SettingsSection.Account)) }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(Modifier.size(48.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
                    Text(creds?.username?.take(1)?.uppercase() ?: "?", style = display(22.sp, FontWeight.Black), color = Color.Black)
                }
                Column(Modifier.weight(1f)) {
                    Text(creds?.username ?: "Not signed in", style = display(20.sp, FontWeight.Black), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(creds?.serverUrl?.substringAfter("://").orEmpty(), style = body(13.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (creds != null) Box(Modifier.padding(top = 6.dp)) {
                        StatusLine(true, if (localSaved.isNotBlank() && usingLocal) "Connected at home" else "Connected through the public address")
                    }
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(22.dp), tint = Ink.secondary)
            }
        }
        SettingsSection.entries.filter { it.group != null }.groupBy { it.group!! }.forEach { (group, sections) ->
            item(key = group) {
                Column(Modifier.padding(horizontal = Metrics.page).padding(top = 14.dp)) {
                    Kicker(group, Modifier.padding(start = 6.dp, bottom = 8.dp))
                    Column(Modifier.fillMaxWidth().glassCard(radius = 22.dp).padding(vertical = 4.dp)) {
                        sections.forEachIndexed { i, section ->
                            if (i > 0) Box(Modifier.fillMaxWidth().padding(start = 64.dp).height(1.dp).background(Ink.hairline))
                            SettingsRow(section, summary(section)) { app.navigate(Screen.SettingsPage(section)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsRow(section: SettingsSection, summary: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().tap(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Ink.fill), contentAlignment = Alignment.Center) {
            Icon(section.icon, null, Modifier.size(20.dp), tint = Color.White)
        }
        Column(Modifier.weight(1f)) {
            Text(section.title, style = body(16.sp, FontWeight.SemiBold))
            Text(summary, Modifier.padding(top = 1.dp), style = body(13.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(22.dp), tint = Ink.secondary)
    }
}

@Composable
fun SettingsPageScreen(section: SettingsSection) {
    val pad = LocalPagePadding.current
    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item { PageHeader(section.group ?: "Settings", section.title, Modifier.padding(horizontal = Metrics.page).padding(top = 24.dp)) }
        val cards: List<@Composable () -> Unit> = when (section) {
            SettingsSection.Account -> listOf({ ServerCard() }, { HomeWifiCard() })
            SettingsSection.Playback -> listOf({ PlaybackPrefsCard() }, { SwipeCard() }, { VersionsCard() })
            SettingsSection.Storage -> listOf({ DownloadsCard() }, { StorageCard() })
            SettingsSection.Appearance -> listOf({ AccentCard() }, { TextCard() })
            SettingsSection.NowPlaying -> listOf({ NowPlayingCard() })
            SettingsSection.Layout -> listOf({ TabsCard() }, { HomeSectionsCard() }, { LibraryDefaultsCard() })
            SettingsSection.Speakers -> listOf({ SpeakersFoundCard() }, { LeavingHomeCard() })
            SettingsSection.Devices -> listOf({ DevicesCard() })
            SettingsSection.Integrations -> listOf({ SoulSyncCard() }, { HomeAssistantCard() }, { SpotifyCard() }, { YouTubeCard() })
            SettingsSection.Sync -> listOf({ SyncCard() })
        }
        // Rebuilt when another device changes a synced setting, so fields show the new values.
        cards.forEach { card -> item { val rev by LocalApp.current.core.syncRevision.collectAsState(); key(rev) { Box(Modifier.padding(horizontal = Metrics.page)) { card() } } } }
    }
}

@Composable
private fun ServerCard() {
    val app = LocalApp.current
    val core = app.core
    val creds by core.credentials.collectAsState()
    val usingLocal by core.usingLocal.collectAsState()
    SettingsCard(creds?.let { "Signed in as ${it.username}" } ?: "Not signed in", creds?.serverUrl) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlineButton("Refresh library", Icons.Default.Refresh) { app.refresh() }
            OutlineButton("Sign out", Icons.AutoMirrored.Filled.Logout) { app.logout() }
        }
        ApiKeyRow(creds?.usesApiKey == true)
        LocalAddress(
            "Streams straight from Navidrome at home instead of through the public address.", "http://192.168.1.10:4533", usingLocal,
            { core.localServer.value }, { core.saveLocalServer(it) }, { core.testLocalServer(it) },
        )
    }
}

/** Signed in with an API key, or a field to switch to one. */
@Composable
private fun ApiKeyRow(usesKey: Boolean) {
    val core = LocalApp.current.core
    val scope = rememberCoroutineScope()
    val field = rememberTextFieldState()
    var status by remember { mutableStateOf<String?>(null) }
    if (usesKey) {
        StatusLine(true, "Signed in with an API key")
        return
    }
    GlassField("API key", field, placeholder = Credentials.API_KEY_PREFIX + "…", secret = true)
    Text("Signed in with a password token. A Navidrome API key (Navidrome → Players → this device) can be revoked on its own and has nothing to do with your password.", style = body(12.sp, color = Ink.secondary))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlineButton("Use key", Icons.Default.Check, enabled = field.text.isNotBlank() && status != "Checking…") {
            status = "Checking…"
            scope.launch { status = runCatching { core.useApiKey(field.text.toString()); null }.getOrElse { it.message ?: "Failed" } }
        }
    }
    status?.let { StatusLine(false, it) }
}

@Composable
private fun HomeWifiCard() {
    val app = LocalApp.current
    val core = app.core
    val homeWifi by core.homeWifi.collectAsState()
    val wifiName by core.wifiName.collectAsState()
    SettingsCard("Home Wi-Fi", "Local addresses (Navidrome above, Home Assistant and SoulSync under Integrations) are used only on these networks, public ones everywhere else. Leave empty to use them wherever they answer.") {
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

/** A service's local address inside its card: field, Save / Test / Remove, and which address is in use now. */
@Composable
private fun LocalAddress(note: String, placeholder: String, usingLocal: Boolean, read: () -> String, save: (String) -> Unit, test: suspend (String) -> String) {
    var saved by remember { mutableStateOf(read()) }
    val field = remember(saved) { TextFieldState(saved) }
    var status by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    GlassField("Local address", field, placeholder = placeholder, keyboard = KeyboardType.Uri)
    Text(note, style = body(12.sp, color = Ink.secondary))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlineButton("Save", Icons.Default.Check, enabled = field.text.toString().trim() != saved) { save(field.text.toString()); saved = read(); status = null }
        OutlineButton("Test", null, enabled = field.text.isNotBlank()) {
            status = "Testing…"
            scope.launch { status = runCatching { test(field.text.toString()) }.getOrElse { it.message ?: "Failed" } }
        }
        if (saved.isNotBlank()) OutlineButton("Remove", null) { save(""); saved = ""; status = "Local address removed" }
    }
    if (saved.isNotBlank()) StatusLine(true, if (usingLocal) "Now: local address" else "Now: public address")
    status?.let { Text(it, style = body(13.sp, color = Ink.secondary)) }
}

@Composable
private fun HomeAssistantCard() {
    val core = LocalApp.current.core
    val ha = remember { core.cast.homeAssistant }
    val url = rememberTextFieldState(ha.url)
    val token = rememberTextFieldState(ha.token)
    var status by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(ha.configured) }
    val usingLocal by core.cast.haUsingLocal.collectAsState()
    val scope = rememberCoroutineScope()
    SettingsCard("Home Assistant", "Plays Music Assistant speakers, also away from home. DLNA speakers at home work without it. Create a long-lived token under your Home Assistant profile → Security.") {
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
        if (saved) LocalAddress(
            "Used instead of the public address on your home Wi-Fi when it answers.", "http://192.168.1.20:8123", usingLocal,
            { core.cast.homeAssistant.localUrl }, { core.cast.saveHomeAssistantLocal(it) }, { core.cast.testHomeAssistantLocal(it) },
        )
    }
}

/** Steps for creating a service's keys, with a button to its developer console. */
@Composable
private fun KeyHelp(title: String, steps: String, link: String, url: String, onDismiss: () -> Unit) {
    val uri = LocalUriHandler.current
    ChoiceDialog(
        title, steps, onDismiss,
        Choice("Close", null) {},
        Choice(link, Icons.AutoMirrored.Filled.OpenInNew, primary = true) { runCatching { uri.openUri(url) } },
    )
}

@Composable
private fun SpotifyCard() {
    val core = LocalApp.current.core
    val id = remember { TextFieldState(core.spotifyClientId) }
    val secret = remember { TextFieldState(core.spotifyClientSecret) }
    var saved by remember { mutableStateOf(core.spotifyConfigured) }
    var status by remember { mutableStateOf(if (core.spotifyConfigured) "Connected" else null) }
    var help by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    SettingsCard("Spotify", "Share and open songs and albums as their own Spotify page instead of a Spotify search.", info = { help = true }) {
        GlassField("Client ID", id)
        GlassField("Client secret", secret, secret = true)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AccentButton("Test & save", Icons.Default.Check, enabled = id.text.isNotBlank() && secret.text.isNotBlank()) {
                status = "Testing…"
                scope.launch {
                    status = runCatching {
                        core.testSpotify(id.text.toString(), secret.text.toString())
                        core.saveSpotify(id.text.toString(), secret.text.toString())
                        saved = true
                        "Connected"
                    }.getOrElse { it.message ?: "Failed" }
                }
            }
            if (saved) OutlineButton("Remove", null) {
                core.saveSpotify("", "")
                id.clearText()
                secret.clearText()
                saved = false
                status = "Spotify removed"
            }
        }
        status?.let { Text(it, style = body(13.sp, color = Ink.secondary)) }
    }
    if (help) KeyHelp("Spotify keys", SPOTIFY_STEPS, "Open dashboard", SPOTIFY_DASHBOARD) { help = false }
}

@Composable
private fun YouTubeCard() {
    val core = LocalApp.current.core
    val key = remember { TextFieldState(core.youTubeApiKey) }
    var saved by remember { mutableStateOf(core.youTubeConfigured) }
    var status by remember { mutableStateOf(if (core.youTubeConfigured) "Connected" else null) }
    var help by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    SettingsCard("YouTube Music", "Share and open songs and albums as their own YouTube Music page instead of a search.", info = { help = true }) {
        GlassField("API key", key, secret = true)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AccentButton("Test & save", Icons.Default.Check, enabled = key.text.isNotBlank()) {
                status = "Testing…"
                scope.launch {
                    status = runCatching {
                        core.testYouTube(key.text.toString())
                        core.saveYouTube(key.text.toString())
                        saved = true
                        "Connected"
                    }.getOrElse { it.message ?: "Failed" }
                }
            }
            if (saved) OutlineButton("Remove", null) {
                core.saveYouTube("")
                key.clearText()
                saved = false
                status = "YouTube removed"
            }
        }
        status?.let { Text(it, style = body(13.sp, color = Ink.secondary)) }
    }
    if (help) KeyHelp("YouTube API key", YOUTUBE_STEPS, "Open Google Cloud", YOUTUBE_CONSOLE) { help = false }
}

@Composable
private fun LeavingHomeCard() {
    val cast = LocalApp.current.core.cast
    var choice by remember { mutableStateOf(cast.leavingHome) }
    SettingsCard("Leaving home", "When this device leaves your home Wi-Fi while playing on a DLNA speaker. Keep playing uses Music Assistant; speakers without it pause either way.") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LeavingHome.entries.forEach { c ->
                FilterChip(c.label, c == choice) {
                    cast.leavingHome = c
                    choice = c
                }
            }
        }
    }
}

@Composable
private fun SpeakersFoundCard() {
    val app = LocalApp.current
    val core = app.core
    val speakers by core.cast.allTargets.collectAsState()
    val hidden by core.cast.hidden.collectAsState()
    val searching by core.cast.searching.collectAsState()
    SettingsCard("Speakers", if (speakers.isEmpty()) null else "Untick a speaker to leave it out of Play On.") {
        if (speakers.isEmpty()) StatusLine(false, if (searching) "Looking for speakers…" else "No speakers found")
        speakers.forEach { t ->
            StatusLine(t.id !in hidden, "${t.name} · ${t.detail}")
        }
        if (speakers.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            speakers.forEach { t -> FilterChip(t.name, t.id !in hidden) { core.cast.setHidden(t, t.id !in hidden) } }
        }
        OutlineButton(if (searching) "Looking…" else "Look again", Icons.Default.Refresh, enabled = !searching) { core.cast.refresh() }
        if (!core.cast.homeAssistant.configured) {
            Text("Music Assistant speakers show up here once Home Assistant is set up.", style = body(12.sp, color = Ink.secondary))
            OutlineButton("Open Integrations", null) { app.navigate(Screen.SettingsPage(SettingsSection.Integrations)) }
        }
    }
}

@Composable
private fun VersionsCard() {
    val app = LocalApp.current
    val core = app.core
    var skipped by remember { mutableStateOf(core.skippedVariants) }
    var display by remember { mutableStateOf(core.variantDisplay) }
    SettingsCard("Versions", "Live recordings, demos, remixes and the like, recognised from the title, e.g. \"(Live)\".") {
        Kicker("Leave out of shuffle and autoplay", Modifier.padding(start = 4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TrackVariant.entries.forEach { v ->
                FilterChip(v.label, v in skipped) {
                    core.setVariantSkipped(v, v !in skipped)
                    skipped = core.skippedVariants
                    app.variantRevision++
                }
            }
        }
        Kicker("On album pages and popular songs", Modifier.padding(start = 4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            VariantDisplay.entries.forEach { d ->
                FilterChip(d.label, d == display) {
                    core.variantDisplay = d
                    display = d
                    app.variantRevision++
                }
            }
        }
        Text("Albums made only of them, like live albums, always show everything.", style = body(12.sp, color = Ink.secondary))
    }
}

@Composable
internal fun SettingSwitch(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = body(15.sp, FontWeight.Medium))
            detail?.let { Text(it, style = body(12.sp, color = Ink.secondary)) }
        }
        Switch(
            checked, onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Color.White, checkedThumbColor = Color.Black, uncheckedTrackColor = Ink.fill, uncheckedBorderColor = Ink.stroke, uncheckedThumbColor = Ink.secondary),
        )
    }
}

/** A slider over a few fixed values; [onPick] runs when the thumb is let go. */
@Composable
internal fun <T> StepSlider(title: String, values: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit) {
    var position by remember(selected) { mutableFloatStateOf(values.indexOf(selected).coerceAtLeast(0).toFloat()) }
    val current = values[position.roundToInt().coerceIn(values.indices)]
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = body(15.sp, FontWeight.Medium))
            Text(label(current), style = body(15.sp, FontWeight.SemiBold))
        }
        Slider(
            position, { position = it },
            valueRange = 0f..values.lastIndex.toFloat(),
            steps = (values.size - 2).coerceAtLeast(0),
            onValueChangeFinished = { if (current != selected) onPick(current) },
            colors = SliderDefaults.colors(
                thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Ink.fill,
                activeTickColor = Color.Black.copy(alpha = 0.4f), inactiveTickColor = Ink.secondary,
            ),
        )
        Row {
            Text(label(values.first()), Modifier.weight(1f), style = body(12.sp, color = Ink.secondary))
            Text(label(values.last()), style = body(12.sp, color = Ink.secondary))
        }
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
    SettingsCard("Downloads", "Albums and playlists you download play from this device, with or without a connection.") {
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
    SettingsCard("Song cache", "Songs you play, and the next ones up, are kept on the device so replays don't use data and still play offline. The least recently played go first when it's full.") {
        StatusLine(state.cached.isNotEmpty(), if (limit == 0L) "Off" else "${plural(state.cached.size, "song")} · ${formatBytes(state.cacheBytes)} of ${formatBytes(limit)}")
        StepSlider("Cache size", CACHE_SIZES, limit, { if (it == 0L) "Off" else "${it / GB} GB" }) { core.setSongCacheLimit(it) }
        OutlineButton("Clear cache", Icons.Default.Delete, enabled = state.cached.isNotEmpty()) { core.downloads.clearCache() }
    }
}

private const val DEVICES_HELP = "Your devices at home (paired under Sync between devices) can hand playback to each other and act as remotes. Signed in elsewhere, they can continue what another one was playing."
private const val AWAY_ON = "Away from home: on, through the Groove sidecar on your server."
private const val AWAY_OFF = "Away from home: remote control needs the Groove sidecar on your server (optional)."

@Composable
private fun DevicesCard() {
    val core = LocalApp.current.core
    val hub by core.hub.collectAsState()
    val continuity by core.continuity.collectAsState()
    val name = remember(hub) { TextFieldState(hub.deviceName) }
    val away by core.sidecarConnected.collectAsState()
    SettingsCard("This device", DEVICES_HELP) {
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
        Text(if (away) AWAY_ON else AWAY_OFF, style = body(13.sp, color = Ink.secondary))
    }
}

@Composable
private fun SyncCard() {
    val core = LocalApp.current.core
    val state by core.sync.state.collectAsState()
    var joining by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    SettingsCard(
        "Shared settings",
        "Keeps the server sign-in, home addresses, integration keys, hidden speakers and version settings the same on all your devices. They swap changes whenever they're on the same network; nothing is stored anywhere else. Appearance and layout stay per device.",
    ) {
        if (state.paired) {
            StatusLine(true, if (state.peers.isEmpty()) "On" else "Synced with " + state.peers.joinToString(", ") { it.name })
            state.peers.forEach { Text("${it.name} · last synced ${ago(it.lastSyncMs)}", style = body(13.sp, color = Ink.secondary)) }
        }
        val code = state.code
        if (code != null) {
            Text(code.chunked(3).joinToString(" "), style = display(40.sp, FontWeight.Black))
            CodeCountdown(state.codeExpiresMs)
            Text("Enter this code on the other device, under Settings → Sync between devices → Join, or with Use a setup code when signing in. It works once, on the same network.", style = body(13.sp, color = Ink.secondary))
        }
        state.message?.let { Text(it, style = body(13.sp, FontWeight.Medium, Ink.secondary)) }
        if (joining) JoinWithCode { joining = false }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (code != null) OutlineButton("Cancel", null) { core.sync.stopPairing() }
            else if (!joining) {
                AccentButton("Add a device", Icons.Default.Add) { core.sync.startPairing() }
                OutlineButton("Join with a code", null) { joining = true }
            }
        }
        if (state.paired && code == null) FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlineButton("Sync now", Icons.Default.Refresh) { core.sync.syncNow() }
            OutlineButton("Stop syncing", null) { confirmLeave = true }
        }
    }
    if (confirmLeave) ChoiceDialog(
        "Stop syncing?", "This device keeps its current settings but stops swapping changes with your other devices.", { confirmLeave = false },
        Choice("Cancel", null) {},
        Choice("Stop syncing", null, primary = true) { core.sync.leave() },
    )
}

@Composable
private fun CodeCountdown(expiresMs: Long) {
    fun left() = ((expiresMs - kotlin.time.Clock.System.now().toEpochMilliseconds()) / 1000).coerceAtLeast(0)
    var seconds by remember(expiresMs) { mutableStateOf(left()) }
    LaunchedEffect(expiresMs) {
        while (seconds > 0) {
            delay(1000 - kotlin.time.Clock.System.now().toEpochMilliseconds() % 1000)
            seconds = left()
        }
    }
    Text("Expires in ${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}", style = body(13.sp, FontWeight.Medium, if (seconds < 30) Color(0xFFFF8A80) else Ink.secondary))
}

/** Code field for joining another device's sync; signs in too when used from the login screen. */
@Composable
internal fun JoinWithCode(cancel: Boolean = true, onDone: () -> Unit) {
    val core = LocalApp.current.core
    val code = rememberTextFieldState()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    GlassField("Code shown on the other device", code, placeholder = "123 456", keyboard = KeyboardType.Number)
    status?.let { Text(it, style = body(13.sp, color = Color(0xFFFF8A80))) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AccentButton(if (busy) "Joining…" else "Join", Icons.Default.Check, enabled = !busy && code.text.count { it.isDigit() } == 6) {
            busy = true
            status = null
            scope.launch {
                try {
                    core.setUpFromDevice(code.text.toString())
                    onDone()
                } catch (e: Exception) {
                    println("GrooveSync join failed: ${redact(e.message)}")
                    e.printStackTrace()
                    status = e.message ?: "Couldn't join (${e::class.simpleName})"
                } finally {
                    busy = false
                }
            }
        }
        if (cancel) OutlineButton("Cancel", null, enabled = !busy) { onDone() }
    }
}

private fun ago(ms: Long): String {
    val minutes = (kotlin.time.Clock.System.now().toEpochMilliseconds() - ms) / 60_000
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 48 * 60 -> "${minutes / 60} h ago"
        else -> "${minutes / (24 * 60)} days ago"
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
    val usingLocal by core.soulSyncUsingLocal.collectAsState()
    val scope = rememberCoroutineScope()
    SettingsCard("SoulSync", "Shows releases you don't own yet and lets you request them.") {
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
        if (soulSync != null) SettingSwitch("Show missing music", "On artist pages, in Discover and on Home.", app.showMissing) { app.updateShowMissing(it) }
        if (soulSync != null) LocalAddress(
            "Used instead of the public address on your home Wi-Fi when it answers.", "http://192.168.1.30:8008", usingLocal,
            { core.soulSyncSettings.localUrl }, { core.saveSoulSyncLocal(it) }, { core.testSoulSyncLocal(it) },
        )
    }
}

private const val SPOTIFY_DASHBOARD = "https://developer.spotify.com/dashboard"
private const val SPOTIFY_STEPS = """1. Open the Spotify developer dashboard and log in. Your account needs Spotify Premium.
2. Create an app with any name and description. Enter http://127.0.0.1:8888/callback as the redirect URI (Groove doesn't use it) and tick Web API.
3. In the app's Settings, copy the Client ID, then View client secret and copy that too."""
private const val YOUTUBE_CONSOLE = "https://console.cloud.google.com/apis/library/youtube.googleapis.com"
private const val YOUTUBE_STEPS = """1. Open Google Cloud, log in, and create a project if you don't have one.
2. Enable the YouTube Data API v3.
3. Go to APIs & Services → Credentials → Create credentials → API key, and copy it. You can restrict the key to the YouTube Data API v3.
The free quota covers about 100 lookups a day; Groove remembers each one until you quit."""

private const val GB = 1024L * 1024 * 1024
private val CACHE_SIZES = listOf(0L, 1 * GB, 2 * GB, 5 * GB, 10 * GB, 20 * GB)

private fun formatBytes(bytes: Long): String = when {
    bytes >= GB -> "${(bytes * 10 / GB) / 10.0} GB"
    else -> "${bytes / (1024 * 1024)} MB"
}
