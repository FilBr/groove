package dev.filippo.groove.setup

/** The optional steps shown once after signing in on a device, in order. */
enum class SetupStep(val title: String, val summary: String) {
    HOME("Home network", "Use your server's local address at home, and say which Wi-Fi is home."),
    SPEAKERS("Speakers", "Play on speakers at home, and through Music Assistant when you're away."),
    DISCOVER("Discover", "Find music that isn't in your library yet."),
    DEVICES("Your devices", "Name this device, move playback between devices, and share settings."),
}
