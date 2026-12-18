package dev.filippo.groove.continuity

import dev.filippo.groove.provider.ProviderType
import dev.filippo.groove.provider.ServerAuth
import dev.filippo.groove.provider.ServerConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SidecarLinkTest {
    @Test
    fun buildsReverseProxyAndPrivateLocalPortCandidatesSafely() {
        // Public domain uses only <server>/groove (never probes arbitrary public :8090).
        assertEquals(
            listOf("https://music.example.com/groove"),
            sidecarCandidateBases("https://music.example.com"),
        )

        // Pure local-IP / Tailscale setup with non-default port probes both /groove and <host>:8090.
        assertEquals(
            listOf("http://192.168.1.10:8096/groove", "http://192.168.1.10:8090"),
            sidecarCandidateBases("http://192.168.1.10:8096"),
        )
        assertEquals(
            listOf("http://100.64.0.5:4533/groove", "http://100.64.0.5:8090"),
            sidecarCandidateBases("http://100.64.0.5:4533"),
        )

        // Explicit hub URL always wins first.
        assertEquals(
            listOf("https://sidecar.example.com", "https://jellyfin.example.com/groove"),
            sidecarCandidateBases("https://jellyfin.example.com", explicitHubUrl = "https://sidecar.example.com/"),
        )

        assertTrue(isPrivateSidecarHost("192.168.0.12"))
        assertTrue(isPrivateSidecarHost("10.0.0.5"))
        assertTrue(isPrivateSidecarHost("100.96.128.22"))
        assertTrue(isPrivateSidecarHost("nas.local"))
        assertFalse(isPrivateSidecarHost("music.example.com"))
        assertFalse(isPrivateSidecarHost("8.8.8.8"))
    }

    @Test
    fun emitsProviderAuthHeadersForEverySupportedMusicProvider() {
        val jf = sidecarAuthHeaders(
            ServerConfig("jf", "Jellyfin", ProviderType.JELLYFIN, "https://jf.test", username = "alice"),
            ServerAuth.AccessToken("jf-tok"),
        )
        assertEquals("jellyfin", jf["X-Groove-Provider"])
        assertEquals("jf-tok", jf["X-Emby-Token"])

        val emby = sidecarAuthHeaders(
            ServerConfig("emby", "Emby", ProviderType.EMBY, "https://emby.test", username = "alice"),
            ServerAuth.ApiKey("emby-key"),
        )
        assertEquals("emby", emby["X-Groove-Provider"])
        assertEquals("emby-key", emby["X-Emby-Token"])

        val plex = sidecarAuthHeaders(
            ServerConfig("plex", "Plex", ProviderType.PLEX, "https://plex.test", username = "bob"),
            ServerAuth.AccessToken("plex-tok"),
        )
        assertEquals("plex", plex["X-Groove-Provider"])
        assertEquals("plex-tok", plex["X-Plex-Token"])

        val webdav = sidecarAuthHeaders(
            ServerConfig("wd", "WebDAV", ProviderType.WEBDAV, "https://dav.test/music", username = "alice"),
            ServerAuth.Basic("alice", "secret"),
        )
        assertEquals("webdav", webdav["X-Groove-Provider"])
        assertTrue(webdav["X-Groove-Authorization"]?.startsWith("Basic ") == true)

        val lms = sidecarAuthHeaders(
            ServerConfig("lms", "LMS", ProviderType.LMS, "http://192.168.1.5:9000", username = ""),
            ServerAuth.None,
        )
        assertEquals("lms", lms["X-Groove-Provider"])
        assertEquals("lms", lms["X-Groove-User"])
    }
}
