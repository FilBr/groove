package dev.filippo.groove.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import dev.filippo.groove.discover.AcquireBackend
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal val OkGreen = Color(0xFF6EE7A0)
internal val ErrorRed = Color(0xFFFF8A80)

enum class Tone(val color: Color) { Neutral(Color.White.copy(alpha = 0.38f)), Ok(OkGreen), Error(ErrorRed) }

/** The one status line: a dot and a short text, grey for neutral, green for ok, red for errors. */
@Composable
internal fun StatusLine(tone: Tone, text: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(tone.color))
        Text(text, style = body(13.sp, FontWeight.Medium, if (tone == Tone.Error) ErrorRed else Ink.secondary))
    }
}

/** Building block 1: a settings group with optional header, trailing header icon, glass card body, and footer. */
@Composable
internal fun SettingsGroup(
    title: String? = null,
    footer: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val expressive = LocalExpressive.current
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        if (title != null || trailing != null) Row(
            Modifier.padding(start = if (expressive) 10.dp else 6.dp, end = 2.dp, bottom = if (expressive) 8.dp else 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (title != null) {
                if (expressive) {
                    Text(title, Modifier.weight(1f), style = body(13.sp, FontWeight.SemiBold, scheme.primary))
                } else {
                    Kicker(title, Modifier.weight(1f))
                }
            } else {
                Spacer(Modifier.weight(1f))
            }
            trailing?.invoke()
        }
        Column(
            Modifier.fillMaxWidth().glassCard(radius = if (expressive) 24.dp else 18.dp).padding(horizontal = if (expressive) 16.dp else 14.dp, vertical = if (expressive) 6.dp else 4.dp),
            content = content,
        )
        if (footer != null) Text(footer, Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp), style = body(12.sp, color = Ink.secondary))
    }
}

/** Space between the rows' content and a group's edge, for content that isn't a row. */
@Composable
internal fun GroupContent(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)

@Composable
internal fun RowDivider() {
    val color = if (LocalExpressive.current) MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f) else Ink.hairline
    Box(Modifier.fillMaxWidth().height(1.dp).background(color))
}

@Composable
internal fun RowShell(onClick: (() -> Unit)?, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    val expressive = LocalExpressive.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (expressive) 48.dp else 44.dp).clip(RoundedCornerShape(if (expressive) 14.dp else 10.dp))
            .then(
                when {
                    onClick == null -> Modifier
                    expressive -> Modifier.clickable(enabled = enabled, onClick = onClick)
                    else -> Modifier.tap(enabled = enabled, onClick = onClick)
                },
            )
            .alpha(if (enabled) 1f else 0.45f).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) { content() }
}

@Composable
internal fun RowLabel(label: String, detail: String?, modifier: Modifier, color: Color = Ink.primary) {
    Column(modifier) {
        Text(label, style = body(15.sp, FontWeight.Medium, color))
        detail?.let { Text(it, Modifier.padding(top = 2.dp), style = body(12.sp, color = Ink.secondary)) }
    }
}

/** Building block 2a: Toggle row. */
@Composable
internal fun ToggleRow(label: String, detail: String? = null, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val expressive = LocalExpressive.current
    val scheme = MaterialTheme.colorScheme
    RowShell({ onChange(!checked) }, enabled) {
        RowLabel(label, detail, Modifier.weight(1f))
        Switch(
            checked, onChange, enabled = enabled,
            colors = if (expressive) SwitchDefaults.colors(
                checkedTrackColor = scheme.primary,
                checkedThumbColor = scheme.onPrimary,
                uncheckedTrackColor = scheme.surfaceContainerHighest,
                uncheckedBorderColor = scheme.outline,
                uncheckedThumbColor = scheme.outline,
            ) else SwitchDefaults.colors(
                checkedTrackColor = Color.White, checkedThumbColor = Color.Black,
                uncheckedTrackColor = Ink.fill, uncheckedBorderColor = Ink.stroke, uncheckedThumbColor = Ink.secondary,
            ),
        )
    }
}

/** Building block 2b: Choice row (label + optional subtitle + current value; tapping opens picker dialog). */
@Composable
internal fun <T> ChoiceRow(
    label: String,
    options: List<T>,
    selected: T,
    title: (T) -> String,
    detail: String? = null,
    onPick: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    RowShell({ open = true }) {
        RowLabel(label, detail, Modifier.weight(1f))
        Text(title(selected), Modifier.widthIn(max = 220.dp), style = body(14.sp, color = Ink.secondary), textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = Ink.tertiary)
    }
    if (open) ChoiceDialog(
        label, "", { open = false },
        *options.map { o -> Choice(title(o), if (o == selected) Icons.Default.Check else null, primary = o == selected) { onPick(o) } }.toTypedArray(),
    )
}

/** Building block 2c: Value row (read-only key/value pair). */
@Composable
internal fun ValueRow(label: String, value: String, detail: String? = null, trailing: (@Composable () -> Unit)? = null) {
    RowShell(null) {
        RowLabel(label, detail, Modifier.weight(1f))
        if (trailing != null) {
            trailing()
        } else {
            Text(value, Modifier.widthIn(max = 240.dp), style = body(14.sp, color = Ink.secondary), textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Building block 2d: Slider over fixed discrete values; [onPick] runs on release. */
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

/** Building block 3: Compact Immich-style summary row with icon, status/subtitle, and trailing icon actions. */
@Composable
internal fun SummaryActionRow(
    title: String,
    icon: ImageVector? = null,
    subtitle: String? = null,
    status: ConnectionStatus? = null,
    configured: Boolean = false,
    onEdit: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
    removeConfirmTitle: String = "Remove $title?",
    removeConfirmMessage: String = "You can set it up again at any time.",
    extraActions: (@Composable RowScope.() -> Unit)? = null,
) {
    var confirmRemove by remember { mutableStateOf(false) }
    RowShell(onEdit) {
        if (icon != null) Icon(icon, null, Modifier.size(20.dp), tint = Ink.secondary)
        Column(Modifier.weight(1f)) {
            Text(title, style = body(15.sp, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
            when {
                !configured && subtitle != null -> Text(subtitle, Modifier.padding(top = 2.dp), style = body(12.sp, color = Ink.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
                status != null -> StatusLine(status.tone, status.text, Modifier.padding(top = 3.dp))
                subtitle != null -> Text(subtitle, Modifier.padding(top = 2.dp), style = body(12.sp, color = Ink.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        extraActions?.invoke(this)
        if (onEdit != null) {
            RowIconButton(
                icon = if (configured) Icons.Default.Edit else Icons.Default.Add,
                contentDescription = if (configured) "Edit $title" else "Set up $title",
                onClick = onEdit,
            )
        }
        if (configured && onRemove != null) {
            RowIconButton(
                icon = Icons.Default.Delete,
                contentDescription = "Remove $title",
                tint = ErrorRed,
                onClick = { confirmRemove = true },
            )
        }
    }
    if (confirmRemove && onRemove != null) {
        ConfirmDialog(removeConfirmTitle, removeConfirmMessage, "Remove", onDismiss = { confirmRemove = false }) {
            onRemove()
        }
    }
}

@Composable
internal fun RowIconButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color = Ink.secondary,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Icon(
        icon, contentDescription,
        Modifier.size(34.dp).clip(CircleShape).alpha(if (enabled) 1f else 0.35f)
            .tap(enabled = enabled, onClick = onClick).padding(7.dp),
        tint = tint,
    )
}

/** Building block 4: Consistent tappable action row; [destructive] actions render red and should confirm. */
@Composable
internal fun ActionRow(
    label: String,
    detail: String? = null,
    icon: ImageVector? = null,
    value: String? = null,
    destructive: Boolean = false,
    enabled: Boolean = true,
    external: Boolean = false,
    onClick: () -> Unit,
) {
    val color = if (destructive) ErrorRed else Color.White
    RowShell(onClick, enabled) {
        if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = if (destructive) ErrorRed else Ink.secondary)
        if (detail != null) RowLabel(label, detail, Modifier.weight(1f), color)
        else Text(label, Modifier.weight(1f), style = body(15.sp, FontWeight.SemiBold, color))
        value?.let { Text(it, style = body(14.sp, color = Ink.secondary), maxLines = 1) }
        if (external) Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(16.dp), tint = Ink.tertiary)
    }
}

/** Building block 5: Header reset button; shown only when a page differs from defaults. */
@Composable
internal fun HeaderResetButton(changed: Boolean, reset: () -> Unit) {
    if (changed) CircleIconButton(Icons.Default.RestartAlt, "Reset to defaults", size = 34.dp, onClick = reset)
}

/** Full-width labelled glass text field; [contentType] lets password managers autofill it. */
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
            Modifier.fillMaxWidth().heightIn(min = if (singleLine) 42.dp else 76.dp).clip(RoundedCornerShape(12.dp))
                .background(Color.Black.copy(alpha = 0.28f)).border(1.dp, Ink.stroke, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (state.text.isEmpty()) Text(placeholder, style = body(15.sp, color = Ink.tertiary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            val app = LocalApp.current
            val inputToken = remember { Any() }
            androidx.compose.runtime.DisposableEffect(Unit) { onDispose { app.setTextInputFocused(inputToken, false) } }
            val field = Modifier.fillMaxWidth()
                .onFocusChanged { app.setTextInputFocused(inputToken, it.isFocused) }
                .then(if (contentType != null) Modifier.semantics { this.contentType = contentType } else Modifier)
            val style = body(15.sp)
            if (secret) {
                BasicSecureTextField(
                    state, field, textStyle = style, cursorBrush = SolidColor(Color.White),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
            } else {
                BasicTextField(
                    state, field, textStyle = style, cursorBrush = SolidColor(Color.White),
                    lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(minHeightInLines = 2),
                    keyboardOptions = KeyboardOptions(keyboardType = keyboard),
                )
            }
        }
    }
}

/** A service's connection state, shown uniformly across summary rows and editors. */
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
        is ConnectionStatus.Connected -> detail.ifEmpty { "Connected" }
        is ConnectionStatus.Failed -> message
    }

class EditorFieldSpec(
    val label: String,
    val placeholder: String = "",
    val secret: Boolean = false,
    val keyboard: KeyboardType = KeyboardType.Text,
    val initial: String = "",
)

class KeyHelp(val title: String, val steps: String, val link: String? = null, val url: () -> String? = { null })

/** Building block 6: Modal connection editor dialog with full-width fields, optional local URL, and inline help. */
@Composable
internal fun ConnectionEditorDialog(
    title: String,
    subtitle: String? = null,
    fields: List<EditorFieldSpec>,
    localField: EditorFieldSpec? = null,
    help: KeyHelp? = null,
    actionLabel: String = "Connect",
    onDismiss: () -> Unit,
    onSave: suspend (primary: List<String>, local: String) -> Unit,
) {
    val primaryStates = remember(title) { fields.map { TextFieldState(it.initial) } }
    val localState = rememberTextFieldState(localField?.initial.orEmpty())
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showHelp by remember { mutableStateOf(false) }
    val canSave = !busy && primaryStates.all { it.text.isNotBlank() }

    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Column(
            Modifier.widthIn(max = 440.dp).fillMaxWidth().dialogCard()
                .verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = display(24.sp, FontWeight.Black))
                if (subtitle != null) Text(subtitle, style = body(13.sp, color = Ink.secondary))
            }

            fields.forEachIndexed { i, spec ->
                GlassField(spec.label, primaryStates[i], placeholder = spec.placeholder, secret = spec.secret, keyboard = spec.keyboard)
            }

            if (localField != null) {
                RowDivider()
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    GlassField("${localField.label} (optional)", localState, placeholder = localField.placeholder, keyboard = localField.keyboard)
                    Text("Used automatically when connected to your Home Wi-Fi.", style = body(12.sp, color = Ink.secondary))
                }
            }

            if (help != null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.clip(RoundedCornerShape(8.dp)).tap { showHelp = !showHelp }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Outlined.Info, null, Modifier.size(16.dp), tint = Ink.secondary)
                        Text(help.title, style = body(13.sp, FontWeight.Medium, Ink.secondary))
                    }
                    AnimatedVisibility(showHelp) {
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.05f)).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(help.steps, style = body(12.sp, color = Ink.secondary))
                            val url = help.url()
                            if (help.link != null && url != null) {
                                Row(
                                    Modifier.clip(RoundedCornerShape(8.dp)).tap { runCatching { uri.openUri(url) } }.padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(help.link, style = body(13.sp, FontWeight.SemiBold, Color.White))
                                    Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(14.dp), tint = Color.White)
                                }
                            }
                        }
                    }
                }
            }

            if (busy) StatusLine(Tone.Neutral, "Testing connection…")
            else error?.let { StatusLine(Tone.Error, it) }

            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlineButton("Cancel", null, enabled = !busy, onClick = onDismiss)
                AccentButton(actionLabel, Icons.Default.Check, enabled = canSave, busy = busy) {
                    val primary = primaryStates.map { it.text.toString().trim() }
                    val local = localState.text.toString().trim()
                    busy = true
                    error = null
                    scope.launch {
                        runCatching { onSave(primary, local) }
                            .onSuccess { onDismiss() }
                            .onFailure { error = it.message ?: "Couldn't connect" }
                        busy = false
                    }
                }
            }
        }
    }
}

// MARK: - Specific Connection Summary Rows (Shared by Settings and Setup)

@Composable
internal fun LocalServerSummaryRow() {
    val core = LocalApp.current.core
    val localServer by core.localServer.collectAsState()
    val usingLocal by core.usingLocal.collectAsState()
    var editing by remember { mutableStateOf(false) }
    val configured = localServer.isNotBlank()
    val status = if (configured) {
        ConnectionStatus.Connected("${if (usingLocal) "In use now" else "Used at home"} · ${host(localServer)}")
    } else ConnectionStatus.NotSetUp

    SummaryActionRow(
        title = "Navidrome local address",
        icon = Icons.Default.Dns,
        status = status,
        configured = configured,
        onEdit = { editing = true },
        onRemove = { core.saveLocalServer("") },
    )
    if (editing) {
        ConnectionEditorDialog(
            title = "Navidrome local address",
            subtitle = "Stream straight from your server on your Home Wi-Fi.",
            fields = listOf(EditorFieldSpec("Local address", "http://192.168.1.10:4533", keyboard = KeyboardType.Uri, initial = localServer)),
            actionLabel = "Save",
            onDismiss = { editing = false },
        ) { primary, _ ->
            core.testLocalServer(primary[0])
            core.saveLocalServer(primary[0])
        }
    }
}

@Composable
internal fun HomeAssistantSummaryRow() {
    val core = LocalApp.current.core
    var rev by remember { mutableStateOf(0) }
    val ha = remember(rev) { core.cast.homeAssistant }
    val usingLocal by core.cast.haUsingLocal.collectAsState()
    var editing by remember { mutableStateOf(false) }
    val status = if (ha.configured) {
        val h = host(ha.url)
        val detail = when {
            ha.localUrl.isBlank() -> h
            usingLocal -> "$h · using local"
            else -> "$h · local set"
        }
        ConnectionStatus.Connected(detail)
    } else ConnectionStatus.NotSetUp

    SummaryActionRow(
        title = "Home Assistant",
        icon = Icons.Default.Home,
        status = status,
        configured = ha.configured,
        onEdit = { editing = true },
        onRemove = {
            core.cast.saveHomeAssistant("", "")
            core.cast.saveHomeAssistantLocal("")
            rev++
        },
    )
    if (editing) {
        ConnectionEditorDialog(
            title = "Home Assistant",
            subtitle = "Adds Music Assistant speakers and lets you cast away from home.",
            fields = listOf(
                EditorFieldSpec("Public address", "https://home.example.com", keyboard = KeyboardType.Uri, initial = ha.url),
                EditorFieldSpec("Long-lived access token", "Paste token", secret = true, initial = ha.token),
            ),
            localField = EditorFieldSpec("Local address", "http://192.168.1.20:8123", keyboard = KeyboardType.Uri, initial = ha.localUrl),
            help = KeyHelp("Where to get a Home Assistant token", HA_STEPS, "Open Home Assistant") {
                ha.url.ifBlank { null }?.trimEnd('/')?.plus("/profile/security")
            },
            actionLabel = "Connect",
            onDismiss = { editing = false },
        ) { primary, local ->
            core.cast.testHomeAssistant(primary[0], primary[1])
            core.cast.saveHomeAssistant(primary[0], primary[1])
            if (local.isNotBlank()) core.cast.testHomeAssistantLocal(local)
            core.cast.saveHomeAssistantLocal(local)
            rev++
        }
    }
}

@Composable
internal fun AurralSummaryRow(pitchSubtitle: Boolean = false) {
    val app = LocalApp.current
    val core = app.core
    var rev by remember { mutableStateOf(0) }
    val syncRev by core.syncRevision.collectAsState()
    val s = remember(rev, syncRev, app.soulSync) { core.aurralSettings }
    val usingLocal by core.aurralUsingLocal.collectAsState()
    var editing by remember { mutableStateOf(false) }
    val isActive = app.soulSync?.backend == AcquireBackend.AURRAL
    val bothConfigured = remember(rev, syncRev, app.soulSync) { core.soulSyncSettings.configured && s.configured }
    val status = when {
        !s.configured -> ConnectionStatus.NotSetUp
        isActive && app.soulSyncUnavailable -> ConnectionStatus.Failed("Not reachable · ${host(s.url)}")
        else -> {
            val parts = buildList {
                add(host(s.url))
                if (s.localUrl.isNotBlank()) add(if (usingLocal) "using local" else "local set")
                if (bothConfigured) add(if (isActive) "active" else "standby")
            }
            ConnectionStatus.Connected(parts.joinToString(" · "))
        }
    }

    SummaryActionRow(
        title = "Aurral",
        icon = Icons.Default.Explore,
        subtitle = if (pitchSubtitle) "Discover and download music you don't own yet" else null,
        status = status,
        configured = s.configured,
        onEdit = { editing = true },
        onRemove = {
            core.saveAurral("", "")
            core.saveAurralLocal("")
            rev++
        },
    )
    if (editing) {
        ConnectionEditorDialog(
            title = "Aurral",
            subtitle = "Shows releases you don't own yet on artist, album and search pages and lets you download them.",
            fields = listOf(
                EditorFieldSpec("Address", "https://aurral.example.com", keyboard = KeyboardType.Uri, initial = s.url),
                EditorFieldSpec("API key", "API key", secret = true, initial = s.apiKey),
            ),
            localField = EditorFieldSpec("Local address", "http://192.168.1.30:3001", keyboard = KeyboardType.Uri, initial = s.localUrl),
            help = KeyHelp("Where to get an Aurral API key", AURRAL_STEPS),
            actionLabel = "Connect",
            onDismiss = { editing = false },
        ) { primary, local ->
            core.testAurral(primary[0], primary[1])
            core.saveAurral(primary[0], primary[1])
            // Save the optional local address without blocking setup when away from home; recheckDiscover probes it automatically.
            core.saveAurralLocal(local)
            rev++
        }
    }
}

@Composable
internal fun SoulSyncSummaryRow(pitchSubtitle: Boolean = false) {
    val app = LocalApp.current
    val core = app.core
    var rev by remember { mutableStateOf(0) }
    val syncRev by core.syncRevision.collectAsState()
    val s = remember(rev, syncRev, app.soulSync) { core.soulSyncSettings }
    val usingLocal by core.soulSyncUsingLocal.collectAsState()
    var editing by remember { mutableStateOf(false) }
    val isActive = app.soulSync?.backend == AcquireBackend.SOULSYNC
    val bothConfigured = remember(rev, syncRev, app.soulSync) { core.aurralSettings.configured && s.configured }
    val status = when {
        !s.configured -> ConnectionStatus.NotSetUp
        isActive && app.soulSyncUnavailable -> ConnectionStatus.Failed("Not reachable · ${host(s.url)}")
        else -> {
            val parts = buildList {
                add(host(s.url))
                if (s.localUrl.isNotBlank()) add(if (usingLocal) "using local" else "local set")
                if (bothConfigured) add(if (isActive) "active" else "standby")
            }
            ConnectionStatus.Connected(parts.joinToString(" · "))
        }
    }

    SummaryActionRow(
        title = "SoulSync",
        icon = Icons.Default.AutoAwesome,
        subtitle = if (pitchSubtitle) "Find and request music you don't own yet" else null,
        status = status,
        configured = s.configured,
        onEdit = { editing = true },
        onRemove = {
            core.saveSoulSync("", "")
            core.saveSoulSyncLocal("")
            rev++
        },
    )
    if (editing) {
        ConnectionEditorDialog(
            title = "SoulSync",
            subtitle = "Shows releases you don't own yet on artist, album and search pages and lets you request them.",
            fields = listOf(
                EditorFieldSpec("Address", "https://soulsync.example.com", keyboard = KeyboardType.Uri, initial = s.url),
                EditorFieldSpec("Admin API key", "Admin API key", secret = true, initial = s.apiKey),
            ),
            localField = EditorFieldSpec("Local address", "http://192.168.1.30:8008", keyboard = KeyboardType.Uri, initial = s.localUrl),
            help = KeyHelp("Where to get a SoulSync API key", SOULSYNC_STEPS),
            actionLabel = "Connect",
            onDismiss = { editing = false },
        ) { primary, local ->
            core.testSoulSync(primary[0], primary[1])
            core.saveSoulSync(primary[0], primary[1])
            // Save the optional local address without blocking setup when away from home; recheckDiscover probes it automatically.
            core.saveSoulSyncLocal(local)
            rev++
        }
    }
}

@Composable
internal fun SpotifySummaryRow(pitchSubtitle: Boolean = false) {
    val core = LocalApp.current.core
    var rev by remember { mutableStateOf(0) }
    val configured = remember(rev) { core.spotifyConfigured }
    var editing by remember { mutableStateOf(false) }

    SummaryActionRow(
        title = "Spotify",
        icon = Icons.Default.Podcasts,
        subtitle = if (pitchSubtitle) "Share songs and albums as Spotify links" else null,
        status = if (configured) ConnectionStatus.Connected("Connected") else ConnectionStatus.NotSetUp,
        configured = configured,
        onEdit = { editing = true },
        onRemove = {
            core.saveSpotify("", "")
            rev++
        },
    )
    if (editing) {
        ConnectionEditorDialog(
            title = "Spotify",
            subtitle = "Share and open songs and albums as their own Spotify page instead of a search.",
            fields = listOf(
                EditorFieldSpec("Client ID", "From your Spotify app", initial = core.spotifyClientId),
                EditorFieldSpec("Client secret", "From your Spotify app", secret = true, initial = core.spotifyClientSecret),
            ),
            help = KeyHelp("Where to get Spotify keys", SPOTIFY_STEPS, "Open Spotify Dashboard") { SPOTIFY_DASHBOARD },
            actionLabel = "Connect",
            onDismiss = { editing = false },
        ) { primary, _ ->
            core.testSpotify(primary[0], primary[1])
            core.saveSpotify(primary[0], primary[1])
            rev++
        }
    }
}

@Composable
internal fun YouTubeSummaryRow(pitchSubtitle: Boolean = false) {
    val core = LocalApp.current.core
    var rev by remember { mutableStateOf(0) }
    val configured = remember(rev) { core.youTubeConfigured }
    var editing by remember { mutableStateOf(false) }

    SummaryActionRow(
        title = "YouTube Music",
        icon = Icons.Default.PlayCircle,
        subtitle = if (pitchSubtitle) "Share songs and albums as YouTube Music links" else null,
        status = if (configured) ConnectionStatus.Connected("Connected") else ConnectionStatus.NotSetUp,
        configured = configured,
        onEdit = { editing = true },
        onRemove = {
            core.saveYouTube("")
            rev++
        },
    )
    if (editing) {
        ConnectionEditorDialog(
            title = "YouTube Music",
            subtitle = "Share and open songs and albums as their own YouTube Music page instead of a search.",
            fields = listOf(
                EditorFieldSpec("API key", "YouTube Data API v3 key", secret = true, initial = core.youTubeApiKey),
            ),
            help = KeyHelp("Where to get a YouTube API key", YOUTUBE_STEPS, "Open Google Cloud") { YOUTUBE_CONSOLE },
            actionLabel = "Connect",
            onDismiss = { editing = false },
        ) { primary, _ ->
            core.testYouTube(primary[0])
            core.saveYouTube(primary[0])
            rev++
        }
    }
}

private const val HA_STEPS = """1. Open Home Assistant and click your profile (bottom left).
2. Open the Security tab and scroll to Long-lived access tokens.
3. Create a token with any name, and copy it. Home Assistant shows it only once."""
private const val AURRAL_STEPS = """1. Open Aurral and go to Settings → Profile (for your personal API key) or Settings → System (for the admin API key).
2. Reveal and copy the API key."""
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
