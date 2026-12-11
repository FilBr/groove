package dev.filippo.groove.android

import androidx.mediarouter.media.MediaRouter
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AndroidPlatformTest {
    @Test
    fun grooveRoutesMapsAllPlatformsToDescriptionsAndDeviceTypes() {
        assertEquals("Groove on Android", GrooveRoutes.platformDescription("android"))
        assertEquals("Groove on iPhone", GrooveRoutes.platformDescription("ios"))
        assertEquals("Groove on iPad", GrooveRoutes.platformDescription("ipados"))
        assertEquals("Groove on Mac", GrooveRoutes.platformDescription("macos"))
        assertEquals("Groove on Windows", GrooveRoutes.platformDescription("windows"))
        assertEquals("Groove on Linux", GrooveRoutes.platformDescription("linux"))
        assertEquals("Groove", GrooveRoutes.platformDescription("unknown"))

        assertEquals(MediaRouter.RouteInfo.DEVICE_TYPE_SMARTPHONE, GrooveRoutes.platformDeviceType("android"))
        assertEquals(MediaRouter.RouteInfo.DEVICE_TYPE_SMARTPHONE, GrooveRoutes.platformDeviceType("ios"))
        assertEquals(MediaRouter.RouteInfo.DEVICE_TYPE_TABLET, GrooveRoutes.platformDeviceType("ipados"))
        assertEquals(MediaRouter.RouteInfo.DEVICE_TYPE_COMPUTER, GrooveRoutes.platformDeviceType("macos"))
        assertEquals(MediaRouter.RouteInfo.DEVICE_TYPE_COMPUTER, GrooveRoutes.platformDeviceType("linux"))

        assertEquals("speaker-living", GrooveRoutes.speaker("living"))
        assertEquals("device-mac1", GrooveRoutes.device("mac1"))
    }

    @Test
    fun carCoverIdValidationRejectsUnsafeIdsAndAcceptsCanonicalIds() {
        assertTrue(CarCoverUri.isValidCoverId("al-123"))
        assertTrue(CarCoverUri.isValidCoverId("srv1:al-123"))
        assertFalse(CarCoverUri.isValidCoverId(null))
        assertFalse(CarCoverUri.isValidCoverId(""))
        assertFalse(CarCoverUri.isValidCoverId("   "))
        assertFalse(CarCoverUri.isValidCoverId("."))
        assertFalse(CarCoverUri.isValidCoverId(".."))
        assertFalse(CarCoverUri.isValidCoverId("bad\u0000id"))
        assertFalse(CarCoverUri.isValidCoverId("a".repeat(513)))
    }

    @Test
    fun coverCacheTrimEvictsOldestJpgsAndKeepsNonJpgs() {
        val dir = Files.createTempDirectory("groove-cover-cache-test").toFile()
        try {
            val files = (1..5).map { i ->
                File(dir, "cover$i.jpg").apply {
                    writeBytes(byteArrayOf(1, 2, 3))
                    setLastModified(1_000L * i)
                }
            }
            val keepOther = File(dir, "readme.txt").apply { writeText("keep") }

            CoverContentProvider.trimCache(dir, maxFiles = 3)

            assertFalse(files[0].exists())
            assertFalse(files[1].exists())
            assertTrue(files[2].exists())
            assertTrue(files[3].exists())
            assertTrue(files[4].exists())
            assertTrue(keepOther.exists())

            assertEquals(64, CoverContentProvider.sha256Hex("srv1:al-42").length)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun coverContentProviderHashesDistinctServerCoverIdsWithoutCollisions() {
        val h1 = CoverContentProvider.sha256Hex("srv1:al-42")
        val h2 = CoverContentProvider.sha256Hex("srv2:al-42")
        assertEquals(64, h1.length)
        assertEquals(64, h2.length)
        assertEquals(h1, CoverContentProvider.sha256Hex("srv1:al-42"))
        assertFalse(h1 == h2)
    }
}
