package dev.filippo.groove.provider

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class CanonicalIdTest {
    @Test
    fun simpleRoundTrip() {
        val id = CanonicalId("primary", "tr-12345")
        assertEquals("primary:tr-12345", id.encode())
        assertEquals(id, CanonicalId.parse(id.encode()))
    }

    @Test
    fun trickyCharactersRoundTripUnambiguously() {
        val cases = listOf(
            CanonicalId("srv", "urn:mbid:12:34:56"),
            CanonicalId("srv:eu:1", "path/to/track:01"),
            CanonicalId("100%srv", "a%3Ab/c%25d%20e"),
            CanonicalId("home-nas", "🎵/Björk:Jóga%20(Live)"),
            CanonicalId("a:b%c", ":::%%%///"),
            CanonicalId("srv", "   spaces : % / inside   "),
        )
        for (original in cases) {
            val encoded = original.encode()
            assertEquals(1, encoded.count { it == ':' }, "Encoded ID must have exactly one raw ':' separator: $encoded")
            assertEquals(original, CanonicalId.parse(encoded), "Failed round-trip for $original")
        }
    }

    @Test
    fun malformedEncodedStringsReturnNull() {
        val invalid = listOf(
            "",
            "nocolon",
            ":remote",
            "server:",
            ":",
            "a:b:c",
            "srv:bad%",
            "srv:bad%3",
            "srv:bad%ZZ",
            "srv:bad%20",
            "bad%20:remote",
        )
        for (raw in invalid) {
            assertNull(CanonicalId.parse(raw), "Expected null for malformed input '$raw'")
        }
    }

    @Test
    fun emptyPartsAreRejectedAtConstruction() {
        assertFailsWith<IllegalArgumentException> { CanonicalId("", "track-1") }
        assertFailsWith<IllegalArgumentException> { CanonicalId("primary", "") }
    }
}
