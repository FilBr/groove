package dev.filippo.groove.desktop

import dev.filippo.groove.GrooveCore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Reports the Wi-Fi name to the core every few seconds; null (unknown) when wired or unreadable, so reachability decides. */
fun watchWifi(core: GrooveCore, platform: String) {
    val command = when (platform) {
        "windows" -> listOf("netsh", "wlan", "show", "interfaces")
        "linux" -> listOf("nmcli", "-t", "-f", "active,ssid", "dev", "wifi")
        else -> return
    }
    core.scope.launch {
        while (true) {
            val name = withContext(Dispatchers.IO) { runCatching { parse(platform, run(command)) }.getOrNull() }
            core.wifiChanged(name)
            delay(15_000)
        }
    }
}

private fun run(command: List<String>): String {
    val process = ProcessBuilder(command).redirectErrorStream(true).start()
    val out = process.inputStream.bufferedReader().readText()
    process.waitFor(5, TimeUnit.SECONDS)
    return out
}

internal fun parse(platform: String, output: String): String? = when (platform) {
    // "    SSID                   : Home" (BSSID has its own line); Windows 11 hides it without Location access.
    "windows" -> output.lineSequence().map { it.trim() }
        .firstOrNull { Regex("^SSID\\s*:").containsMatchIn(it) }
        ?.substringAfter(':')?.trim()?.takeIf { it.isNotEmpty() }
    else -> output.lineSequence().firstOrNull { it.startsWith("yes:") }?.removePrefix("yes:")?.takeIf { it.isNotEmpty() }
}
