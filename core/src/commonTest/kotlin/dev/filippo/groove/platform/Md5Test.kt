package dev.filippo.groove.platform

import kotlin.test.Test
import kotlin.test.assertEquals

class Md5Test {
    @Test
    fun knownVectors() {
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", md5Hex(""))
        assertEquals("9e107d9d372bb6826bd81d3542a419d6", md5Hex("The quick brown fox jumps over the lazy dog"))
        assertEquals("57edf4a22be3c955ac49da2e2107b67a", md5Hex("12345678901234567890123456789012345678901234567890123456789012345678901234567890"))
    }
}
