package dev.filippo.groove.player

/** Streaming bitrate cap used on metered (cellular) connections; local downloads always play raw. */
enum class StreamQuality(val maxBitRate: Int, val format: String?, val label: String) {
    ORIGINAL(0, null, "Original"),
    HIGH(320, "mp3", "High (320 kbps)"),
    MEDIUM(192, "mp3", "Medium (192 kbps)"),
    LOW(128, "mp3", "Low (128 kbps)"),
}

/** ReplayGain loudness normalisation mode (supported natively by libmpv on desktop). */
enum class ReplayGainMode(val mpvValue: String, val label: String) {
    OFF("no", "Off"),
    TRACK("track", "Track"),
    ALBUM("album", "Album"),
}

/** An OS audio output device selectable on desktop clients. */
data class AudioOutputDevice(val id: String, val label: String)
