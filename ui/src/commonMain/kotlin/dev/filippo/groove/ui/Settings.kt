package dev.filippo.groove.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.filippo.groove.GrooveCore
import dev.filippo.groove.cast.LeavingHome
import dev.filippo.groove.subsonic.Credentials
import dev.filippo.groove.subsonic.redact
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Every settings page, in menu order; [group] is its menu heading (null: Account on top, About last). */
enum class SettingsSection(val title: String, val group: String?, val icon: ImageVector) {
    Account("Account", null, Icons.Default.Person),
    Playback("Playback", "Listening", Icons.Default.PlayCircle),
    Storage("Downloads & storage", "Listening", Icons.Default.Download),
    Appearance("Appearance", "Look & feel", Icons.Default.Palette),
    NowPlaying("Now Playing", "Look & feel", Icons.Default.GraphicEq),
    Layout("Layout", "Look & feel", Icons.Default.Dashboard),
    HomeNetwork("Home network", "Connections", Icons.Default.Wifi),
    Speakers("Speakers", "Connections", Icons.Default.Speaker),
    Discover("Discover", "Connections", Icons.Default.Extension),
    Devices("Devices", "Connections", Icons.Default.Devices),
    About("About", null, Icons.Default.Info),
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
    val homeWifi by core.homeWifi.collectAsState()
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
        SettingsSection.HomeNetwork -> listOfNotNull(
            "Local address".takeIf { localSaved.isNotBlank() },
            homeWifi.takeIf { it.isNotEmpty() }?.let { plural(it.size, "home Wi-Fi", "home Wi-Fi networks") },
        ).joinToString(" · ").ifEmpty { "Not set up" }
        SettingsSection.Speakers -> listOfNotNull(
            if (speakers.isEmpty()) "None found" else plural(speakers.size, "speaker"),
            "Home Assistant".takeIf { core.cast.homeAssistant.configured },
        ).joinToString(" · ")
        SettingsSection.Discover -> listOfNotNull(
            "SoulSync".takeIf { soulSync != null },
            "Spotify".takeIf { core.spotifyConfigured },
            "YouTube Music".takeIf { core.youTubeConfigured },
        ).let { if (it.isEmpty()) "SoulSync, Spotify, YouTube Music" else it.joinToString(" · ") + " connected" }
        SettingsSection.Devices -> "This device: ${hub.deviceName}" + if (sync.paired) " · sharing settings" else ""
        SettingsSection.About -> "Version ${app.version}"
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
                    Text(creds?.serverUrl?.let(::host).orEmpty(), style = body(13.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (creds != null) when {
                        app.offline -> StatusLine(Tone.Error, "Can't reach your server", Modifier.padding(top = 6.dp))
                        localSaved.isNotBlank() && usingLocal -> StatusLine(Tone.Ok, "Connected at home", Modifier.padding(top = 6.dp))
                        else -> StatusLine(Tone.Ok, "Connected via public address", Modifier.padding(top = 6.dp))
                    }
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(22.dp), tint = Ink.secondary)
            }
        }
        // Account sits on top; the rest keep the registry's order, untitled ones (About) in their own card.
        SettingsSection.entries.filter { it != SettingsSection.Account }.groupBy { it.group }.forEach { (group, sections) ->
            item(key = group ?: "untitled") {
                Column(Modifier.padding(horizontal = Metrics.page).padding(top = 14.dp)) {
                    if (group != null) Kicker(group, Modifier.padding(start = 6.dp, bottom = 8.dp))
                    Column(Modifier.fillMaxWidth().glassCard(radius = 22.dp).padding(vertical = 4.dp)) {
                        sections.forEachIndexed { i, section ->
                            if (i > 0) Box(Modifier.fillMaxWidth().padding(start = 64.dp).height(1.dp).background(Ink.hairline))
                            SettingsMenuRow(section, summary(section)) { app.navigate(Screen.SettingsPage(section)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsMenuRow(section: SettingsSection, summary: String, onClick: () -> Unit) {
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

/** A settings page: its groups top to bottom, then Reset to defaults where the page has one. */
@Composable
fun SettingsPageScreen(section: SettingsSection) {
    val pad = LocalPagePadding.current
    val groups: List<@Composable () -> Unit> = when (section) {
        SettingsSection.Account -> listOf({ AccountGroup() }, { ApiKeyGroup() }, { LibraryGroup() }, { SignOutGroup() })
        SettingsSection.Playback -> listOf({ PlayingSongsGroup() }, { SwipeGroup() }, { SkippedVersionsGroup() }, { VersionsGroup() }, { PlaybackReset() })
        SettingsSection.Storage -> listOf({ DownloadsGroup() }, { SongCacheGroup() })
        SettingsSection.Appearance -> listOf({ AccentGroup() }, { TextGroup() }, { AppearanceReset() })
        SettingsSection.NowPlaying -> listOf({ PlayerGroup() }, { NowPlayingReset() })
        SettingsSection.Layout -> listOf({ TabsGroup() }, { HomeSectionsGroup() }, { LibraryDefaultsGroup() }, { LayoutReset() })
        SettingsSection.HomeNetwork -> listOf({ LocalServerGroup() }, { HomeWifiGroup() })
        SettingsSection.Speakers -> listOf({ HomeAssistantGroup() }, { SpeakerListGroup() }, { LeavingHomeGroup() })
        SettingsSection.Discover -> listOf({ DiscoverServicesGroup() })
        SettingsSection.Devices -> listOf({ ThisDeviceGroup() }, { ShareSettingsGroup(full = true) })
        SettingsSection.About -> listOf({ AboutGroup() }, { AboutActionsGroup() })
    }
    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(22.dp)) {
        item { PageHeader(section.group ?: "Settings", section.title, Modifier.padding(horizontal = Metrics.page).padding(top = 24.dp)) }
        // Rebuilt when another device changes a synced setting, so fields show the new values.
        groups.forEach { group -> item { val rev by LocalApp.current.core.syncRevision.collectAsState(); key(rev) { Box(Modifier.padding(horizontal = Metrics.page)) { group() } } } }
    }
}

internal fun host(url: String): String = url.substringAfter("://").trimEnd('/')

@Composable
private fun AccountGroup() {
    val creds by LocalApp.current.core.credentials.collectAsState()
    val c = creds ?: return
    SettingsGroup {
        ValueRow("Server", host(c.serverUrl))
        ValueRow("Username", c.username)
        ValueRow("Signed in with", if (c.usesApiKey) "API key" else "Password")
    }
}

/** Signed in with a password: a field to switch to an API key instead. */
@Composable
private fun ApiKeyGroup() {
    val core = LocalApp.current.core
    val creds by core.credentials.collectAsState()
    if (creds?.usesApiKey != false) return
    val scope = rememberCoroutineScope()
    val field = rememberTextFieldState()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    SettingsGroup("Switch to API key", "A Navidrome API key (Navidrome → Players → this device) can be revoked on its own and has nothing to do with your password.") {
        GroupContent {
            GlassField("API key", field, placeholder = Credentials.API_KEY_PREFIX + "…", secret = true)
            error?.let { StatusLine(Tone.Error, it) }
            AccentButton("Switch to API key", Icons.Default.Check, enabled = field.text.isNotBlank(), busy = busy) {
                busy = true
                error = null
                scope.launch {
                    error = runCatching { core.useApiKey(field.text.toString()); null }.getOrElse { it.message ?: "Failed" }
                    busy = false
                }
            }
        }
    }
}

@Composable
private fun LibraryGroup() {
    val app = LocalApp.current
    SettingsGroup(footer = "Loads albums, artists and playlists again from your server.") {
        ButtonRow("Refresh library") { app.refresh(); app.showMessage("Library refreshed") }
    }
}

@Composable
private fun SignOutGroup() {
    val app = LocalApp.current
    var confirm by remember { mutableStateOf(false) }
    SettingsGroup {
        ButtonRow("Sign out…", destructive = true) { confirm = true }
    }
    if (confirm) ChoiceDialog(
        "Sign out?", "This device forgets your sign-in and shows setup again after you sign back in. Downloads stay on the device.", { confirm = false },
        Choice("Cancel", null) {},
        Choice("Sign out", null, primary = true) { app.logout() },
    )
}

private const val LOCAL_SERVER_HELP = "At home, Groove streams straight from your server's local address instead of through the public one: it's faster and keeps working when the internet is down."

@Composable
internal fun LocalServerGroup() {
    SettingsGroup("Your server at home", LOCAL_SERVER_HELP) { ConnectionRows(localServerConnection(LocalApp.current.core)) }
}

/** Saved home networks, the current one, and a button to add it. */
@Composable
internal fun HomeWifiGroup() {
    val app = LocalApp.current
    val core = app.core
    val homeWifi by core.homeWifi.collectAsState()
    val wifiName by core.wifiName.collectAsState()
    SettingsGroup(
        "Home Wi-Fi",
        "Local addresses (your server, Home Assistant and SoulSync) are used only on these networks, public ones everywhere else. With none saved, they're used wherever they answer.",
    ) {
        homeWifi.forEach { name ->
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f), style = body(15.sp, FontWeight.Medium))
                Text("Remove", Modifier.clip(RoundedCornerShape(8.dp)).tap { core.saveHomeWifi(homeWifi - name) }.padding(6.dp), style = body(14.sp, FontWeight.SemiBold, ErrorRed))
            }
        }
        if (homeWifi.isNotEmpty()) RowDivider()
        val current = wifiName
        when {
            current == null -> StatusLine(Tone.Neutral, "Wi-Fi name unknown", Modifier.padding(vertical = 10.dp))
            current == "" -> StatusLine(Tone.Neutral, "Not on Wi-Fi", Modifier.padding(vertical = 10.dp))
            current in homeWifi -> StatusLine(Tone.Ok, "On “$current” · home", Modifier.padding(vertical = 10.dp))
            else -> StatusLine(Tone.Neutral, "On “$current”", Modifier.padding(vertical = 10.dp))
        }
        when {
            !current.isNullOrEmpty() && current !in homeWifi -> ButtonRow("This is my home Wi-Fi") { core.saveHomeWifi(homeWifi + current) }
            current == null && app.requestWifiName != null -> ButtonRow("Allow access to the Wi-Fi name") { app.requestWifiName?.invoke() }
        }
    }
}

private const val HA_HELP = "Adds Music Assistant speakers, and lets you keep playing on speakers when you're away from home. DLNA speakers at home work without it."

/** Home Assistant, with its local address once connected; [extra] adds rows below that. */
@Composable
internal fun HomeAssistantGroup(extra: @Composable () -> Unit = {}) {
    val core = LocalApp.current.core
    ConnectionGroup(homeAssistantConnection(core), footer = HA_HELP) {
        RowDivider()
        ConnectionRows(homeAssistantLocalConnection(core))
        extra()
    }
}

/** Speakers found on the network, each switchable in or out of Play on. */
@Composable
internal fun SpeakerListGroup() {
    val core = LocalApp.current.core
    val speakers by core.cast.allTargets.collectAsState()
    val hidden by core.cast.hidden.collectAsState()
    val searching by core.cast.searching.collectAsState()
    SettingsGroup("Speakers on your network", "Turn a speaker off to leave it out of Play on. Music Assistant speakers show up once Home Assistant is connected.") {
        if (speakers.isEmpty()) StatusLine(Tone.Neutral, if (searching) "Looking for speakers…" else "No speakers found", Modifier.padding(vertical = 10.dp))
        speakers.forEach { t -> ToggleRow(t.name, t.detail, t.id !in hidden) { core.cast.setHidden(t, !it) } }
        RowDivider()
        ButtonRow(if (searching) "Looking…" else "Look again", enabled = !searching) { core.cast.refresh() }
    }
}

@Composable
internal fun LeavingHomeRow() {
    val cast = LocalApp.current.core.cast
    var choice by remember { mutableStateOf(cast.leavingHome) }
    ChoiceRow("When leaving home", LeavingHome.entries, choice, { it.label }) {
        cast.leavingHome = it
        choice = it
    }
}

@Composable
private fun LeavingHomeGroup() {
    SettingsGroup(footer = "When this device leaves your home Wi-Fi while playing on a DLNA speaker. Keep playing uses Music Assistant; speakers without it pause either way.") {
        LeavingHomeRow()
    }
}

/** The services Discover can use; setup's Discover step and Settings both list them from here. */
enum class DiscoverService(val title: String, val pitch: String) {
    SoulSync("SoulSync", "Releases you don't own yet, ready to request"),
    Spotify("Spotify", "Open songs on their own Spotify page"),
    YouTube("YouTube Music", "Open songs on their own YouTube Music page");

    fun connection(core: GrooveCore): Connection = when (this) {
        SoulSync -> soulSyncConnection(core)
        Spotify -> spotifyConnection(core)
        YouTube -> youTubeConnection(core)
    }
}

/** A service's connection group, with [title] above it (its page or fold already names the service). */
@Composable
internal fun DiscoverServiceGroup(service: DiscoverService, title: String? = "Connection") = when (service) {
    DiscoverService.SoulSync -> SoulSyncGroup(title)
    DiscoverService.Spotify -> SpotifyGroup(title)
    DiscoverService.YouTube -> YouTubeGroup(title)
}

@Composable
private fun DiscoverServicesGroup() {
    val app = LocalApp.current
    SettingsGroup(footer = "Each service is optional. Groove works without them.") {
        DiscoverService.entries.forEachIndexed { i, service ->
            if (i > 0) RowDivider()
            NavigationRow(service.title, status = app.connectionStatus(service.connection(app.core))) {
                app.navigate(Screen.DiscoverServicePage(service))
            }
        }
    }
}

/** One Discover service's own page, pushed from Settings → Discover. */
@Composable
fun DiscoverServiceScreen(service: DiscoverService) {
    val pad = LocalPagePadding.current
    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(22.dp)) {
        item { PageHeader(SettingsSection.Discover.title, service.title, Modifier.padding(horizontal = Metrics.page).padding(top = 24.dp)) }
        item { Box(Modifier.padding(horizontal = Metrics.page)) { DiscoverServiceGroup(service) } }
    }
}

@Composable
private fun SoulSyncGroup(title: String?) {
    val app = LocalApp.current
    val core = app.core
    ConnectionGroup(soulSyncConnection(core), title, footer = "Shows releases you don't own yet and lets you request them.") {
        RowDivider()
        ToggleRow("Show missing music", "On artist pages, in Discover and on Home.", app.showMissing) { app.updateShowMissing(it) }
        RowDivider()
        ConnectionRows(soulSyncLocalConnection(core))
    }
}

@Composable
private fun SpotifyGroup(title: String?) =
    ConnectionGroup(spotifyConnection(LocalApp.current.core), title, footer = "Share and open songs and albums as their own Spotify page instead of a Spotify search.")

@Composable
private fun YouTubeGroup(title: String?) =
    ConnectionGroup(youTubeConnection(LocalApp.current.core), title, footer = "Share and open songs and albums as their own YouTube Music page instead of a search.")

internal const val GROOVE_CONNECT_HELP = "Groove Connect moves playback between your devices and lets one act as a remote for another."

/** The device name field; [save] shows a Save button (Settings), setup saves it on Continue instead. */
@Composable
internal fun DeviceNameField(name: TextFieldState, save: Boolean) {
    val core = LocalApp.current.core
    val hub by core.hub.collectAsState()
    GlassField("This device's name", name)
    if (save) AccentButton("Save", Icons.Default.Check, enabled = name.text.isNotBlank() && name.text.toString().trim() != hub.deviceName) {
        core.saveHub(hub.copy(deviceName = name.text.toString().trim()))
    }
}

@Composable
private fun ThisDeviceGroup() {
    val core = LocalApp.current.core
    val hub by core.hub.collectAsState()
    val continuity by core.continuity.collectAsState()
    val away by core.sidecarConnected.collectAsState()
    val name = remember(hub) { TextFieldState(hub.deviceName) }
    SettingsGroup(
        "This device",
        "$GROOVE_CONNECT_HELP At home that works on its own; signed in elsewhere, devices can continue what another one was playing. " +
            if (away) "Away from home it runs through the Groove sidecar on your server." else "Remote control away from home needs the Groove sidecar on your server (optional).",
    ) {
        GroupContent {
            DeviceNameField(name, save = true)
            continuity?.let { c ->
                val connected by c.connected.collectAsState()
                val error by c.lastError.collectAsState()
                val devices by c.devices.collectAsState()
                val others = devices.size - 1
                when {
                    connected -> StatusLine(Tone.Ok, if (others <= 0) "Groove Connect on · no other devices online" else "Groove Connect on · ${plural(others, "other device")} online")
                    error != null -> StatusLine(Tone.Error, "Not connected: $error")
                    else -> StatusLine(Tone.Neutral, "Not connected")
                }
            }
        }
    }
}

private const val SHARE_HELP = "Keeps the server sign-in, home addresses, service keys, hidden speakers and version settings the same on all your devices. They swap changes whenever they're on the same network; nothing is stored anywhere else. Appearance and layout stay per device."

/** Sharing settings with other devices: pairing code, peers, and (in Settings) join, sync now and stop. */
@Composable
internal fun ShareSettingsGroup(full: Boolean) {
    val core = LocalApp.current.core
    val state by core.sync.state.collectAsState()
    var joining by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    SettingsGroup("Share settings with another device", SHARE_HELP) {
        GroupContent {
            when {
                !state.paired -> StatusLine(Tone.Neutral, "Not sharing settings yet")
                state.peers.isEmpty() -> StatusLine(Tone.Ok, "Sharing settings")
                else -> StatusLine(Tone.Ok, "Sharing settings with " + state.peers.joinToString(", ") { it.name })
            }
            if (state.paired) state.peers.forEach { Text("${it.name} · last synced ${ago(it.lastSyncMs)}", style = body(13.sp, color = Ink.secondary)) }
            val code = state.code
            if (code != null) {
                Text(code.chunked(3).joinToString(" "), style = display(40.sp, FontWeight.Black))
                CodeCountdown(state.codeExpiresMs)
                Text("On the other device, choose “$SETUP_CODE_LABEL” when signing in, or Settings → Devices → Join with a code, and enter this code. It works once, on the same network.", style = body(13.sp, color = Ink.secondary))
            }
            state.message?.let { Text(it, style = body(13.sp, FontWeight.Medium, Ink.secondary)) }
            if (joining) JoinWithCode { joining = false }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (code != null) OutlineButton("Cancel", null) { core.sync.stopPairing() }
                else if (!joining) {
                    AccentButton("Add another device", Icons.Default.Add) { core.sync.startPairing() }
                    if (full) OutlineButton("Join with a code", null) { joining = true }
                }
                if (full && state.paired && code == null && !joining) {
                    OutlineButton("Sync now", null) { core.sync.syncNow() }
                    OutlineButton("Stop syncing…", null) { confirmLeave = true }
                }
            }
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
    Text("Expires in ${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}", style = body(13.sp, FontWeight.Medium, if (seconds < 30) ErrorRed else Ink.secondary))
}

/** Code field for joining another device's sync; signs in too when used from the sign-in screen. */
@Composable
internal fun JoinWithCode(cancel: Boolean = true, onDone: () -> Unit) {
    val core = LocalApp.current.core
    val code = rememberTextFieldState()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    GlassField("Code shown on the other device", code, placeholder = "123 456", keyboard = KeyboardType.Number)
    status?.let { Text(it, style = body(13.sp, FontWeight.Medium, ErrorRed)) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AccentButton(if (busy) "Joining…" else "Join", Icons.Default.Check, enabled = code.text.count { it.isDigit() } == 6, busy = busy) {
            busy = true
            status = null
            scope.launch {
                try {
                    core.setUpFromDevice(code.text.toString())
                    onDone()
                } catch (e: Exception) {
                    println("GrooveSync join failed: ${redact(e.message)}")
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

private const val SOURCE_CODE = "https://github.com/FilBr/groove"
private const val LICENSE = "$SOURCE_CODE/blob/main/LICENSE"

@Composable
private fun AboutGroup() {
    val app = LocalApp.current
    val creds by app.core.credentials.collectAsState()
    var serverVersion by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(creds) { serverVersion = app.core.serverVersion() }
    SettingsGroup {
        ValueRow("Version", app.version)
        creds?.let {
            RowDivider()
            ValueRow("Server", listOfNotNull(serverVersion, host(it.serverUrl)).joinToString("\n"))
        }
    }
}

@Composable
private fun AboutActionsGroup() {
    val core = LocalApp.current.core
    val uri = LocalUriHandler.current
    SettingsGroup(footer = "Setup walks through your home network, speakers, discover sources and devices again. Nothing is removed.") {
        ButtonRow("Run setup again") { core.restartSetup() }
        RowDivider()
        ButtonRow("Source code", external = true) { runCatching { uri.openUri(SOURCE_CODE) } }
        RowDivider()
        ButtonRow("Licence", value = "GNU GPL v3.0", external = true) { runCatching { uri.openUri(LICENSE) } }
    }
}
