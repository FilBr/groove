package dev.filippo.groove.player

import dev.filippo.groove.subsonic.Song

/** Alternate versions of a track, recognised from the title (e.g. "Song (Live at Wembley)", "Song - Acoustic"). */
enum class TrackVariant(val label: String, private val words: String) {
    LIVE("Live", "live|unplugged"),
    INSTRUMENTAL("Instrumental", "instrumental"),
    REMIX("Remix", "remix|rmx|re-?mix|dub|club mix|extended mix|radio edit"),
    ACOUSTIC("Acoustic", "acoustic"),
    DEMO("Demo", "demo"),
    KARAOKE("Karaoke", "karaoke|backing track");

    private val pattern = Regex("""(?:[(\[]|\s[-–]\s).*\b(?:$words)\b""", RegexOption.IGNORE_CASE)

    fun matches(song: Song): Boolean = pattern.containsMatchIn(song.title)

    companion object {
        fun parse(stored: String?): Set<TrackVariant> =
            stored.orEmpty().split(',').mapNotNull { name -> entries.firstOrNull { it.name == name } }.toSet()

        fun format(variants: Set<TrackVariant>): String? = variants.joinToString(",") { it.name }.ifEmpty { null }
    }
}

/** How album pages and artist top songs show the versions skipped when shuffling. */
enum class VariantDisplay(val label: String) {
    SHOW("Show"),
    DIM("Dim"),
    HIDE("Hide"),
}

/** Songs that aren't one of [excluded]; returns everything when nothing would be left. */
fun List<Song>.withoutVariants(excluded: Set<TrackVariant>): List<Song> {
    if (excluded.isEmpty()) return this
    return filter { song -> excluded.none { it.matches(song) } }.ifEmpty { this }
}
