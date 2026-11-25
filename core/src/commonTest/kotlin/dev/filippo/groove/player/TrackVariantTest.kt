package dev.filippo.groove.player

import dev.filippo.groove.subsonic.Song
import kotlin.test.Test
import kotlin.test.assertEquals

class TrackVariantTest {
    private fun variants(title: String) = TrackVariant.entries.filter { it.matches(Song("1", title)) }.toSet()

    @Test
    fun recognisesVersionsFromTheTitle() {
        assertEquals(setOf(TrackVariant.LIVE), variants("Yellow (Live at Glastonbury)"))
        assertEquals(setOf(TrackVariant.LIVE), variants("Creep - Live"))
        assertEquals(setOf(TrackVariant.ACOUSTIC), variants("Wonderwall [Acoustic Version]"))
        assertEquals(setOf(TrackVariant.REMIX), variants("Strobe (Club Mix)"))
        assertEquals(setOf(TrackVariant.REMIX), variants("Midnight City - Eric Prydz Remix"))
        assertEquals(setOf(TrackVariant.INSTRUMENTAL), variants("Time (Instrumental)"))
        assertEquals(setOf(TrackVariant.DEMO), variants("Lover, You Should've Come Over (Demo)"))
    }

    @Test
    fun leavesOrdinaryTitlesAlone() {
        assertEquals(emptySet(), variants("Live and Let Die"))
        assertEquals(emptySet(), variants("Live Forever"))
        assertEquals(emptySet(), variants("Remix to Ignition"))
        assertEquals(emptySet(), variants("Song (feat. Olivia Dean)"))
        assertEquals(emptySet(), variants("Demons"))
    }

    @Test
    fun neverFiltersEverythingAway() {
        val songs = listOf(Song("1", "A (Live)"), Song("2", "B (Live)"))
        assertEquals(songs, songs.withoutVariants(setOf(TrackVariant.LIVE)))
        val mixed = songs + Song("3", "C")
        assertEquals(listOf(mixed[2]), mixed.withoutVariants(setOf(TrackVariant.LIVE)))
    }

    @Test
    fun storedSetRoundTrips() {
        val set = setOf(TrackVariant.LIVE, TrackVariant.KARAOKE)
        assertEquals(set, TrackVariant.parse(TrackVariant.format(set)))
        assertEquals(emptySet(), TrackVariant.parse(null))
    }
}
