package dev.filippo.groove.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import dev.filippo.groove.discover.AcquireBackend
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.filippo.groove.cast.LeavingHome
import dev.filippo.groove.library.SyncStatus
import dev.filippo.groove.provider.PlexPin
import dev.filippo.groove.provider.PlexResource
import dev.filippo.groove.provider.ProviderType
import dev.filippo.groove.provider.ServerAuth
import dev.filippo.groove.sync.PairingQr
import dev.filippo.groove.sync.QrCode
import dev.filippo.groove.sync.SettingsSync
import dev.filippo.groove.provider.ServerConfig
import dev.filippo.groove.provider.ServerManager
import dev.filippo.groove.subsonic.Credentials
import dev.filippo.groove.subsonic.redact
import kotlinx.coroutines.Job
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Every Settings page in order, matching settings-spec.json across Android, Windows and macOS. */
enum class SettingsSection(val title: String, val group: String?, val icon: ImageVector) {
    Account("Account", null, Icons.Default.Person),
    Playback("Playback", "Listening", Icons.Default.PlayCircle),
    Storage("Downloads & Storage", "Listening", Icons.Default.Download),
    Appearance("Appearance", "Interface", Icons.Default.Palette),
    Network("Home & Speakers", "Connections", Icons.Default.Home),
    Services("Services", "Connections", Icons.Default.AutoAwesome),
    Devices("Devices", "Connections", Icons.Default.Devices),
}

// MARK: - Narrow (Android Phone) Root Menu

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
            prefs.activePreset?.label ?: "Custom",
            prefs.visualStyle.label,
        ).distinct().joinToString(" · ")
        SettingsSection.Network -> listOfNotNull(
            homeWifi.firstOrNull(),
            if (speakers.isEmpty()) null else plural(speakers.size, "speaker"),
            "Home Assistant".takeIf { core.cast.homeAssistant.configured },
        ).joinToString(" · ").ifEmpty { "Not set up" }
        SettingsSection.Services -> listOfNotNull(
            soulSync?.backend?.displayName,
            "Spotify".takeIf { core.spotifyConfigured },
            "YouTube Music".takeIf { core.youTubeConfigured },
        ).let { if (it.isEmpty()) "Aurral, SoulSync, Spotify, YouTube Music" else it.joinToString(" · ") }
        SettingsSection.Devices -> hub.deviceName + if (sync.paired) " · syncing" else ""
    }

    val expressive = LocalExpressive.current
    val scheme = androidx.compose.material3.MaterialTheme.colorScheme
    SettingsColumn(pad, spaced = 10.dp) {
        item { PageHeader("Preferences", "Settings", Modifier.padding(horizontal = Metrics.page).padding(top = 8.dp, bottom = 4.dp)) }
        item {
            Row(
                Modifier
                    .padding(horizontal = Metrics.page)
                    .fillMaxWidth()
                    .glassCard(radius = if (expressive) 26.dp else 18.dp)
                    .then(
                        if (expressive) Modifier.clickable { app.navigate(Screen.SettingsPage(SettingsSection.Account)) }
                        else Modifier.tap { app.navigate(Screen.SettingsPage(SettingsSection.Account)) },
                    )
                    .padding(if (expressive) 16.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    Modifier.size(if (expressive) 44.dp else 40.dp).clip(CircleShape)
                        .background(if (expressive) scheme.primaryContainer else Color.White),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        creds?.username?.take(1)?.uppercase() ?: "?",
                        style = display(18.sp, FontWeight.Black),
                        color = if (expressive) scheme.onPrimaryContainer else Color.Black,
                    )
                }
                Column(Modifier.weight(1f)) {
                    val signedIn = creds
                    Text(signedIn?.username ?: "Not signed in", style = display(18.sp, FontWeight.Black), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (signedIn != null) {
                        val atHome = localSaved.isNotBlank() && usingLocal
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(if (app.offline) ErrorRed else OkGreen))
                            Text(
                                host(signedIn.serverUrl) + when {
                                    app.offline -> " · offline"
                                    atHome -> " · at home"
                                    else -> ""
                                },
                                style = body(13.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = Ink.tertiary)
            }
        }
        SettingsSection.entries.filter { it != SettingsSection.Account }.groupBy { it.group }.forEach { (group, sections) ->
            item(key = group ?: "untitled") {
                Column(Modifier.padding(horizontal = Metrics.page).padding(top = 12.dp)) {
                    if (group != null) {
                        if (expressive) {
                            Text(group, Modifier.padding(start = 10.dp, bottom = 8.dp), style = body(13.sp, FontWeight.SemiBold, scheme.primary))
                        } else {
                            Kicker(group, Modifier.padding(start = 6.dp, bottom = 8.dp))
                        }
                    }
                    if (expressive) {
                        // Android 16 Material 3 Expressive segmented settings tiles: 24dp outer corners, 6dp inner corners, 3dp gap.
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            sections.forEachIndexed { i, section ->
                                val topR = if (i == 0) 24.dp else 6.dp
                                val botR = if (i == sections.lastIndex) 24.dp else 6.dp
                                val shape = RoundedCornerShape(topStart = topR, topEnd = topR, bottomStart = botR, bottomEnd = botR)
                                Box(Modifier.fillMaxWidth().clip(shape).background(scheme.surfaceContainer)) {
                                    SettingsMenuRow(section, summary(section)) { app.navigate(Screen.SettingsPage(section)) }
                                }
                            }
                        }
                    } else {
                        Column(Modifier.fillMaxWidth().glassCard(radius = 18.dp).padding(vertical = 2.dp)) {
                            sections.forEachIndexed { i, section ->
                                if (i > 0) Box(Modifier.fillMaxWidth().padding(start = 54.dp).height(1.dp).background(Ink.hairline))
                                SettingsMenuRow(section, summary(section)) { app.navigate(Screen.SettingsPage(section)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsMenuRow(section: SettingsSection, summary: String, onClick: () -> Unit) {
    val expressive = LocalExpressive.current
    val scheme = androidx.compose.material3.MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (expressive) Modifier.clickable(onClick = onClick) else Modifier.tap(onClick = onClick))
            .padding(horizontal = if (expressive) 16.dp else 12.dp, vertical = if (expressive) 14.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier
                .size(if (expressive) 38.dp else 32.dp)
                .clip(if (expressive) CircleShape else RoundedCornerShape(8.dp))
                .background(if (expressive) scheme.secondaryContainer else Ink.fill),
            contentAlignment = Alignment.Center,
        ) {
            Icon(section.icon, null, Modifier.size(if (expressive) 20.dp else 18.dp), tint = if (expressive) scheme.onSecondaryContainer else Color.White)
        }
        Column(Modifier.weight(1f)) {
            Text(section.title, style = body(16.sp, FontWeight.SemiBold, if (expressive) scheme.onSurface else Ink.primary))
            Text(summary, Modifier.padding(top = 1.dp), style = body(13.sp, color = if (expressive) scheme.onSurfaceVariant else Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = Ink.tertiary)
    }
}

// MARK: - Wide (Windows Desktop) Two-Pane Split Settings

@Composable
fun WideSettingsScreen() {
    val app = LocalApp.current
    val core = app.core
    val creds by core.credentials.collectAsState()
    val localSaved by core.localServer.collectAsState()
    val usingLocal by core.usingLocal.collectAsState()
    val selected = app.settingsSection
    val pad = LocalPagePadding.current

    Row(Modifier.fillMaxSize()) {
        // Left 230dp glass sidebar
        Column(
            Modifier.width(236.dp).fillMaxHeight()
                .background(Color.White.copy(alpha = 0.025f))
                .verticalScroll(rememberScrollState())
                .padding(top = pad.calculateTopPadding() + 14.dp, bottom = pad.calculateBottomPadding() + 16.dp, start = 12.dp, end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // Account top card
            val accountActive = selected == SettingsSection.Account
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(if (accountActive) Color.White.copy(alpha = 0.14f) else Color.Transparent)
                    .tap { app.settingsSection = SettingsSection.Account }
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.size(32.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
                    Text(creds?.username?.take(1)?.uppercase() ?: "?", style = display(14.sp, FontWeight.Black), color = Color.Black)
                }
                Column(Modifier.weight(1f)) {
                    Text(creds?.username ?: "Not signed in", style = body(14.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    creds?.let { c ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(if (app.offline) ErrorRed else OkGreen))
                            Text(
                                host(c.serverUrl) + if (!app.offline && localSaved.isNotBlank() && usingLocal) " · home" else "",
                                style = body(11.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            SettingsSection.entries.filter { it != SettingsSection.Account }.groupBy { it.group }.forEach { (group, sections) ->
                if (group != null) {
                    Kicker(group, Modifier.padding(start = 10.dp, top = 16.dp, bottom = 6.dp))
                }
                sections.forEach { section ->
                    val active = selected == section
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(if (active) Color.White.copy(alpha = 0.14f) else Color.Transparent)
                            .tap { app.settingsSection = section }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)).background(if (active) Color.White.copy(alpha = 0.18f) else Ink.fill), contentAlignment = Alignment.Center) {
                            Icon(section.icon, null, Modifier.size(14.dp), tint = Color.White)
                        }
                        Text(section.title, style = body(14.sp, if (active) FontWeight.SemiBold else FontWeight.Medium, if (active) Color.White else Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        Box(Modifier.width(1.dp).fillMaxHeight().background(Ink.hairline))

        // Right detail pane (capped at 640dp)
        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().fillMaxHeight().imePadding(),
                contentPadding = PaddingValues(
                    top = pad.calculateTopPadding() + 8.dp,
                    bottom = pad.calculateBottomPadding() + 24.dp,
                    start = 28.dp,
                    end = 28.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item(key = "header-${selected.name}") {
                    SettingsSectionHeader(selected, Modifier.padding(bottom = 4.dp))
                }
                settingsSectionItems(selected, horizontalPadding = 0.dp)
            }
        }
    }
}

// MARK: - Narrow (Android Phone) Detail Screen

@Composable
private fun SettingsColumn(pad: PaddingValues, spaced: Dp = 14.dp, content: LazyListScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().fillMaxHeight().imePadding(),
            contentPadding = pad,
            verticalArrangement = Arrangement.spacedBy(spaced),
            content = content,
        )
    }
}

@Composable
fun SettingsPageScreen(section: SettingsSection) {
    val pad = LocalPagePadding.current
    SettingsColumn(pad) {
        item {
            SettingsSectionHeader(section, Modifier.padding(horizontal = Metrics.page).padding(top = 8.dp))
        }
        settingsSectionItems(section, horizontalPadding = Metrics.page)
    }
}

@Composable
private fun SettingsSectionHeader(section: SettingsSection, modifier: Modifier = Modifier) {
    PageHeader(section.group ?: "Settings", section.title, modifier) {
        when (section) {
            SettingsSection.Playback -> PlaybackReset()
            SettingsSection.Appearance -> AppearanceReset()
            else -> Unit
        }
    }
}

private fun LazyListScope.settingsSectionItems(section: SettingsSection, horizontalPadding: Dp) {
    val groups: List<@Composable () -> Unit> = when (section) {
        SettingsSection.Account -> listOf({ AccountGroup() }, { MusicSourcesGroup() }, { AboutGroup() })
        SettingsSection.Playback -> listOf({ PlayingSongsGroup() }, { if (!LocalWide.current) SwipeGroup() }, { TrackVersionsGroup() })
        SettingsSection.Storage -> listOf({ DownloadsGroup() }, { SongCacheGroup() })
        SettingsSection.Appearance -> listOf({ StyleAndLayoutGroup() }, { LookAndPlayerGroup() }, { HomeAndLibraryGroup() }, { LibraryLayoutsGroup() })
        SettingsSection.Network -> listOf({ HomeNetworkGroup() }, { SpeakerListGroup() }, { HomeAssistantSection() })
        SettingsSection.Services -> listOf({ ServicesGroup() })
        SettingsSection.Devices -> listOf({ ThisDeviceGroup() }, { ShareSettingsGroup(full = true) })
    }
    groups.forEachIndexed { index, group ->
        item(key = "${section.name}-$index") {
            val rev by LocalApp.current.core.syncRevision.collectAsState()
            key(rev) {
                Box(Modifier.padding(horizontal = horizontalPadding)) { group() }
            }
        }
    }
}

internal fun host(url: String): String = url.substringAfter("://").trimEnd('/')

// MARK: - 1. Account (includes About Groove)

@Composable
private fun AccountGroup() {
    val app = LocalApp.current
    val core = app.core
    val creds by core.credentials.collectAsState()
    val localServer by core.localServer.collectAsState()
    val usingLocal by core.usingLocal.collectAsState()
    val offlineOnly by core.offlineOnly.collectAsState()
    var showApiKey by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    val c = creds ?: return

    val statusTone = if (offlineOnly || app.offline) Tone.Neutral else Tone.Ok
    val statusText = when {
        offlineOnly -> "Offline mode · playing downloads only"
        app.offline -> "Can't reach ${host(c.serverUrl)}"
        usingLocal && localServer.isNotBlank() -> "Connected at home · ${host(localServer)}"
        else -> "Connected via public address · ${host(c.serverUrl)}"
    }

    SettingsGroup("Sign-in") {
        StatusLine(statusTone, statusText, Modifier.padding(vertical = 8.dp))
        RowDivider()
        ValueRow("Server", host(c.serverUrl))
        RowDivider()
        ValueRow("Username", c.username)
        RowDivider()
        ValueRow(
            label = "Signed in with",
            value = if (c.usesApiKey) "API key" else "Password",
            detail = if (c.usesApiKey) "Revocable Navidrome API key" else "Switch to an API key for revocable sign-in",
            trailing = {
                OutlineButton(if (c.usesApiKey) "Change key" else "Use API key", Icons.Default.Key) { showApiKey = true }
            },
        )
        RowDivider()
        ActionRow("Refresh library", "Reloads albums, artists and playlists.", Icons.Default.Refresh) {
            app.refresh()
            app.showMessage("Library refreshed")
        }
        RowDivider()
        ActionRow("Sign out…", icon = Icons.AutoMirrored.Filled.Logout, destructive = true) { confirmSignOut = true }
    }

    if (showApiKey) ApiKeyDialog(replacing = c.usesApiKey) { showApiKey = false }
    if (confirmSignOut) ConfirmDialog(
        "Sign out?",
        "This device forgets your sign-in. Downloads and settings stay on the device.",
        "Sign out",
        onDismiss = { confirmSignOut = false },
    ) { app.logout() }
}

@Composable
private fun MusicSourcesGroup() {
    val app = LocalApp.current
    val core = app.core
    val servers by core.servers.collectAsState()
    val syncStatus by core.syncStatus.collectAsState()
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<ServerConfig?>(null) }
    var adding by remember { mutableStateOf(false) }
    val anySyncing = syncStatus.values.any { it is SyncStatus.Syncing }

    SettingsGroup(
        title = "Music sources",
        footer = "Connect additional OpenSubsonic servers to browse and search them together in one library.",
        trailing = if (servers.size > 1) {
            {
                RowIconButton(
                    icon = Icons.Default.Sync,
                    contentDescription = "Sync all",
                    enabled = !app.offline && !anySyncing,
                ) { scope.launch { runCatching { core.syncLibraries() } } }
            }
        } else null,
    ) {
        servers.forEachIndexed { i, server ->
            if (i > 0) RowDivider()
            ServerSourceRow(
                server = server,
                status = syncStatus[server.id],
                offline = app.offline,
                onToggle = { core.setServerEnabled(server.id, it) },
                onSync = { scope.launch { runCatching { core.syncLibraries(server.id) } } },
                onEdit = { editing = server },
                onRemove = if (server.id != ServerManager.PRIMARY_SERVER_ID) {
                    { core.removeServer(server.id); app.showMessage("Removed ${server.name}") }
                } else null,
            )
        }
        if (servers.isNotEmpty()) RowDivider()
        ActionRow("Add source", "OpenSubsonic, Jellyfin, Emby, Plex, Lyrion (LMS), WebDAV, or a local folder.", Icons.Default.Add) { adding = true }
        if (servers.size > 1) {
            RowDivider()
            ActionRow(
                label = if (anySyncing) "Syncing libraries…" else "Sync all",
                icon = Icons.Default.Sync,
                enabled = (!app.offline || servers.any { it.enabled && it.type == ProviderType.LOCAL }) && !anySyncing,
            ) { scope.launch { runCatching { core.syncLibraries() } } }
        }
    }

    if (adding) ServerEditorDialog(existing = null) { adding = false }
    editing?.let { target -> ServerEditorDialog(existing = target) { editing = null } }
}

@Composable
private fun ServerSourceRow(
    server: ServerConfig,
    status: SyncStatus?,
    offline: Boolean,
    onToggle: (Boolean) -> Unit,
    onSync: () -> Unit,
    onEdit: () -> Unit,
    onRemove: (() -> Unit)?,
) {
    val core = LocalApp.current.core
    var confirmRemove by remember { mutableStateOf(false) }
    val syncing = status is SyncStatus.Syncing
    val (tone, statusLabel) = when (status) {
        is SyncStatus.Syncing -> Tone.Neutral to if (status.total > 0) "Syncing ${status.fetched}/${status.total}…" else "Syncing…"
        is SyncStatus.Synced -> Tone.Ok to "Synced"
        is SyncStatus.Failed -> Tone.Error to status.message
        SyncStatus.Idle, null -> Tone.Neutral to if (server.enabled) "Ready" else "Disabled"
    }
    val rowIcon = if (server.type == ProviderType.LOCAL) Icons.Default.Folder else Icons.Default.Dns
    val subtitle = if (server.type == ProviderType.LOCAL) server.url else host(server.url)
    RowShell(null) {
        Icon(rowIcon, null, Modifier.size(20.dp), tint = Ink.secondary)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(server.name, style = body(15.sp, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(core.providerLabel(server.type), style = body(11.sp, FontWeight.Medium, Ink.tertiary), maxLines = 1)
            }
            Text(subtitle, Modifier.padding(top = 1.dp), style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            StatusLine(tone, statusLabel, Modifier.padding(top = 3.dp))
        }
        RowIconButton(
            Icons.Default.Sync,
            "Sync ${server.name}",
            enabled = server.enabled && (!offline || server.type == ProviderType.LOCAL) && !syncing,
            onClick = onSync,
        )
        RowIconButton(Icons.Default.Edit, "Edit ${server.name}", onClick = onEdit)
        if (onRemove != null) {
            RowIconButton(Icons.Default.Delete, "Remove ${server.name}", tint = ErrorRed) { confirmRemove = true }
        }
        Switch(
            checked = server.enabled,
            onCheckedChange = onToggle,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Color.White, checkedThumbColor = Color.Black,
                uncheckedTrackColor = Ink.fill, uncheckedBorderColor = Ink.stroke, uncheckedThumbColor = Ink.secondary,
            ),
        )
    }
    if (confirmRemove && onRemove != null) {
        ConfirmDialog(
            "Remove ${server.name}?",
            "Its synced library index will be removed from this device.",
            "Remove",
            onDismiss = { confirmRemove = false },
            onConfirm = onRemove,
        )
    }
}

private val SUPPORTED_SERVER_TYPES = listOf(
    ProviderType.OPENSUBSONIC,
    ProviderType.JELLYFIN,
    ProviderType.EMBY,
    ProviderType.PLEX,
    ProviderType.LMS,
    ProviderType.WEBDAV,
    ProviderType.LOCAL,
)

@Composable
private fun ServerEditorDialog(existing: ServerConfig?, onDismiss: () -> Unit) {
    val app = LocalApp.current
    val core = app.core
    val uri = LocalUriHandler.current
    var providerType by remember(existing?.id) { mutableStateOf(existing?.type ?: ProviderType.OPENSUBSONIC) }
    var useApiKey by remember { mutableStateOf(false) }
    var plexManual by remember(existing?.id) { mutableStateOf(existing != null) }
    var plexPin by remember { mutableStateOf<PlexPin?>(null) }
    var plexResources by remember { mutableStateOf<List<PlexResource>>(emptyList()) }
    var plexPollJob by remember { mutableStateOf<Job?>(null) }
    val name = rememberTextFieldState(existing?.name.orEmpty())
    val url = rememberTextFieldState(existing?.url.orEmpty())
    val localUrl = rememberTextFieldState(existing?.localUrl.orEmpty())
    val username = rememberTextFieldState(existing?.username.orEmpty())
    val secret = rememberTextFieldState()
    val apiKey = rememberTextFieldState()
    val headers = rememberTextFieldState(existing?.let { core.formatHeaders(it.headers) }.orEmpty())
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val isJellyfinFamily = providerType == ProviderType.JELLYFIN || providerType == ProviderType.EMBY
    val isPlex = providerType == ProviderType.PLEX
    val isLocal = providerType == ProviderType.LOCAL
    val subtitle = when (providerType) {
        ProviderType.OPENSUBSONIC -> "OpenSubsonic / Navidrome server"
        ProviderType.JELLYFIN -> "Jellyfin media server"
        ProviderType.EMBY -> "Emby media server"
        ProviderType.PLEX -> "Plex Media Server"
        ProviderType.LMS -> "Lyrion Music Server (LMS)"
        ProviderType.WEBDAV -> "WebDAV folder"
        ProviderType.LOCAL -> "Local audio folder on this device"
    }

    fun cancelPlexSignIn() {
        plexPollJob?.cancel()
        plexPollJob = null
        plexPin = null
    }

    DisposableEffect(Unit) { onDispose { plexPollJob?.cancel() } }

    Dialog(onDismissRequest = { if (!busy) { cancelPlexSignIn(); onDismiss() } }) {
        Column(
            Modifier.widthIn(max = 460.dp).fillMaxWidth().dialogCard().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(if (existing == null) "Add source" else "Edit source", style = display(24.sp, FontWeight.Black))
            if (existing == null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SUPPORTED_SERVER_TYPES.forEach { type ->
                        FilterChip(core.providerLabel(type), providerType == type) {
                            if (!busy) {
                                cancelPlexSignIn()
                                providerType = type
                                error = null
                            }
                        }
                    }
                }
            }
            Text(subtitle, style = body(13.sp, color = Ink.secondary))

            if (isPlex && existing == null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip("Plex Sign-in", selected = !plexManual) {
                        error = null
                        plexManual = false
                    }
                    FilterChip("Manual token", selected = plexManual) {
                        cancelPlexSignIn()
                        error = null
                        plexManual = true
                    }
                }
            }

            if (isPlex && !plexManual && existing == null) {
                when {
                    plexResources.isNotEmpty() -> {
                        Text("Choose a Plex server to connect:", style = body(13.sp, color = Ink.secondary))
                        plexResources.forEach { resource ->
                            val (remoteUrl, localCandidate) = core.plexUrls(resource.connections)
                            val detail = listOfNotNull(
                                remoteUrl.takeIf { it.isNotBlank() }?.let(::host),
                                localCandidate.takeIf { it.isNotBlank() }?.let { "LAN: ${host(it)}" },
                            ).joinToString(" · ")
                            ActionRow(
                                label = resource.name,
                                detail = detail.ifEmpty { "No reachable URLs reported" },
                                icon = Icons.Default.Dns,
                                enabled = !busy && remoteUrl.isNotBlank(),
                            ) {
                                busy = true
                                error = null
                                scope.launch {
                                    runCatching {
                                        core.connectPlexServer(
                                            name = resource.name,
                                            url = remoteUrl,
                                            localUrl = localCandidate,
                                            token = resource.accessToken,
                                            clientId = core.deviceId,
                                        )
                                    }.onSuccess { saved ->
                                        core.scope.launch { runCatching { core.syncLibraries(saved.id) } }
                                        app.showMessage("Added ${saved.name}")
                                        onDismiss()
                                    }.onFailure { error = redact(it.message) ?: "Couldn't connect to ${resource.name}" }
                                    busy = false
                                }
                            }
                        }
                    }
                    plexPin != null -> {
                        val activePin = plexPin!!
                        Text(
                            "Authorize Groove in your browser using code ${activePin.code}.",
                            style = body(13.sp, color = Ink.secondary),
                        )
                        StatusLine(Tone.Neutral, "Waiting for Plex authorization…")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlineButton("Open plex.tv", Icons.AutoMirrored.Filled.OpenInNew, enabled = !busy) {
                                runCatching { uri.openUri(activePin.authUrl) }
                            }
                            OutlineButton("Cancel sign-in", null, enabled = !busy) { cancelPlexSignIn() }
                        }
                    }
                    else -> {
                        Text(
                            "Sign in with plex.tv to automatically discover your Plex Media Servers and LAN addresses.",
                            style = body(13.sp, color = Ink.secondary),
                        )
                        AccentButton("Sign in with Plex", Icons.AutoMirrored.Filled.OpenInNew, enabled = !busy, busy = busy) {
                            busy = true
                            error = null
                            scope.launch {
                                runCatching { core.startPlexPin() }
                                    .onSuccess { pin ->
                                        plexPin = pin
                                        runCatching { uri.openUri(pin.authUrl) }
                                        plexPollJob?.cancel()
                                        plexPollJob = scope.launch {
                                            repeat(150) {
                                                delay(2_000)
                                                val token = runCatching { core.pollPlexPin(pin) }.getOrElse { err ->
                                                    error = redact(err.message) ?: "Plex sign-in failed"
                                                    plexPin = null
                                                    return@launch
                                                }
                                                if (token != null) {
                                                    busy = true
                                                    runCatching { core.plexResources(token) }
                                                        .onSuccess { found ->
                                                            plexPin = null
                                                            if (found.isEmpty()) {
                                                                error = "No Plex Media Servers found on this account."
                                                            } else {
                                                                plexResources = found
                                                            }
                                                        }
                                                        .onFailure { err ->
                                                            plexPin = null
                                                            error = redact(err.message) ?: "Couldn't load Plex servers"
                                                        }
                                                    busy = false
                                                    return@launch
                                                }
                                            }
                                            plexPin = null
                                            error = "Plex sign-in timed out. Try again."
                                        }
                                    }
                                    .onFailure { error = redact(it.message) ?: "Couldn't start Plex sign-in" }
                                busy = false
                            }
                        }
                    }
                }
                if (busy) StatusLine(Tone.Neutral, "Connecting…")
                else error?.let { StatusLine(Tone.Error, it) }
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                ) {
                    OutlineButton("Cancel", null, enabled = !busy) { cancelPlexSignIn(); onDismiss() }
                }
            } else {
                val namePlaceholder = when (providerType) {
                    ProviderType.JELLYFIN -> "Home Jellyfin"
                    ProviderType.EMBY -> "Home Emby"
                    ProviderType.PLEX -> "Home Plex"
                    ProviderType.LMS -> "Home Lyrion"
                    ProviderType.WEBDAV -> "Nextcloud Music"
                    ProviderType.LOCAL -> "Local Music"
                    ProviderType.OPENSUBSONIC -> "Home Navidrome"
                }
                val urlLabel = when (providerType) {
                    ProviderType.LOCAL -> "Folder path"
                    ProviderType.WEBDAV -> "WebDAV URL"
                    else -> "Server URL"
                }
                val urlPlaceholder = when (providerType) {
                    ProviderType.PLEX -> "https://plex.example.com:32400"
                    ProviderType.LMS -> "http://192.168.1.10:9000"
                    ProviderType.WEBDAV -> "https://cloud.example.com/dav/Music"
                    ProviderType.LOCAL -> "/path/to/Music"
                    else -> "https://music.example.com"
                }
                val localPlaceholder = when {
                    isJellyfinFamily -> "http://192.168.1.10:8096"
                    isPlex -> "http://192.168.1.10:32400"
                    providerType == ProviderType.LMS -> "http://192.168.1.10:9000"
                    else -> "http://192.168.1.10:4533"
                }
                GlassField("Name (optional)", name, placeholder = namePlaceholder)
                GlassField(
                    urlLabel,
                    url,
                    placeholder = urlPlaceholder,
                    keyboard = if (isLocal) KeyboardType.Text else KeyboardType.Uri,
                )
                val isOpenSubsonic = providerType == ProviderType.OPENSUBSONIC
                if (!isLocal) {
                    GlassField("Local URL (optional)", localUrl, placeholder = localPlaceholder, keyboard = KeyboardType.Uri)
                    if (isJellyfinFamily || isOpenSubsonic) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip("Password", !useApiKey) { if (!busy) { useApiKey = false; error = null } }
                            FilterChip("API key", useApiKey) { if (!busy) { useApiKey = true; error = null } }
                        }
                        if (useApiKey) {
                            GlassField(
                                label = "API key",
                                state = apiKey,
                                placeholder = if (existing != null) "Leave blank to keep current" else if (isOpenSubsonic) "Navidrome API key (${Credentials.API_KEY_PREFIX}…)" else "Server API key",
                                secret = true,
                            )
                            if (isJellyfinFamily) {
                                GlassField("Username (optional)", username, placeholder = "Matches a specific user if multiple exist")
                            }
                        } else {
                            GlassField("Username", username, placeholder = "Account username")
                            GlassField("Password", secret, placeholder = if (existing != null) "Leave blank to keep current" else "Account password", secret = true)
                        }
                    } else {
                        if (!isPlex) {
                            val userPlaceholder = if (providerType == ProviderType.WEBDAV) "Basic auth user (blank for bearer token)" else "Optional"
                            GlassField("Username (optional)", username, placeholder = userPlaceholder)
                        }
                        val secretLabel = when (providerType) {
                            ProviderType.PLEX -> "X-Plex-Token"
                            ProviderType.WEBDAV -> "Password or bearer token (optional)"
                            else -> "Password (optional)"
                        }
                        val secretPlaceholder = when {
                            existing != null -> "Leave blank to keep current"
                            isPlex -> "Plex authentication token"
                            else -> "Optional"
                        }
                        GlassField(label = secretLabel, state = secret, placeholder = secretPlaceholder, secret = true)
                    }
                    GlassField("Custom headers (optional)", headers, placeholder = "Header: value (one per line)", singleLine = false)
                }
                if (busy) StatusLine(Tone.Neutral, if (isLocal) "Checking folder…" else "Testing connection…")
                else error?.let { StatusLine(Tone.Error, it) }
                val canSave = !busy && url.text.isNotBlank() && when {
                    existing != null -> true
                    isLocal || providerType == ProviderType.LMS || providerType == ProviderType.WEBDAV -> true
                    (isJellyfinFamily || isOpenSubsonic) && useApiKey -> apiKey.text.isNotBlank()
                    isJellyfinFamily || isOpenSubsonic -> username.text.isNotBlank() && secret.text.isNotBlank()
                    else -> secret.text.isNotBlank()
                }
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                ) {
                    OutlineButton("Cancel", null, enabled = !busy, onClick = onDismiss)
                    AccentButton(if (existing == null) "Add source" else "Save", Icons.Default.Check, enabled = canSave, busy = busy) {
                        busy = true
                        error = null
                        scope.launch {
                            val fullUrl = core.normalizeServerUrl(providerType, url.text.toString())
                            val rawLocal = localUrl.text.toString().trim()
                            val fullLocal = if (isLocal || rawLocal.isBlank()) "" else (if ("://" in rawLocal) rawLocal else "http://$rawLocal").trimEnd('/')
                            val user = if (isLocal) "" else username.text.toString().trim()
                            val pass = if (isLocal) "" else secret.text.toString()
                            val key = apiKey.text.toString().trim()
                            val displayName = name.text.toString().trim().ifEmpty { core.serverDisplayName(fullUrl, providerType) }
                            val parsedHeaders = if (isLocal) emptyMap() else core.parseHeaders(headers.text.toString())
                            if (isPlex && existing == null && parsedHeaders.isEmpty()) {
                                runCatching {
                                    core.connectPlexServer(displayName, fullUrl, fullLocal, pass, core.deviceId)
                                }.onSuccess { saved ->
                                    core.scope.launch { runCatching { core.syncLibraries(saved.id) } }
                                    app.showMessage("Added ${saved.name}")
                                    onDismiss()
                                }.onFailure { error = redact(it.message) ?: "Couldn't connect to Plex server" }
                            } else if (isJellyfinFamily) {
                                runCatching {
                                    if (existing != null && (if (useApiKey) key.isBlank() else pass.isBlank())) {
                                        val config = ServerConfig(existing.id, displayName, existing.type, fullUrl, fullLocal, existing.enabled, user, parsedHeaders)
                                        core.testServer(config, core.serverManager.auth(existing.id))
                                        core.updateServer(config, null)
                                        config
                                    } else {
                                        val (baseConfig, auth) = core.authenticateJellyfin(providerType, fullUrl, user, if (useApiKey) "" else pass, if (useApiKey) key else "", parsedHeaders)
                                        val config = baseConfig.copy(id = existing?.id ?: baseConfig.id, name = displayName, localUrl = fullLocal, enabled = existing?.enabled ?: true)
                                        if (existing == null) core.addServer(config, auth) else core.updateServer(config, auth)
                                        config
                                    }
                                }.onSuccess { saved ->
                                    core.scope.launch { runCatching { core.syncLibraries(saved.id) } }
                                    app.showMessage(if (existing == null) "Added ${saved.name}" else "Updated ${saved.name}")
                                    onDismiss()
                                }.onFailure { error = redact(it.message) ?: "Couldn't connect to server" }
                            } else {
                                val serverId = existing?.id ?: core.newServerId()
                                val effectiveUser = if (isOpenSubsonic && useApiKey) "" else user
                                val effectiveSecret = if (isOpenSubsonic && useApiKey) key else pass
                                val config = ServerConfig(serverId, displayName, providerType, fullUrl, fullLocal, existing?.enabled ?: true, effectiveUser, parsedHeaders)
                                val auth = when {
                                    !isLocal && effectiveSecret.isBlank() && existing != null -> core.serverManager.auth(existing.id)
                                    isPlex -> {
                                        val prevClientId = (existing?.let { core.serverManager.auth(it.id) } as? ServerAuth.AccessToken)
                                            ?.clientId?.takeIf { it.isNotBlank() } ?: core.deviceId
                                        core.plexAuth(effectiveSecret, prevClientId)
                                    }
                                    else -> core.serverAuth(providerType, fullUrl, effectiveUser, effectiveSecret)
                                }
                                runCatching { core.testServer(config, auth) }
                                    .onSuccess {
                                        if (existing == null) core.addServer(config, auth)
                                        else core.updateServer(config, if (!isLocal && effectiveSecret.isBlank()) null else auth)
                                        core.scope.launch { runCatching { core.syncLibraries(config.id) } }
                                        app.showMessage(if (existing == null) "Added $displayName" else "Updated $displayName")
                                        onDismiss()
                                    }
                                    .onFailure { error = redact(it.message) ?: "Couldn't connect to source" }
                            }
                            busy = false
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ApiKeyDialog(replacing: Boolean, onDismiss: () -> Unit) {
    val core = LocalApp.current.core
    val field = rememberTextFieldState()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Column(
            Modifier.widthIn(max = 420.dp).fillMaxWidth().dialogCard().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(if (replacing) "Change API key" else "Switch to API key", style = display(24.sp, FontWeight.Black))
            Text(
                "A Navidrome API key (Navidrome → Players → this device) can be revoked on its own and lets each device keep its own key.",
                style = body(13.sp, color = Ink.secondary),
            )
            GlassField("API key", field, placeholder = Credentials.API_KEY_PREFIX + "…", secret = true)
            if (busy) StatusLine(Tone.Neutral, "Checking API key…")
            else error?.let { StatusLine(Tone.Error, it) }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
            ) {
                OutlineButton("Cancel", null, enabled = !busy, onClick = onDismiss)
                AccentButton(if (replacing) "Save" else "Switch", Icons.Default.Check, enabled = field.text.isNotBlank() && !busy, busy = busy) {
                    busy = true
                    error = null
                    scope.launch {
                        runCatching { core.useApiKey(field.text.toString().trim()) }
                            .onSuccess { onDismiss() }
                            .onFailure { error = it.message ?: "Failed to switch to API key" }
                        busy = false
                    }
                }
            }
        }
    }
}

private const val SOURCE_CODE = "https://github.com/FilBr/groove"
private const val LICENSE = "$SOURCE_CODE/blob/main/LICENSE"

@Composable
private fun AboutGroup() {
    val app = LocalApp.current
    val core = app.core
    val uri = LocalUriHandler.current
    val creds by core.credentials.collectAsState()
    var serverVersion by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(creds) { serverVersion = core.serverVersion() }
    SettingsGroup("About Groove", "Run setup again walks through home Wi-Fi, speakers, optional services and devices. Nothing is removed.") {
        ValueRow("Version", app.version)
        if (app.updatesEnabled) {
            RowDivider()
            when (val u = app.updateState) {
                is dev.filippo.groove.update.UpdateState.Checking ->
                    ValueRow("Updates", "Checking…")
                is dev.filippo.groove.update.UpdateState.UpToDate ->
                    ActionRow("Check for updates", value = "Up to date", icon = Icons.Default.Refresh) { app.checkForUpdates(manual = true) }
                is dev.filippo.groove.update.UpdateState.Available -> {
                    val canDownload = u.update.canDownloadInApp && app.updateDownloadDir != null && app.onInstallUpdate != null
                    ActionRow("Update to v${u.update.version}", value = if (canDownload) "Download" else "Open release", icon = Icons.Default.Refresh) {
                        if (canDownload) app.downloadUpdate(u.update) else runCatching { uri.openUri(u.update.htmlUrl) }
                    }
                }
                is dev.filippo.groove.update.UpdateState.Downloading -> {
                    val pct = if (u.progress >= 0f) "${(u.progress * 100).toInt()}%" else "Downloading…"
                    ActionRow("Downloading v${u.update.version}", value = pct, icon = Icons.Default.Close) { app.cancelUpdateDownload() }
                }
                is dev.filippo.groove.update.UpdateState.Ready ->
                    ActionRow("Install v${u.update.version}", value = "Ready", icon = Icons.Default.Refresh) { app.installUpdate(u.filePath) }
                is dev.filippo.groove.update.UpdateState.Failed ->
                    ActionRow("Check for updates", value = u.message, icon = Icons.Default.Refresh) { app.checkForUpdates(manual = true) }
                else ->
                    ActionRow("Check for updates", icon = Icons.Default.Refresh) { app.checkForUpdates(manual = true) }
            }
            RowDivider()
            ToggleRow("Include pre-releases", "Notify about beta and release-candidate builds.", app.includePreReleases) {
                app.setPreReleasesEnabled(it)
            }
        }
        creds?.let {
            RowDivider()
            ValueRow("Navidrome server", listOfNotNull(host(it.serverUrl), serverVersion).joinToString(" · "))
        }
        RowDivider()
        ActionRow("Run setup again", icon = Icons.Default.Refresh) { core.restartSetup() }
        RowDivider()
        ActionRow("Source code", external = true) { runCatching { uri.openUri(SOURCE_CODE) } }
        RowDivider()
        ActionRow("Licence", value = "GNU GPL v3.0", external = true) { runCatching { uri.openUri(LICENSE) } }
    }
}

// MARK: - 5. Home & Speakers

@Composable
private fun HomeNetworkGroup() {
    SettingsGroup(
        "Home network",
        "Local addresses are used only on your saved Home Wi-Fi networks, and public addresses everywhere else.",
    ) {
        LocalServerSummaryRow()
        RowDivider()
        HomeWifiRows()
    }
}

/** Immich-style saved home Wi-Fi list: each SSID renders once, marked when active; unsaved current Wi-Fi gets one add row. */
@Composable
internal fun HomeWifiRows() {
    val app = LocalApp.current
    val core = app.core
    val homeWifi by core.homeWifi.collectAsState()
    val wifiName by core.wifiName.collectAsState()
    val current = wifiName

    homeWifi.forEachIndexed { i, name ->
        if (i > 0) RowDivider()
        val isCurrent = name == current
        Row(
            Modifier.fillMaxWidth().padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Default.Wifi, null, Modifier.size(20.dp), tint = if (isCurrent) OkGreen else Ink.secondary)
            Column(Modifier.weight(1f)) {
                Text(name, style = body(15.sp, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (isCurrent) {
                    Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Default.Check, null, Modifier.size(13.dp), tint = OkGreen)
                        Text("Connected now", style = body(12.sp, FontWeight.Medium, OkGreen))
                    }
                }
            }
            RowIconButton(Icons.Default.Delete, "Remove $name", tint = ErrorRed) {
                core.saveHomeWifi(homeWifi - name)
            }
        }
    }

    when {
        current == "" -> {
            if (homeWifi.isNotEmpty()) RowDivider()
            StatusLine(Tone.Neutral, "Not connected to Wi-Fi", Modifier.padding(vertical = 8.dp))
        }
        !current.isNullOrEmpty() && current !in homeWifi -> {
            if (homeWifi.isNotEmpty()) RowDivider()
            ActionRow("Use current Wi-Fi", current, Icons.Default.Add) { core.saveHomeWifi(homeWifi + current) }
        }
        current == null && app.requestWifiName != null -> {
            if (homeWifi.isNotEmpty()) RowDivider()
            ActionRow("Allow Wi-Fi name access", icon = Icons.Default.LocationOn) { app.requestWifiName?.invoke() }
        }
    }
}

/** Standalone Home Wi-Fi card for Setup. */
@Composable
internal fun HomeWifiGroup() {
    SettingsGroup(
        "Home Wi-Fi",
        "Local addresses are used only on these networks, public ones everywhere else.",
    ) { HomeWifiRows() }
}

@Composable
internal fun SpeakerListGroup(includeLeavingHome: Boolean = true) {
    val core = LocalApp.current.core
    val speakers by core.cast.allTargets.collectAsState()
    val hidden by core.cast.hidden.collectAsState()
    val searching by core.cast.searching.collectAsState()
    SettingsGroup(
        "Speakers",
        "Turn a speaker off to leave it out of Play on. Keep playing when leaving home uses Music Assistant.",
        trailing = {
            Icon(
                Icons.Default.Refresh, "Look again",
                Modifier.size(28.dp).clip(CircleShape).alpha(if (searching) 0.4f else 1f)
                    .tap(enabled = !searching) { core.cast.refresh() }.padding(4.dp),
                tint = Ink.secondary,
            )
        },
    ) {
        if (speakers.isEmpty()) {
            StatusLine(Tone.Neutral, if (searching) "Looking for speakers…" else "No speakers found", Modifier.padding(vertical = 8.dp))
        }
        speakers.forEachIndexed { i, t ->
            if (i > 0) RowDivider()
            ToggleRow(t.name, t.detail, t.id !in hidden) { core.cast.setHidden(t, !it) }
        }
        if (includeLeavingHome) {
            RowDivider()
            LeavingHomeRow()
            RowDivider()
            RememberSpeakerVolumeRow()
        }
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
internal fun RememberSpeakerVolumeRow() {
    val cast = LocalApp.current.core.cast
    var on by remember { mutableStateOf(cast.rememberVolume) }
    ToggleRow(
        "Remember speaker volume",
        "Caps a speaker to your last Groove level when casting starts.",
        on,
    ) {
        cast.rememberVolume = it
        on = it
    }
}

@Composable
private fun HomeAssistantSection() {
    SettingsGroup(
        "Home Assistant",
        "Adds Music Assistant speakers and lets you cast away from home. DLNA speakers at home work without it.",
    ) {
        HomeAssistantSummaryRow()
    }
}

// MARK: - 6. Services

@Composable
private fun ServicesGroup() {
    val app = LocalApp.current
    val core = app.core
    val syncRev by core.syncRevision.collectAsState()
    val hasAurral = remember(syncRev, app.soulSync) { core.aurralSettings.configured }
    val hasSoulSync = remember(syncRev, app.soulSync) { core.soulSyncSettings.configured }
    val configured = hasAurral || hasSoulSync
    SettingsGroup(
        "Optional services",
        "All optional. Tap edit on any service to configure keys or view setup steps.",
    ) {
        AurralSummaryRow()
        RowDivider()
        SoulSyncSummaryRow()
        if (hasAurral && hasSoulSync) {
            RowDivider()
            val selected = app.soulSync?.backend ?: core.preferredAcquireBackend
            ChoiceRow("Discovery service", AcquireBackend.entries, selected, { it.displayName }) {
                core.saveAcquireBackend(it)
            }
        }
        if (configured) {
            RowDivider()
            ToggleRow("Show missing music", "On artist pages, Discover and Home.", app.showMissing, enabled = app.soulSync != null) {
                app.updateShowMissing(it)
            }
        }
        RowDivider()
        SpotifySummaryRow()
        RowDivider()
        YouTubeSummaryRow()
    }
}

// MARK: - 7. Devices

internal const val GROOVE_CONNECT_HELP = "Groove Connect moves playback between your devices and lets one act as a remote for another."

@Composable
private fun ThisDeviceGroup() {
    val core = LocalApp.current.core
    val hub by core.hub.collectAsState()
    val continuity by core.continuity.collectAsState()
    val away by core.sidecarConnected.collectAsState()
    var renaming by remember { mutableStateOf(false) }

    SettingsGroup(
        "Groove Connect",
        if (away) "$GROOVE_CONNECT_HELP Working at home and away via the Groove sidecar."
        else "$GROOVE_CONNECT_HELP Works at home automatically; away from home needs the Groove sidecar on your server.",
    ) {
        SummaryActionRow(
            title = "This device's name",
            icon = Icons.Default.Devices,
            subtitle = hub.deviceName,
            configured = true,
            onEdit = { renaming = true },
        )
        continuity?.let { c ->
            val connected by c.connected.collectAsState()
            val error by c.lastError.collectAsState()
            val devices by c.devices.collectAsState()
            val others = (devices.size - 1).coerceAtLeast(0)
            RowDivider()
            val tone = when {
                connected -> Tone.Ok
                error != null -> Tone.Error
                else -> Tone.Neutral
            }
            val text = when {
                connected -> {
                    val peers = if (others == 0) "No other devices" else "${plural(others, "other device")} online"
                    if (away) "$peers · Sidecar active" else peers
                }
                error != null -> "Not connected: $error"
                else -> "Not connected"
            }
            StatusLine(tone, text, Modifier.padding(vertical = 8.dp))
        }
    }

    if (renaming) RenameDeviceDialog(hub.deviceName, onDismiss = { renaming = false }) { newName ->
        core.saveHub(hub.copy(deviceName = newName))
    }
}

@Composable
private fun RenameDeviceDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val field = rememberTextFieldState(current)
    val trimmed = field.text.toString().trim()
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.widthIn(max = 400.dp).fillMaxWidth().dialogCard().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Rename device", style = display(24.sp, FontWeight.Black))
            GlassField("Device name", field, placeholder = "My device")
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                OutlineButton("Cancel", null, onClick = onDismiss)
                AccentButton("Save", Icons.Default.Check, enabled = trimmed.isNotEmpty() && trimmed != current) {
                    onSave(trimmed)
                    onDismiss()
                }
            }
        }
    }
}

private const val SHARE_HELP = "Keeps sign-in, home addresses, services, speakers and track version filters in sync over your local network. Appearance stays per device."

/** Strictly state-driven Settings Sync group: Unpaired vs Paired vs Active Pairing Code. */
@Composable
internal fun ShareSettingsGroup(full: Boolean) {
    val core = LocalApp.current.core
    val state by core.sync.state.collectAsState()
    var showJoin by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    val activeCode = state.code

    SettingsGroup(
        title = "Settings sync",
        footer = SHARE_HELP,
        trailing = if (full && state.paired && activeCode == null) {
            {
                Icon(
                    Icons.Default.Refresh, "Sync now",
                    Modifier.size(28.dp).clip(CircleShape).tap { core.sync.syncNow() }.padding(4.dp),
                    tint = Ink.secondary,
                )
            }
        } else null,
    ) {
        when {
            activeCode != null -> {
                GroupContent {
                    val payload = state.qrPayload ?: PairingQr(activeCode).encode()
                    val codeDetails: @Composable () -> Unit = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Kicker("Pairing code")
                            Text(activeCode.chunked(3).joinToString(" "), style = display(36.sp, FontWeight.Black))
                            CodeCountdown(state.codeExpiresMs)
                            Text(
                                "Scan this QR code with Groove on mobile, or enter the 6-digit code under “$SETUP_CODE_LABEL” or Settings → Devices. Both devices need to be on the same network.",
                                style = body(13.sp, color = Ink.secondary),
                            )
                            OutlineButton("Stop pairing", Icons.Default.Close) { core.sync.stopPairing() }
                        }
                    }
                    if (LocalWide.current) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(18.dp),
                        ) {
                            PairingQrView(payload, Modifier.size(164.dp))
                            Box(Modifier.weight(1f)) { codeDetails() }
                        }
                    } else {
                        Column(
                            Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            PairingQrView(payload, Modifier.size(188.dp))
                            codeDetails()
                        }
                    }
                }
            }
            state.paired -> {
                if (state.peers.isEmpty()) {
                    StatusLine(Tone.Ok, "Syncing · waiting for other devices", Modifier.padding(vertical = 8.dp))
                } else {
                    state.peers.forEachIndexed { i, peer ->
                        if (i > 0) RowDivider()
                        ValueRow(peer.name, "Synced ${ago(peer.lastSyncMs)}")
                    }
                }
                RowDivider()
                ActionRow("Pair another device", "Show a 6-digit code to add another device", Icons.Default.QrCode2) {
                    core.sync.startPairing()
                }
                if (full) {
                    RowDivider()
                    ActionRow("Stop syncing…", icon = Icons.Default.Close, destructive = true) { confirmLeave = true }
                }
            }
            else -> {
                StatusLine(Tone.Neutral, "Not syncing settings with other devices", Modifier.padding(vertical = 8.dp))
                RowDivider()
                ActionRow("Pair a new device", "Show a 6-digit code to copy this device's settings", Icons.Default.QrCode2) {
                    core.sync.startPairing()
                }
                if (full) {
                    RowDivider()
                    ActionRow("Sync from another device", "Enter a code shown on a device already set up", Icons.Default.Keyboard) {
                        showJoin = true
                    }
                }
            }
        }
        state.message?.let {
            RowDivider()
            Text(it, Modifier.padding(vertical = 6.dp), style = body(13.sp, FontWeight.Medium, Ink.secondary))
        }
    }

    if (showJoin) JoinCodeDialog { showJoin = false }
    if (confirmLeave) ConfirmDialog(
        "Stop syncing?",
        "This device keeps its current settings but stops swapping changes with your other devices.",
        "Stop syncing",
        onDismiss = { confirmLeave = false },
    ) { core.sync.leave() }
}

@Composable
private fun JoinCodeDialog(onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.widthIn(max = 420.dp).fillMaxWidth().dialogCard().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Sync from another device", style = display(24.sp, FontWeight.Black))
            Text(
                "On a device that's already set up, open Settings → Devices → Pair a new device, then enter the 6-digit code below.",
                style = body(13.sp, color = Ink.secondary),
            )
            JoinWithCode(cancel = true, onDone = onDismiss)
        }
    }
}

/** Renders a crisp QR code with a 4-module white quiet zone. */
@Composable
internal fun PairingQrView(payload: String, modifier: Modifier = Modifier) {
    val matrix = remember(payload) { QrCode.encode(payload) }
    Box(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val quiet = 4
            val total = matrix.size + quiet * 2
            val side = minOf(size.width, size.height)
            val cell = side / total
            val ox = (size.width - side) / 2f
            val oy = (size.height - side) / 2f
            for (y in 0 until matrix.size) {
                val y0 = oy + ((y + quiet) * cell).roundToInt()
                val y1 = oy + ((y + quiet + 1) * cell).roundToInt()
                val h = (y1 - y0).coerceAtLeast(1f)
                for (x in 0 until matrix.size) {
                    if (!matrix.module(x, y)) continue
                    val x0 = ox + ((x + quiet) * cell).roundToInt()
                    val x1 = ox + ((x + quiet + 1) * cell).roundToInt()
                    drawRect(
                        color = Color.Black,
                        topLeft = Offset(x0, y0),
                        size = Size((x1 - x0).coerceAtLeast(1f), h),
                    )
                }
            }
        }
    }
}

@Composable
private fun CodeCountdown(expiresMs: Long) {
    fun remainingMs() = (expiresMs - kotlin.time.Clock.System.now().toEpochMilliseconds()).coerceAtLeast(0L)
    var leftMs by remember(expiresMs) { mutableStateOf(remainingMs()) }
    LaunchedEffect(expiresMs) {
        while (leftMs > 0L) {
            delay(250L)
            leftMs = remainingMs()
        }
    }
    val seconds = (leftMs + 999L) / 1000L
    val fraction = (leftMs.toFloat() / SettingsSync.OTP_WINDOW_MS.toFloat()).coerceIn(0f, 1f)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "Refreshes in ${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}",
            style = body(13.sp, FontWeight.Medium, Ink.secondary),
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(CircleShape)
                .background(Ink.secondary.copy(alpha = 0.2f)),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(AppColors.secondary),
            )
        }
    }
}

/** Code field and optional QR scanner for joining another device's sync. */
@Composable
internal fun JoinWithCode(cancel: Boolean = true, onDone: () -> Unit) {
    val app = LocalApp.current
    val core = app.core
    val scanQr = app.onScanQr
    val code = rememberTextFieldState()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun submit(raw: String) {
        busy = true
        status = null
        scope.launch {
            try {
                core.setUpFromDevice(raw)
                onDone()
            } catch (e: Exception) {
                println("GrooveSync join failed: ${redact(e.message)}")
                status = e.message ?: "Couldn't sync (${e::class.simpleName})"
            } finally {
                busy = false
            }
        }
    }

    if (scanQr != null) {
        OutlineButton("Scan QR code", Icons.Default.QrCodeScanner, enabled = !busy) {
            scanQr { scanned -> submit(scanned) }
        }
    }
    GlassField("6-digit code", code, placeholder = "123 456", keyboard = KeyboardType.Number)
    status?.let { StatusLine(Tone.Error, it) }
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (cancel) OutlineButton("Cancel", null, enabled = !busy) { onDone() }
        AccentButton(
            if (busy) "Syncing…" else "Sync",
            Icons.Default.Check,
            enabled = code.text.count { it.isDigit() } == 6 && !busy,
            busy = busy,
        ) {
            submit(code.text.toString())
        }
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
