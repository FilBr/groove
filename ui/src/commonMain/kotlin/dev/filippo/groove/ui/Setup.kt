package dev.filippo.groove.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.filippo.groove.setup.SetupStep

/** A page of the setup flow: one of the steps, then the summary. */
sealed interface SetupPage {
    data class Step(val step: SetupStep) : SetupPage
    data object Done : SetupPage

    companion object {
        val all: List<SetupPage> = SetupStep.entries.map(::Step) + Done
        val first: SetupPage get() = all.first()
    }
}

val SetupPage.previous: SetupPage? get() = SetupPage.all.getOrNull(SetupPage.all.indexOf(this) - 1)
val SetupPage.next: SetupPage? get() = SetupPage.all.getOrNull(SetupPage.all.indexOf(this) + 1)

/** Shown after signing in until setup is finished or put off; every step is optional. */
@Composable
fun SetupScreen(app: AppState) {
    val core = app.core
    val page = app.setupPage
    val hub by core.hub.collectAsState()
    val deviceName = rememberTextFieldState(hub.deviceName)
    fun advance(save: Boolean) {
        if (save && page == SetupPage.Step(SetupStep.DEVICES)) {
            val name = deviceName.text.toString().trim()
            if (name.isNotEmpty() && name != hub.deviceName) core.saveHub(hub.copy(deviceName = name))
        }
        page.next?.let { app.setupPage = it }
    }
    Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.fillMaxSize().widthIn(max = 620.dp)) {
            AnimatedContent(page, Modifier.weight(1f), transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "setup") { p ->
                Column(Modifier.fillMaxSize().verticalScroll(key(p) { rememberScrollState() }).padding(horizontal = 20.dp).padding(top = 28.dp, bottom = 16.dp)) {
                    when (p) {
                        is SetupPage.Step -> StepPage(app, p.step, deviceName)
                        SetupPage.Done -> DonePage(app)
                    }
                }
            }
            SetupFooter(app, page, ::advance)
        }
    }
}

@Composable
private fun StepPage(app: AppState, step: SetupStep, deviceName: TextFieldState) {
    Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
        Column {
            Progress(step)
            Text(step.title, Modifier.padding(top = 18.dp), style = display(40.sp, FontWeight.Black))
            Text(step.summary, Modifier.padding(top = 8.dp), style = body(15.sp, color = Ink.secondary))
            if (remember(step) { app.core.isSetUp(step) }) Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.CheckCircle, null, Modifier.size(18.dp), tint = OkGreen)
                Text("Already set up", style = body(14.sp, FontWeight.SemiBold, OkGreen))
            }
        }
        when (step) {
            SetupStep.HOME -> HomeStep(app)
            SetupStep.SPEAKERS -> SpeakersStep(app)
            SetupStep.DISCOVER -> DiscoverStep(app)
            SetupStep.DEVICES -> DevicesStep(deviceName)
        }
    }
}

/** Four dots and "1 of 4". */
@Composable
private fun Progress(step: SetupStep) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SetupStep.entries.forEach { s ->
            val on = s.ordinal <= step.ordinal
            Box(Modifier.height(6.dp).width(if (s == step) 22.dp else 6.dp).clip(CircleShape).background(if (on) Color.White else Ink.stroke))
        }
        Spacer(Modifier.width(6.dp))
        Kicker("${step.ordinal + 1} of ${SetupStep.entries.size}")
    }
}

@Composable
private fun HomeStep(app: AppState) {
    val wifiName by app.core.wifiName.collectAsState()
    // The Wi-Fi name needs a permission on Android; ask once when the step opens.
    LaunchedEffect(Unit) { if (wifiName == null) app.requestWifiName?.invoke() }
    HomeWifiGroup()
    LocalServerGroup()
}

@Composable
private fun SpeakersStep(app: AppState) {
    LaunchedEffect(Unit) { app.core.cast.refresh() }
    SpeakerListGroup()
    HomeAssistantGroup {
        RowDivider()
        LeavingHomeRow()
    }
}

@Composable
private fun DiscoverStep(app: AppState) {
    val core = app.core
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Expandable("SoulSync", "Releases you don't own yet, ready to request", core.soulSyncSettings.configured) { SoulSyncGroup(title = null) }
        Expandable("Spotify", "Open songs on their own Spotify page", core.spotifyConfigured) { SpotifyGroup(title = null) }
        Expandable("YouTube Music", "Open songs on their own YouTube Music page", core.youTubeConfigured) { YouTubeGroup(title = null) }
    }
}

/** A collapsed row that opens into a service's connection group. */
@Composable
private fun Expandable(title: String, summary: String, connected: Boolean, content: @Composable () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val angle by animateFloatAsState(if (open) 90f else 0f, label = "expand")
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.fillMaxWidth().glassCard(radius = 18.dp).clip(RoundedCornerShape(18.dp)).tap { open = !open }.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = body(16.sp, FontWeight.SemiBold))
                if (connected) StatusLine(Tone.Ok, "Connected", Modifier.padding(top = 4.dp))
                else Text(summary, Modifier.padding(top = 2.dp), style = body(13.sp, color = Ink.secondary))
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, if (open) "Close" else "Open", Modifier.size(22.dp).rotate(angle), tint = Ink.secondary)
        }
        AnimatedVisibility(open) { content() }
    }
}

@Composable
private fun DevicesStep(deviceName: TextFieldState) {
    SettingsGroup("This device", GROOVE_CONNECT_HELP) {
        GroupContent { DeviceNameField(deviceName, save = false) }
    }
    ShareSettingsGroup(full = false)
}

@Composable
private fun DonePage(app: AppState) {
    Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
        Column {
            Kicker("Setup")
            Text("You're all set", Modifier.padding(top = 18.dp), style = display(40.sp, FontWeight.Black))
            Text("Everything here can be changed later in Settings.", Modifier.padding(top = 8.dp), style = body(15.sp, color = Ink.secondary))
        }
        SettingsGroup {
            SetupStep.entries.forEachIndexed { i, step ->
                if (i > 0) RowDivider()
                val done = app.core.isSetUp(step)
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(if (done) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, null, Modifier.size(22.dp), tint = if (done) OkGreen else Ink.tertiary)
                    Column(Modifier.weight(1f)) {
                        Text(step.title, style = body(15.sp, FontWeight.SemiBold))
                        Text(if (done) "Set up" else "Not set up – you can do this in Settings", style = body(13.sp, color = Ink.secondary))
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupFooter(app: AppState, page: SetupPage, advance: (save: Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val previous = page.previous
            if (previous != null) Text(
                "Back", Modifier.clip(RoundedCornerShape(10.dp)).tap { app.setupPage = previous }.padding(horizontal = 6.dp, vertical = 10.dp),
                style = body(14.sp, FontWeight.SemiBold, Ink.secondary),
            )
            Spacer(Modifier.weight(1f))
            if (page is SetupPage.Step) {
                OutlineButton("Skip", null) { advance(false) }
                AccentButton("Continue", Icons.AutoMirrored.Filled.ArrowForward) { advance(true) }
            } else {
                AccentButton("Start listening", Icons.AutoMirrored.Filled.ArrowForward) { app.core.finishSetup() }
            }
        }
        if (page is SetupPage.Step) Text(
            "Set up later", Modifier.padding(top = 6.dp).clip(RoundedCornerShape(10.dp)).tap { app.core.finishSetup() }.padding(horizontal = 10.dp, vertical = 8.dp),
            style = body(13.sp, FontWeight.Medium, Ink.tertiary),
        )
    }
}
