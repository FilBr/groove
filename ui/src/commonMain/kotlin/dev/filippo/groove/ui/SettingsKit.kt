package dev.filippo.groove.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.filippo.groove.GrooveCore
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal val OkGreen = Color(0xFF6EE7A0)
internal val ErrorRed = Color(0xFFFF8A80)

enum class Tone(val color: Color) { Neutral(Color.White.copy(alpha = 0.38f)), Ok(OkGreen), Error(ErrorRed) }

/** The one status line: a dot and a short text, grey for neutral, green for ok, red for errors. */
@Composable
internal fun StatusLine(tone: Tone, text: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(tone.color))
        Text(text, style = body(13.sp, FontWeight.Medium, if (tone == Tone.Error) ErrorRed else Ink.secondary))
    }
}

/** A settings group: optional header, rows on one glass card, optional help below it. */
@Composable
internal fun SettingsGroup(title: String? = null, footer: String? = null, info: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        if (title != null || info != null) Row(Modifier.padding(start = 6.dp, end = 2.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (title != null) Kicker(title, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
            if (info != null) Icon(
                Icons.Outlined.Info, "Where to get the key",
                Modifier.clip(CircleShape).tap(onClick = info).padding(4.dp).size(20.dp), tint = Ink.secondary,
            )
        }
        Column(
            Modifier.fillMaxWidth().glassCard(radius = 22.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            content = content,
        )
        if (footer != null) Text(footer, Modifier.padding(start = 6.dp, end = 6.dp, top = 8.dp), style = body(12.sp, color = Ink.secondary))
    }
}

/** Space between the rows' content and a group's edge, for content that isn't a row. */
@Composable
internal fun GroupContent(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)

@Composable
internal fun RowDivider() = Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.hairline))

@Composable
private fun RowShell(onClick: (() -> Unit)?, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
            .then(if (onClick != null) Modifier.tap(enabled = enabled, onClick = onClick) else Modifier)
            .alpha(if (enabled) 1f else 0.45f).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) { content() }
}

@Composable
private fun RowLabel(label: String, detail: String?, modifier: Modifier, color: Color = Ink.primary) {
    Column(modifier) {
        Text(label, style = body(15.sp, FontWeight.Medium, color))
        detail?.let { Text(it, Modifier.padding(top = 1.dp), style = body(12.sp, color = Ink.secondary)) }
    }
}

@Composable
internal fun ToggleRow(label: String, detail: String? = null, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    RowShell({ onChange(!checked) }, enabled) {
        RowLabel(label, detail, Modifier.weight(1f))
        Switch(
            checked, onChange, enabled = enabled,
            colors = SwitchDefaults.colors(checkedTrackColor = Color.White, checkedThumbColor = Color.Black, uncheckedTrackColor = Ink.fill, uncheckedBorderColor = Ink.stroke, uncheckedThumbColor = Ink.secondary),
        )
    }
}

/** Label and current value; tapping opens a dialog with the options. */
@Composable
internal fun <T> ChoiceRow(label: String, options: List<T>, selected: T, title: (T) -> String, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    RowShell({ open = true }) {
        Text(label, Modifier.weight(1f), style = body(15.sp, FontWeight.Medium))
        Text(title(selected), Modifier.widthIn(max = 220.dp), style = body(14.sp, color = Ink.secondary), textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = Ink.tertiary)
    }
    if (open) ChoiceDialog(
        label, "", { open = false },
        *options.map { o -> Choice(title(o), if (o == selected) Icons.Default.Check else null, primary = o == selected) { onPick(o) } }.toTypedArray(),
    )
}

@Composable
internal fun NavigationRow(label: String, value: String? = null, status: ConnectionStatus? = null, onClick: () -> Unit) {
    RowShell(onClick) {
        Column(Modifier.weight(1f)) {
            Text(label, style = body(15.sp, FontWeight.Medium))
            status?.let { StatusLine(it.tone, it.text, Modifier.padding(top = 4.dp)) }
        }
        value?.let { Text(it, style = body(14.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = Ink.tertiary)
    }
}

/** A tappable action; [destructive] ones are red and should confirm. */
@Composable
internal fun ButtonRow(label: String, value: String? = null, destructive: Boolean = false, enabled: Boolean = true, external: Boolean = false, onClick: () -> Unit) {
    RowShell(onClick, enabled) {
        Text(label, Modifier.weight(1f), style = body(15.sp, FontWeight.SemiBold, if (destructive) ErrorRed else Color.White))
        value?.let { Text(it, style = body(14.sp, color = Ink.secondary), maxLines = 1) }
        if (external) Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(18.dp), tint = Ink.tertiary)
    }
}

@Composable
internal fun ValueRow(label: String, value: String) {
    RowShell(null) {
        Text(label, style = body(15.sp, FontWeight.Medium))
        Text(value, Modifier.weight(1f), style = body(14.sp, color = Ink.secondary), textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** A slider over a few fixed values; [onPick] runs when the thumb is let go. */
@Composable
internal fun <T> SliderRow(title: String, values: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit) {
    var position by remember(selected) { mutableFloatStateOf(values.indexOf(selected).coerceAtLeast(0).toFloat()) }
    val current = values[position.roundToInt().coerceIn(values.indices)]
    Column(Modifier.padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = body(15.sp, FontWeight.Medium))
            Text(label(current), style = body(14.sp, color = Ink.secondary))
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

/** The page's one reset button; shown only when something on the page differs from its default. */
@Composable
internal fun ResetToDefaults(changed: Boolean, reset: () -> Unit) {
    if (changed) OutlineButton("Reset to defaults", Icons.Default.Refresh, Modifier.padding(start = 2.dp), onClick = reset)
}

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

/** A service's connection state, shown the same way for every service. */
sealed interface ConnectionStatus {
    data object NotSetUp : ConnectionStatus
    data object Checking : ConnectionStatus
    data class Connected(val detail: String) : ConnectionStatus
    data class Failed(val message: String) : ConnectionStatus
}

internal val ConnectionStatus.tone: Tone
    get() = when (this) {
        is ConnectionStatus.Connected -> Tone.Ok
        is ConnectionStatus.Failed -> Tone.Error
        else -> Tone.Neutral
    }

internal val ConnectionStatus.text: String
    get() = when (this) {
        ConnectionStatus.NotSetUp -> "Not set up"
        ConnectionStatus.Checking -> "Checking…"
        is ConnectionStatus.Connected -> if (detail.isEmpty()) "Connected" else "Connected · $detail"
        is ConnectionStatus.Failed -> if (message.startsWith("Failed", ignoreCase = true)) message else "Failed: $message"
    }

class ConnectionField(
    val label: String,
    val placeholder: String = "",
    val secret: Boolean = false,
    val keyboard: KeyboardType = KeyboardType.Text,
    val read: () -> String,
)

class KeyHelp(val title: String, val steps: String, val link: String?, val url: () -> String?)

/** A service Groove connects to: its fields, how to check and save them, and where its key comes from. */
class Connection(
    val name: String,
    val fields: List<ConnectionField>,
    val saved: () -> Boolean,
    val detail: () -> String,
    /** Returns a detail for the status line; throws when the check fails. */
    val test: suspend (List<String>) -> String,
    val save: (List<String>) -> Unit,
    val remove: () -> Unit,
    val action: String = "Connect",
    val help: KeyHelp? = null,
)

/** Fields, status line, and Connect (checks, then saves only if it passes) / Remove… for a [Connection]. */
@Composable
internal fun ConnectionRows(c: Connection, onChange: () -> Unit = {}) {
    val fields = remember(c.name) { c.fields.map { TextFieldState(it.read()) } }
    var saved by remember(c.name) { mutableStateOf(c.saved()) }
    val app = LocalApp.current
    val status = app.connectionStatus(c)
    fun setStatus(value: ConnectionStatus) { app.connectionStatuses[c.name] = value }
    var confirmRemove by remember { mutableStateOf(false) }
    GroupContent {
        c.fields.forEachIndexed { i, f -> GlassField(f.label, fields[i], placeholder = f.placeholder, secret = f.secret, keyboard = f.keyboard) }
        StatusLine(status.tone, status.text)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val checking = status == ConnectionStatus.Checking
            AccentButton(c.action, Icons.Default.Check, enabled = !checking && fields.all { it.text.isNotBlank() }) {
                val values = fields.map { it.text.toString().trim() }
                setStatus(ConnectionStatus.Checking)
                // App scope: leaving the page doesn't cancel the check, and the result still lands in the summary.
                app.core.scope.launch {
                    setStatus(runCatching { c.test(values) }.fold(
                        onSuccess = { detail ->
                            c.save(values)
                            saved = true
                            onChange()
                            ConnectionStatus.Connected(detail)
                        },
                        onFailure = { ConnectionStatus.Failed(it.message ?: "Couldn't connect") },
                    ))
                }
            }
            if (saved) OutlineButton("Remove…", null, enabled = !checking) { confirmRemove = true }
        }
    }
    if (confirmRemove) ConfirmDialog("Remove ${c.name}?", "You can connect it again any time.", "Remove", onDismiss = { confirmRemove = false }) {
        c.remove()
        fields.forEach { it.clearText() }
        saved = false
        setStatus(ConnectionStatus.NotSetUp)
        onChange()
    }
}

/** A group holding one [Connection], with ⓘ help when the service needs a key. */
@Composable
internal fun ConnectionGroup(c: Connection, title: String? = c.name, footer: String? = null, below: @Composable ColumnScope.() -> Unit = {}) {
    var help by remember { mutableStateOf(false) }
    var revision by remember { mutableStateOf(0) }
    SettingsGroup(title, footer, info = c.help?.let { { help = true } }) {
        ConnectionRows(c) { revision++ }
        // Rows that only apply once connected, e.g. a local address.
        androidx.compose.runtime.key(revision) { if (c.saved()) below() }
    }
    val h = c.help
    if (help && h != null) {
        val uri = LocalUriHandler.current
        val url = h.url()
        if (h.link != null && url != null) ChoiceDialog(
            h.title, h.steps, { help = false },
            Choice("Close", null) {},
            Choice(h.link, Icons.AutoMirrored.Filled.OpenInNew, primary = true) { runCatching { uri.openUri(url) } },
        ) else ChoiceDialog(h.title, h.steps, { help = false }, Choice("Close", null, primary = true) {})
    }
}

private const val USED_AT_HOME = "used at home"

internal fun localServerConnection(core: GrooveCore) = Connection(
    name = "the local address",
    fields = listOf(ConnectionField("Local address", "http://192.168.1.10:4533", keyboard = KeyboardType.Uri) { core.localServer.value }),
    saved = { core.localServer.value.isNotBlank() },
    detail = { USED_AT_HOME },
    test = { core.testLocalServer(it[0]); USED_AT_HOME },
    save = { core.saveLocalServer(it[0]) },
    remove = { core.saveLocalServer("") },
    action = "Save",
)

internal fun homeAssistantConnection(core: GrooveCore) = Connection(
    name = "Home Assistant",
    fields = listOf(
        ConnectionField("Public address", "https://home.example.com", keyboard = KeyboardType.Uri) { core.cast.homeAssistant.url },
        ConnectionField("Token", "Long-lived access token", secret = true) { core.cast.homeAssistant.token },
    ),
    saved = { core.cast.homeAssistant.configured },
    detail = { "" },
    test = { core.cast.testHomeAssistant(it[0], it[1]) },
    save = { core.cast.saveHomeAssistant(it[0], it[1]) },
    remove = { core.cast.saveHomeAssistant("", "") },
    help = KeyHelp("Home Assistant token", HA_STEPS, "Open Home Assistant") {
        core.cast.homeAssistant.url.ifBlank { null }?.trimEnd('/')?.plus("/profile/security")
    },
)

internal fun homeAssistantLocalConnection(core: GrooveCore) = Connection(
    name = "the Home Assistant local address",
    fields = listOf(ConnectionField("Local address", "http://192.168.1.20:8123", keyboard = KeyboardType.Uri) { core.cast.homeAssistant.localUrl }),
    saved = { core.cast.homeAssistant.localUrl.isNotBlank() },
    detail = { USED_AT_HOME },
    test = { core.cast.testHomeAssistantLocal(it[0]); USED_AT_HOME },
    save = { core.cast.saveHomeAssistantLocal(it[0]) },
    remove = { core.cast.saveHomeAssistantLocal("") },
    action = "Save",
)

internal fun soulSyncConnection(core: GrooveCore) = Connection(
    name = "SoulSync",
    fields = listOf(
        ConnectionField("Address", "https://soulsync.example.com", keyboard = KeyboardType.Uri) { core.soulSyncSettings.url },
        ConnectionField("API key", "Admin API key", secret = true) { core.soulSyncSettings.apiKey },
    ),
    saved = { core.soulSyncSettings.configured },
    detail = { "" },
    test = { core.testSoulSync(it[0], it[1]).let { v -> if (v.isEmpty()) "" else "SoulSync $v" } },
    save = { core.saveSoulSync(it[0], it[1]) },
    remove = { core.saveSoulSync("", "") },
    help = KeyHelp("SoulSync API key", SOULSYNC_STEPS, null) { null },
)

internal fun soulSyncLocalConnection(core: GrooveCore) = Connection(
    name = "the SoulSync local address",
    fields = listOf(ConnectionField("Local address", "http://192.168.1.30:8008", keyboard = KeyboardType.Uri) { core.soulSyncSettings.localUrl }),
    saved = { core.soulSyncSettings.localUrl.isNotBlank() },
    detail = { USED_AT_HOME },
    test = { core.testSoulSyncLocal(it[0]); USED_AT_HOME },
    save = { core.saveSoulSyncLocal(it[0]) },
    remove = { core.saveSoulSyncLocal("") },
    action = "Save",
)

internal fun spotifyConnection(core: GrooveCore) = Connection(
    name = "Spotify",
    fields = listOf(
        ConnectionField("Client ID") { core.spotifyClientId },
        ConnectionField("Client secret", secret = true) { core.spotifyClientSecret },
    ),
    saved = { core.spotifyConfigured },
    detail = { "" },
    test = { core.testSpotify(it[0], it[1]); "" },
    save = { core.saveSpotify(it[0], it[1]) },
    remove = { core.saveSpotify("", "") },
    help = KeyHelp("Spotify keys", SPOTIFY_STEPS, "Open dashboard") { SPOTIFY_DASHBOARD },
)

internal fun youTubeConnection(core: GrooveCore) = Connection(
    name = "YouTube Music",
    fields = listOf(ConnectionField("API key", "YouTube Data API v3 key", secret = true) { core.youTubeApiKey }),
    saved = { core.youTubeConfigured },
    detail = { "" },
    test = { core.testYouTube(it[0]); "" },
    save = { core.saveYouTube(it[0]) },
    remove = { core.saveYouTube("") },
    help = KeyHelp("YouTube API key", YOUTUBE_STEPS, "Open Google Cloud") { YOUTUBE_CONSOLE },
)

private const val HA_STEPS = """1. Open Home Assistant and click your profile (bottom left).
2. Open the Security tab and scroll to Long-lived access tokens.
3. Create a token with any name, and copy it. Home Assistant shows it only once."""
private const val SOULSYNC_STEPS = """1. Open SoulSync and go to Settings → API.
2. Create an admin API key and copy it. Read-only keys can't add to the wishlist."""
private const val SPOTIFY_DASHBOARD = "https://developer.spotify.com/dashboard"
private const val SPOTIFY_STEPS = """1. Open the Spotify developer dashboard and log in. Your account needs Spotify Premium.
2. Create an app with any name and description. Enter http://127.0.0.1:8888/callback as the redirect URI (Groove doesn't use it) and tick Web API.
3. In the app's Settings, copy the Client ID, then View client secret and copy that too."""
private const val YOUTUBE_CONSOLE = "https://console.cloud.google.com/apis/library/youtube.googleapis.com"
private const val YOUTUBE_STEPS = """1. Open Google Cloud, log in, and create a project if you don't have one.
2. Enable the YouTube Data API v3.
3. Go to APIs & Services → Credentials → Create credentials → API key, and copy it. You can restrict the key to the YouTube Data API v3.
The free quota covers about 100 lookups a day; Groove remembers each one until you quit."""
