package dev.filippo.groove.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.filippo.groove.subsonic.Credentials
import kotlinx.coroutines.launch

/** Sign-in: a frosted card over the ambient backdrop, with a headline beside it on wide screens. */
@Composable
fun LoginScreen(app: AppState) {
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        val wide = maxWidth >= 840.dp
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
            if (wide) Row(Modifier.fillMaxWidth().padding(horizontal = 64.dp, vertical = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 48.dp)) {
                    Kicker("Groove", size = 11.sp)
                    Text("Your library,\neverywhere.", Modifier.padding(top = 28.dp), style = display(64.sp, FontWeight.Black))
                    TitleRule(Modifier.padding(top = 24.dp), width = 64.dp)
                    Text(
                        "Stream your Navidrome collection and pass playback between your computer, phone and other devices without missing a beat.",
                        Modifier.widthIn(max = 420.dp).padding(top = 22.dp), style = body(16.sp, color = Ink.secondary),
                    )
                }
                LoginCard(app, Modifier.widthIn(max = 400.dp))
            } else Column(Modifier.widthIn(max = 440.dp).padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Kicker("Groove", Modifier.padding(start = 6.dp), size = 11.sp)
                LoginCard(app, Modifier)
            }
        }
    }
}

private enum class LoginAuthMode(val label: String) { Password("Password"), ApiKey("API key") }

@Composable
private fun LoginCard(app: AppState, modifier: Modifier) {
    val saved = remember { app.core.savedServer }
    val server = rememberTextFieldState(saved?.url.orEmpty())
    val user = rememberTextFieldState(saved?.username.orEmpty())
    val password = rememberTextFieldState()
    val apiKey = rememberTextFieldState()
    val headers = rememberTextFieldState(saved?.headers.orEmpty())
    var authMode by remember { mutableStateOf(LoginAuthMode.Password) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var showHeaders by remember { mutableStateOf(saved?.headers?.isNotBlank() == true) }
    var fromDevice by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val autofill = LocalAutofillManager.current
    val usingKey = authMode == LoginAuthMode.ApiKey || password.text.trim().startsWith(Credentials.API_KEY_PREFIX)
    val canSubmit = server.text.isNotBlank() && if (authMode == LoginAuthMode.ApiKey) {
        apiKey.text.isNotBlank()
    } else {
        password.text.isNotBlank() && (user.text.isNotBlank() || usingKey)
    }

    Column(modifier.fillMaxWidth().glassCard(radius = 24.dp, shadow = true).padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column {
            Kicker("Sign in")
            Text("Connect to Navidrome", Modifier.padding(top = 8.dp), style = display(30.sp, FontWeight.Black))
        }
        GlassField("Server", server, placeholder = "https://music.example.com", keyboard = KeyboardType.Uri)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LoginAuthMode.entries.forEach { mode ->
                FilterChip(mode.label, authMode == mode) {
                    authMode = mode
                    error = null
                }
            }
        }
        if (authMode == LoginAuthMode.Password) {
            GlassField("Username", user, placeholder = "you", contentType = ContentType.Username)
            GlassField("Password", password, placeholder = "••••••••", secret = true, contentType = ContentType.Password)
        } else {
            GlassField("API key", apiKey, placeholder = Credentials.API_KEY_PREFIX + "…", secret = true)
            Text("Create one in Navidrome → Players → this device. Safer than your password and revocable per device.", style = body(12.sp, color = Ink.secondary))
        }
        Disclosure("Custom headers", showHeaders) { showHeaders = !showHeaders }
        AnimatedVisibility(showHeaders) {
            GlassField("One per line (optional)", headers, placeholder = "Header-Name: value", singleLine = false)
        }
        error?.let { Text(it, style = body(13.sp, FontWeight.Medium, ErrorRed)) }
        AccentButton(if (busy) "Connecting…" else "Connect", Icons.AutoMirrored.Filled.ArrowForward, Modifier.fillMaxWidth(), enabled = canSubmit, busy = busy) {
            val trimmedKey = apiKey.text.toString().trim()
            if (authMode == LoginAuthMode.ApiKey && !trimmedKey.startsWith(Credentials.API_KEY_PREFIX)) {
                error = "Navidrome API keys start with ${Credentials.API_KEY_PREFIX}"
                return@AccentButton
            }
            busy = true
            error = null
            scope.launch {
                try {
                    val parsed = headers.text.lines().mapNotNull { l ->
                        val i = l.indexOf(':')
                        if (i <= 0) null else l.substring(0, i).trim() to l.substring(i + 1).trim()
                    }.toMap()
                    val loginUser = if (authMode == LoginAuthMode.ApiKey) "" else user.text.toString()
                    val loginSecret = if (authMode == LoginAuthMode.ApiKey) trimmedKey else password.text.toString()
                    app.core.login(server.text.toString(), loginUser, loginSecret, parsed)
                    if (authMode == LoginAuthMode.Password) autofill?.commit()
                } catch (e: Exception) {
                    error = e.message ?: "Couldn't connect"
                } finally {
                    busy = false
                }
            }
        }
        RowDivider()
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).tap { fromDevice = !fromDevice }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Default.Devices, null, Modifier.size(18.dp), tint = Ink.secondary)
            Text(SETUP_CODE_LABEL, Modifier.weight(1f), style = body(13.sp, FontWeight.Medium, Ink.secondary))
        }
        AnimatedVisibility(fromDevice) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("On a device that's already set up, open Settings → Devices → Pair a new device, then enter the code it shows. Both need to be on the same network.", style = body(12.sp, color = Ink.secondary))
                JoinWithCode(cancel = false) { fromDevice = false }
            }
        }
    }
}

const val SETUP_CODE_LABEL = "Set up with a code from another device"

/** A small text row with a chevron that turns when open. */
@Composable
internal fun Disclosure(title: String, open: Boolean, onToggle: () -> Unit) {
    val angle by animateFloatAsState(if (open) 90f else 0f, label = "disclosure")
    Row(
        Modifier.clip(RoundedCornerShape(10.dp)).tap(onClick = onToggle).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp).rotate(angle), tint = Ink.secondary)
        Text(title, style = body(13.sp, FontWeight.Medium, Ink.secondary))
    }
}
