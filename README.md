<p align="center">
  <img src="desktopApp/src/main/resources/groove.png" alt="Groove" width="96" />
</p>

<h1 align="center">Groove</h1>

<p align="center">
  A fast, native, cross-platform music player for self-hosted libraries — built on a shared Kotlin Multiplatform core with native SwiftUI on Apple platforms and Compose Multiplatform on Android, Windows, and Linux.
</p>

<p align="center">
  <img src="docs/screenshots/desktop-home.webp" alt="Groove Desktop — Home & Up Next" width="49%" />
  <img src="docs/screenshots/desktop-now-playing.webp" alt="Groove Desktop — 3-Column Now Playing with Synced Lyrics" width="49%" />
</p>

<details>
<summary><strong>More screenshots — Desktop (Windows &amp; Linux)</strong></summary>
<br />
<p align="center">
  <img src="docs/screenshots/desktop-home.webp" alt="Desktop — Home" width="32%" />
  <img src="docs/screenshots/desktop-artist.webp" alt="Desktop — Artist" width="32%" />
  <img src="docs/screenshots/desktop-now-playing.webp" alt="Desktop — Now Playing" width="32%" />
</p>
</details>

<details>
<summary><strong>More screenshots — iPadOS (Native SwiftUI + Liquid Glass)</strong></summary>
<br />
<p align="center">
  <img src="docs/screenshots/ipados-home.webp" alt="iPadOS — Home" width="32%" />
  <img src="docs/screenshots/ipados-artist.webp" alt="iPadOS — Artist" width="32%" />
  <img src="docs/screenshots/ipados-now-playing.webp" alt="iPadOS — Now Playing" width="32%" />
</p>
</details>

<details>
<summary><strong>More screenshots — iOS (Native SwiftUI + Liquid Glass)</strong></summary>
<br />
<p align="center">
  <img src="docs/screenshots/ios-home.webp" alt="iOS — Home" width="30%" />
  <img src="docs/screenshots/ios-artist.webp" alt="iOS — Artist" width="30%" />
  <img src="docs/screenshots/ios-now-playing.webp" alt="iOS — Now Playing" width="30%" />
</p>
</details>

<details>
<summary><strong>More screenshots — Android (Glass)</strong></summary>
<br />
<p align="center">
  <img src="docs/screenshots/android-home.webp" alt="Android — Home" width="30%" />
  <img src="docs/screenshots/android-artist.webp" alt="Android — Artist" width="30%" />
  <img src="docs/screenshots/android-now-playing.webp" alt="Android — Now Playing" width="30%" />
</p>
</details>

<details>
<summary><strong>More screenshots — Android (Material 3 Expressive)</strong></summary>
<br />
<p align="center">
  <img src="docs/screenshots/android-expressive-home.webp" alt="Android Material 3 Expressive — Home" width="30%" />
  <img src="docs/screenshots/android-expressive-now-playing.webp" alt="Android Material 3 Expressive — Now Playing with Wavy Seek Bar" width="30%" />
  <img src="docs/screenshots/android-expressive-settings.webp" alt="Android Material 3 Expressive — Segmented Settings" width="30%" />
</p>
</details>



## Supported Music Sources

You can connect one server or combine multiple sources into a single unified library (local SQLite + FTS5 search, cross-server artist merging, and quick source filters):

- **OpenSubsonic / Navidrome** (password or API key auth)
- **Jellyfin & Emby** (password or API key auth)
- **Plex** (plex.tv OAuth PIN sign-in + automatic local/remote server discovery)
- **Local device folders** (built-in FLAC / ID3v2 tag reader)
- **WebDAV** & **Lyrion Music Server (LMS)**

## Platforms

All platforms share the same Kotlin Multiplatform core and feature set (unified multi-server library, Continuity, Song Radio, Aurral/SoulSync discovery, synced lyrics, 2/3-column Now Playing on wide screens, offline downloads, and OTP/QR device pairing):

| Platform | UI & Audio Engine | OS Integrations & Packaging |
| --- | --- | --- |
| **macOS** | Native SwiftUI + `AVPlayer` | Keychain, media keys & Now Playing, AirPlay, `.dmg` (Apple Silicon) |
| **iOS & iPadOS** | Native SwiftUI + `AVPlayer` | iOS 26 Liquid Glass, Keychain, AirPlay, Apple CarPlay & SiriKit, unsigned `.ipa` |
| **Android** | Jetpack Compose + Media3 / ExoPlayer | Optional Material 3 Expressive + Material You theme, Predictive Back, Home Screen widget, Android Auto (4-tab visual browse, voice search, Coolwalk), system media output switcher, `.apk` |
| **Windows** | Compose Desktop + bundled `libmpv` | DPAPI credential store, system tray, hardware back/forward mouse buttons, `.exe` installer |
| **Linux** | Compose Desktop + bundled `libmpv` | XDG paths, Freedesktop Secret Service keyring, MPRIS2 D-Bus controls & remote volume, Wayland/X11 tray, `.deb`, AppImage & Flatpak |

## Highlights

- **Spotify-Connect-style Continuity & Remote Volume:** see and control playback and volume on your other Groove devices (including Android hardware volume keys / Media Output Switcher and Linux MPRIS2), hand off full queues cleanly across any music provider without overlap, or cast to DLNA and Music Assistant speakers. Works zero-config on your home LAN via encrypted peer discovery, plus an optional tiny Docker sidecar (`hub/deploy/`) for away-from-home control and E2E-encrypted search history sync across Navidrome/OpenSubsonic, Jellyfin, Emby, Plex, WebDAV, and LMS (behind a reverse proxy or directly on port `8090` for local-IP / Tailscale setups).
- **Gapless Playback, Crossfade & ReplayGain:** true single-deck gapless playback by default, optional equal-power dual-deck crossfading (1–12 s) across every platform, and track/album ReplayGain.
- **Song Radio & Autoplay:** 20-song incremental `AutoRadio` top-up (`getSimilarSongs` / `getSimilarSongs2` / Instant Mix / Sonic Analysis), seamless 1-tap **Start Radio** in Now Playing and every track menu, and configurable tap/double-click behavior.
- **Discovery & Missing Music (Aurral & SoulSync):** browse Discover mixes and New Releases, see tracks missing from your albums and artist discographies, and request missing songs or albums directly from Groove.
- **Synced Lyrics & Full-Window Now Playing:** live synced lyrics across every client, 2- and 3-column Now Playing (Player + Lyrics + Up Next), and drag-reordering / swipe or hover removal in the queue.
- **Offline Downloads, Home-Network Switching & In-App Updates:** download albums and playlists for offline playback, configurable mobile-data bitrate, automatic LAN ↔ public URL switching on home Wi-Fi, and persistent update prompts with in-app downloads on desktop and sideloaded Android.
- **Easy Device Pairing:** 60-second rotating OTP codes + QR code display and native camera scanners (iOS/Android) to sync settings and credentials securely across devices.

## Download & Install

Prebuilt binaries for every release are on the [GitHub Releases](https://github.com/FilBr/groove/releases/latest) page:

- **macOS (Apple Silicon):** Download `Groove-*.dmg`, drag `Groove.app` to Applications. Because the release isn't Apple-notarized yet, run once if Gatekeeper blocks launch:
  ```sh
  xattr -cr /Applications/Groove.app
  ```
- **Android (+ Android Auto):** Install `Groove-*.apk`. To use sideloaded Groove in Android Auto, enable **Unknown sources** inside Android Auto's Developer Settings.
- **Windows:** Run `Groove-*-setup.exe` (bundles audio-only `libmpv-2.dll`).
- **Linux:** Install `Groove-*-amd64.deb` (`sudo apt install ./Groove-*-amd64.deb`), install the Flatpak bundle (`flatpak install --user ./Groove-*-x86_64.flatpak`), or make `Groove-*-x86_64.AppImage` executable and run it (all bundle audio-only `libmpv.so.2`).
- **iOS / iPadOS:** Sideload `Groove-*-ios-unsigned.ipa` with [SideStore](https://sidestore.io/), [AltStore](https://altstore.io/), or TrollStore, or build directly from `iosApp/Groove.xcodeproj` in Xcode.
- **Continuity Sidecar (optional):** Docker image at `ghcr.io/filbr/groove-sidecar` supporting Navidrome/OpenSubsonic, Jellyfin, Emby, Plex, WebDAV, and LMS (reverse proxy or direct local-IP port `8090`) — see [`hub/deploy/README.md`](hub/deploy/README.md).

## Project Layout

| Module | What it is |
|---|---|
| `core` | Kotlin Multiplatform core: music providers, SQLite + FTS5 unified library, player controller, Continuity, AutoRadio, Aurral/SoulSync, CarLibrary, downloads & caches. Exported to Apple as `GrooveCore.xcframework` |
| `GrooveKit` | Shared Swift package (`AppModel`, `AVEngine`, `ImageLoader`, `Palette`, `Theme`) used by `macApp` and `iosApp` |
| `macApp` | Native SwiftUI macOS app |
| `iosApp` | Native SwiftUI iOS / iPadOS + CarPlay app (XcodeGen `project.yml`) |
| `ui` | Shared Compose Multiplatform UI for Android, Windows, and Linux |
| `androidApp` | Android app: ExoPlayer, Media3 `MediaLibraryService`, Android Auto, `CoverContentProvider`, system output routes |
| `desktopApp` | Windows & Linux desktop host: `libmpv` (JNA), XDG paths, Secret Service keyring, MPRIS2, system tray |
| `hub` | Optional Ktor Continuity sidecar (`<server>/groove/`) with multi-provider auth verification |

## Building from Source

Requires JDK 21 (e.g. `export JAVA_HOME=/opt/homebrew/opt/openjdk@21`).

```sh
# macOS release app -> macApp/build/Groove.app
./macApp/build.sh

# Android release APK
./gradlew :androidApp:assembleRelease
# Optional Google Play build (omits sideload-only Android Auto lyrics toggle)
./gradlew :androidApp:bundleRelease -PplayStore=true

# Desktop (Windows / Linux)
./gradlew :desktopApp:run
./gradlew :desktopApp:packageReleaseDeb       # Linux .deb
gradlew.bat :desktopApp:packageMsi            # Windows .msi

# Deterministic offline demo mode (no server needed)
./gradlew :desktopApp:run --args="--demo"
```

## Testing

Run the unified cross-platform verification suite (settings parity, release contracts, core/hub/desktop/Android unit tests, headless Compose UI tests, and `GrooveKit` Swift tests on macOS):

```sh
./scripts/test-all.sh
```

## Contributing

Contributions are welcome! Please read [`CONTRIBUTING.md`](CONTRIBUTING.md) before opening a pull request.

## Supporting Groove

Groove is free and open-source under GPL-3.0 on every platform. Official Apple App Store, TestFlight, CarPlay, and notarized macOS builds require an Apple Developer Program membership ($99/year). If you enjoy Groove and would like to see official App Store / Play Store releases, starring the repo, sharing feedback in Discussions, or sponsoring helps make that possible.

## Licence

Groove is free software under the [GNU General Public License v3.0](LICENSE). Desktop builds bundle `libmpv` (GPL/LGPL).
