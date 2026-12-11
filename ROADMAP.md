# Groove — work log & roadmap

Personal Navidrome/OpenSubsonic client: native SwiftUI Mac app, Compose Android + Windows apps on a shared Kotlin core, Continuity hub (Ktor, Docker on the home server), optional SoulSync.

Legend: `[x]` done · `[~]` in progress · `[ ]` to do

## Now

### 0.3.0 release (`release/0.3.0`)

#### Linux desktop client (`feat/linux-client`)
- [x] XDG Base Directory layout (`DesktopPaths`: config, data, cache, runtime, with legacy `~/.groove` fallback)
- [x] Secret Service keyring storage (`org.freedesktop.secrets` via `dbus-java`) behind `SecretBackend` with fallback
- [x] MPRIS2 D-Bus media controls (`org.mpris.MediaPlayer2.groove`) with multi-server cover caching
- [x] Wayland/X11 system tray (`org.kde.StatusNotifierItem` + `com.canonical.dbusmenu`) and close-to-tray
- [x] Linux `libmpv` library search paths, ProGuard rules, `.desktop`/AppStream/Flatpak manifest, `.github/workflows/linux.yml` (`.deb` + AppImage), Linux audio-only `libmpv.so.2` build job, and `"linux"` parity in `settings-spec.json`
- [x] Live Ubuntu 24.04 Docker D-Bus verification: `desktop-file-validate`, `appstreamcli --pedantic`, `libmpv.so.2`, and live `MprisService` passed; fixed `dbus-java` non-generic `Tuple` marshaling in `LinuxTray` and `LinuxKeyring` with `DbusMarshalingTest`, and fixed 4 `actionlint` shellcheck warnings in `libmpv.yml`
- [x] Live Ubuntu 24.04 Docker `.deb` + ProGuard + D-Bus verification: fixed two release-only ProGuard keep gaps (`org.newsclub.**` for `junixsocket` D-Bus and `androidx.sqlite.**` for bundled SQLite JNI on Linux & Windows), built and `dpkg -i`-installed `groove_0.3.0_arm64.deb`, and verified `GrooveCore` SQLite, `LinuxTray` (`StatusNotifierItem` + `dbusmenu` 8-item layout), and `MprisService` live over session D-Bus against `/opt/groove` release JARs
- [ ] **Check (Linux):** visual desktop session (GNOME/KDE) tray + login keyring and GitHub Actions `linux.yml` x86_64 `.deb`/AppImage artifacts

#### Android Auto & shared Car browse tree (`feat/android-auto`)
- [x] Shared offline-aware `CarLibrary` + typed `CarNodeId` in `core` (for both Android Auto and CarPlay)
- [x] Credential-free `CoverContentProvider` (`content://dev.filippo.groove.covers/<id>`) with multi-server canonical cover routing
- [x] `PlaybackService` upgraded to `MediaLibraryService` + `CarBrowser` (browse tree, Google Assistant voice search/play, `isRecent` auto-resume, Repeat/Shuffle/Star actions) and `automotive_app_desc.xml`
- [x] **Check (Android Auto):** verified live on OnePlus 13 + DHU 2.1 — revamped 4-tab visual navigation (inline Home album grids, 1-tap Playlists, Library, Downloads, custom vector icons), fixed A–Z Artists/Albums cutoff (`MAX_PAGE_SIZE = 5000` + chunked pagination), browse-first Artist/Album/Playlist navigation with top Play/Shuffle rows, fixed Artist page scroll-jump, and optional 2-line synced Now Playing lyrics toggle (off by default; omitted in `-PplayStore=true` builds)

#### Multi-server unified library (`feat/multi-server-core` + provider branches)
- [x] Provider abstraction (`MusicProvider`, `ProviderCapabilities`, `CanonicalId`, `ServerConfig`/`ServerAuth`, `ServerManager` with legacy migration) + `OpenSubsonicProvider`
- [x] Local unified SQLite + FTS5 library database (`androidx.sqlite:sqlite-bundled:2.7.1`, `LibraryDatabase`, `LibraryRepository` with cross-server artist merging & `SourceFilter`, `LibrarySync`)
- [x] Multi-server routing across playback (`AVEngine`, `ExoEngine`, `MpvEngine` per-item headers), downloads, `SongCache`, `ScrobbleQueue`, `AutoRadio`, casting (DLNA + Music Assistant URIs), `SettingsSync`, and `hub` (`JellyfinVerifier`, `PlexVerifier`, `CompositeVerifier`)
- [x] Music Sources management UI under Settings (all 7 provider types with Password / API key switcher across Compose, macOS, and iOS) and quick Source Filter chips in Compose and macOS
- [x] Jellyfin and Emby provider (`feat/provider-jellyfin`): password and API key auth, non-admin 403 fallback, paginated/incremental sync, universal and offset-tick streaming, lyrics, favourites, scrobbling, similar songs, playlists
- [x] Live real-server IT fixes (Navidrome `0.65.0`, Jellyfin `12.4.0`, Local folder, live `hub`): fixed `JellyfinVerifier` `Authorization: MediaBrowser Token="..."` header for Jellyfin 12.4.0, fixed `JellyfinProvider` `UserData` cursor invalidation on star/scrobble, and fixed two-pass MBID + normalized-name artist merging in `LibraryRepository`
- [x] Plex provider (`feat/provider-plex`): plex.tv OAuth PIN sign-in, server discovery, local/remote URL selection, paginated sync, direct/transcoded/offset streaming, LRC lyrics, ratings, timeline scrobbling, Sonic Analysis similar tracks, playlists
- [x] Local device files, WebDAV, and Lyrion Music Server providers (`feat/provider-local-webdav-lms`): pure-Kotlin FLAC/ID3v2 `AudioTagReader`, LMS JSON-RPC, WebDAV `PROPFIND` + Range tag reads, KMP `LocalFileScanner` (JVM/Android + `appleMain` macOS/iOS), local-only Continuity handoff protection

#### Native SwiftUI iOS / iPadOS client, CarPlay & cross-platform polish (`feat/ios-carplay` + follow-ups)
- [x] Expand `core` KMP targets (`iosArm64`, `iosSimulatorArm64`, `appleMain`) in `GrooveCore.xcframework`
- [x] Extract shared Apple Swift package (`GrooveKit`) from `macApp` for macOS + iOS/iPadOS
- [x] Native SwiftUI iOS & iPadOS app (`iosApp/` via XcodeGen `project.yml`) with full `Info.plist` keys, background audio, Now Playing, AirPlay, Keychain, and `settings-spec.json` `"ios"` parity
- [x] Native iOS 26 Liquid Glass `TabView` (detached Search orb + `.tabViewBottomAccessory`) on iPhone and Liquid Glass floating bottom menu bar on iPadOS with full-height Up Next sidebar, compact Now Playing pill + sibling live Lyrics Preview capsule, macOS-matched queue list styling (frosted fallback on iOS 18); fixed `DefaultsStore` / `Appearance` AB-BA deadlock during device pairing, `GlassCard` shadow bleed on iOS, and replaced live iOS `MeshGradient` `.repeatForever` animation with Core Animation `AmbientUIView`
- [x] OTP 60s rotating pairing codes (10s grace window, pairing stays open until stopped or paired) + pure-Kotlin ISO/IEC 18004 QR encoder/decoder (`QrCode`, `QrDecoder`), live QR display across all platforms, and native camera QR scanners on iOS/iPadOS (`AVCaptureSession`) and Android (`Camera2`)
- [x] Full-window 2-column (Player + Full Lyrics) and 3-column (+ simultaneous Up Next Queue) Now Playing across iPadOS, macOS, and Compose wide layouts (Windows, Linux, Android tablets), audio quality badge + Favourite toggle across all platforms, macOS `DevicePicker` popover with `AVRoutePickerView` AirPlay, iPhone/iPad platform icons/labels across all clients, `Flow.jpg` + 2×2 `MixCollageView` on iOS/iPadOS, non-square cover art clipping fix, queue drag-reordering + removal across all platforms (touchscreen swipe-to-remove on iOS/iPadOS/Android, desktop hover `×` + right-click removal on macOS/Windows/Linux, and dragging ahead of or out of Now Playing hands over playback), and consistent 20-song `AutoRadio` top-up + `"Start Radio"` song radio across all clients
- [x] Guardrail in `macApp/build.sh` refusing silent ad-hoc signing fallback when no `Apple Development` identity is found
- [x] Apple CarPlay scene (`CPTemplateApplicationSceneDelegate` backed by `core.carLibrary`) and SiriKit `INPlayMediaIntent`
- [ ] **Check (iOS / CarPlay):** physical iPhone/iPad device run and Xcode CarPlay Simulator (physical car head unit requires Apple `com.apple.developer.carplay-audio` entitlement)
- [x] **Cross-platform testing & CI:** `scripts/check-contracts.py` (5-platform version parity, `Info.plist`/`project.yml`/Android manifest validation, SwiftUI/Compose footgun guards), `GrooveKitTests` (`swift test`: `DefaultsStore` deadlock regression, `Palette`, `Appearance`, `GrooveCore` queue handover), headless Compose UI tests (`:ui:desktopTest` via `ImageComposeScene`: `QueuePane` swipe-remove/move, `LoginScreen`, `NowPlayingScreen`, 2/3-col `WideLayout`, all 7 `SettingsPageScreen`s, `DemoLibraryUiTest`), deterministic `--demo` / `-GrooveDemoMode YES` fixture mode (`DemoFixtures`) across Apple & Desktop, live iOS/iPadOS `GrooveUITests` (XCUITest on iPad Simulator), repeatable live Docker IT script (`scripts/it-live-servers.sh`), unified `scripts/test-all.sh`, and `.github/workflows/ci.yml`

#### Aurral discovery & acquisition (`feat/aurral`)
- [x] `AcquireClient` abstraction + `AurralClient` (`X-Api-Key`, MusicBrainz catalog/search, selective track & full-album requests, Discover shelves, offline cache, Settings UI & sync parity across all 5 platforms); fixed off-LAN local-URL setup timeout, multi-step `findAlbum` + wrapped-track parsing, and single-song `AutoRadio` queue switching race

### Mac resource usage (target: Feishin + mpv ≈ 14% CPU playing, ~0% paused)

- [x] Lyric preview `TimelineView` re-laid out the whole window 4×/s → replaced with `lyricLine` that changes only when the line does (paused: 55% → 0.1% in release)
- [x] Ambient mesh moved to Core Animation (pre-rendered frames, CA cross-fades and drift)
- [x] `now` only republished when something other than the position changes; Now Playing info only updated on real changes or seeks
- [x] Animated `symbolEffect` waveform on the playing track row cost ~50% CPU → replaced with a Core Animation equaliser (`EqualizerIcon`)
- [x] Result: paused ≈ 0.1%, playing ≈ 2% baseline with short bursts from FLAC decoding/streaming (~3–8% average) vs Feishin + mpv ≈ 14%

- Rule of thumb: no `TimelineView`, `symbolEffect` or `repeatForever` SwiftUI animations in always-visible views; use Core Animation layers instead

- [x] Scroll benchmark (`GROOVE_BENCH=albums|artists|home|album|playlist`, `macApp/bench.sh`): scrolls the page at 2400 pt/s for 8 s and logs frames, hitches and CPU. Near full-screen at 120 Hz, before → after: albums 500 → 958/960 frames, playlist 236 → 957/960
- [x] Ambient drift and cross-fades capped at 12 fps: each frame recomposited the whole window (WindowServer idle 45% → 16%)
- [x] Per-tile `.onHover` was the main grid cost, and hover churned while content scrolled under a still pointer. Grids now use `TileRows` (rows in a LazyVStack, lighter than LazyVGrid) and `TileShelf`, each with one hover tracker that ignores scroll-only hover changes
- [x] Tiles open pages through a shared `Router` instead of a `NavigationLink` each; the hover shadow is only drawn while hovered
- [x] Track lists: one hover tracker per list; favourite, rating and artist/album links only become interactive on the hovered row
- [x] Covers: memory-cached covers show on the first frame (no second render pass); disk-cache hits no longer fade in; decoding runs concurrently instead of on the loader actor; track lists prefetch their thumbnails
- [x] SoulSync tiles (artist discography, search "Not in your library") moved to `TileRows` with one hover tracker and the shared `Router`
- [x] Shimmer skeletons: every use is replaced by content once it loads, so their `repeatForever` animation goes with them
- [x] Verified: scrolling now feels smooth on real pages (user: still smooth)
- [x] Re-measured after recent features (Nov 26): playing 4.8% (mostly FLAC decoding), paused 0.5%, 190 MB after 2 h of use. Paused costs were Continuity polling every 3 s even with the window hidden (the Mac never set `foreground`) and URLSession writing every poll to its disk cache
- [x] Mac sets `foreground` from window occlusion (hidden/minimized: slower polls, idle after 10 min paused); visible but not frontmost polls every 5 s instead of 3; `URLCache.shared` has no disk cache; the ambient drift freezes while paused. Paused now 0.15%

- [x] Mac rail magnification was laggy and pushed icons off the top: now only the hovered item grows and takes real space, so rows below shift down and nothing leaves the view; no per-pointer-move redraws
- [x] Rail hover checked: feels a lot better

### Android redesign (match the Mac identity)

- [x] New `ui/.../Theme.kt` (colours, type, glass cards, buttons, chips, skeletons, loaders)
- [x] Palette from cover art (expect/actual, coil3 bitmap) + ambient gradient backdrop
- [x] Components: Cover with auth headers, AlbumTile, TrackList
- [x] Screens: Login, Home, Library, Album/Playlist, Artist, Search, Settings (Continuity, SoulSync)
- [x] Player: mini player, full-screen now playing with lyrics + queue, device picker
- [x] Bottom nav (phone) and wide layout (desktop); edge-to-edge (drop `systemBarsPadding`)
- [x] Bundled serif (Source Serif 4 Display) — OxygenOS maps generic serif to a sans
- [x] Login: password-manager autofill (state-based fields + content types, commit on success); extra headers hidden behind "Advanced"
- [x] Glass cards without elevation shadow (shadow bled through the translucent fill on Android)
- [ ] Screenshot review past login (needs the user to sign in on the phone)
- [x] Better landscape mode on phones (wider than tall, under 560dp high): frosted tab rail on the side instead of the bottom bar, mini player under the content (capped width), Now Playing with the cover/lyrics/queue on the left and the controls on the right; grids and album headers already follow the width
- [x] **Verified:** rotate the phone: tabs on the left, Now Playing side by side, nothing hidden behind the camera cutout or navigation bar
- [x] Show the playback device on the lock screen / media notification: "Artist · On Living Room" for cast speakers as well as other Groove devices (before, only other Groove devices)
- [ ] **Check:** cast to the Living Room and look at the lock screen
- [x] Groove devices and speakers in Android's media output switcher (`GrooveRouteService`, an androidx MediaRouteProviderService exposed as MediaRoute2ProviderService, plus `MediaTransferReceiver` and output switcher params): picking one casts / hands off, "This phone" brings it back, the speaker's volume follows the system slider; switching inside the app selects the matching route so the chip stays right
- [x] Verified: the output chip lists speakers and Groove devices; speaker ↔ phone is instant
- [x] Fix: picking a device made the others vanish from the switcher (now a dynamic session listing every other device as transferable; switching device → device happens within the session)
- [x] Fix: MacBook → Living Room left the Mac playing a few seconds (it checked for commands every 5 s). The open output picker, and the minute after a switch made there, now count as using the app (other devices check every second); a device playing while others are online checks every 2 s instead of 5
- [x] Fix: the output chip kept saying the phone's "Speaker" after picking the MacBook. SystemUI names the chip from the media session, so while playing elsewhere the session now reports remote playback tied to the system routing session (`DeviceInfo.routingControllerId`). In-app switches move the system session through the framework `MediaRouter2` (`SystemRoutes`; the androidx router doesn't see the app's own routes), waiting 8 s after a pick in the system picker so they don't fight
- [x] Fix: pulling playback from another device (to this phone or a speaker) overlapped both for a moment. Now "release" goes first, the new device waits until the old one reports paused (checked every 250 ms, up to 3 s) and starts where it actually stopped: a short gap instead of an overlap
- [x] Verified: phone → MacBook → Living Room → phone without overlap; the chip names the device each time, also after switching inside the app

- Note: the `ui` module doesn't compile until App.kt/AppState.kt are rewritten

### Windows screens look like the Mac

Compose wide layout (≥840dp: Windows, also Android tablets) rebuilt to mirror the Mac app.

- [x] Shell: Mac-style sidebar (Home, Discover, Library → Albums/Artists/Playlists, your playlists with covers; collapses to a rail; Settings at the bottom), top bar with back and the centred "What do you want to play?" search (Ctrl+F), browser-style history (Ctrl+[ / Ctrl+], Alt+←/→), Mac player bar with lyrics preview, autoplay, queue, devices and a volume popup, queue slide-over, lyrics card
- [x] Mouse back/forward buttons (e.g. Logitech side buttons) move through the same history
- [ ] Check on the PC: Logitech side buttons, volume popup, device menu, sidebar collapse
- [ ] Rail tooltips with names when the sidebar is collapsed; hand-reorder of sidebar playlists (Mac has both)
- [ ] Home: Made for you, New releases, Shuffle all pill
- [ ] Library grids with fixed-size tiles
- [ ] Album / Playlist pages
- [ ] Artist page: bio, genre tags, Fans also like
- [x] Search dropdown like the Mac: recent searches before typing, top artists/songs/albums/playlists while typing, arrow keys + Enter, "Show all results" opens the full page, Esc / click outside / Back closes it; typing on the results page updates it live
- [ ] Search results page in the Mac style
- [ ] Check on the PC: search dropdown (typing, arrows, Enter, Esc, click outside)
- [ ] Check Android phone/tablet layouts still work

## Roadmap

### In-app updater

- [ ] In-app updates on every platform (like NuvioTV on Android): check the latest GitHub release, download, install. Blocked on the source: the repo is private, so it needs either a user-supplied read-only GitHub token (encrypted, synced, removable), a public repo, or a public releases-only repo. Undecided
- [ ] Install flow undecided: "ask, then install" (check at launch and daily, banner + Settings entry, one click) vs "download quietly, then Restart to update". Android: APK + PackageInstaller (`REQUEST_INSTALL_PACKAGES`, user confirms). Windows: msi + `msiexec`, quit. Mac: dmg, replace the app bundle, relaunch

### Casting & home network (high priority)

- [x] Per-network server address: optional local URL (Settings → Home network / Mac Settings → Network), used whenever it answers a ping; re-checked on network change and every 2 min; queue stream URLs swap over (playing song restarts in place when leaving home). Reachability instead of SSID, so no location permission
- [ ] Try the local address at home: set it in Settings on each device and confirm the status line says "Connected through the local address"
- [x] Casting core (`core/.../cast/`): `SwitchingEngine` moves the queue, index, position and repeat between this device's engine and a speaker; Continuity, the notification and remotes are unchanged (the session plays "on" this device, through the speaker)
- [x] ~~Direct Music Assistant route (MA URL + token)~~ removed: Music Assistant is reached only through Home Assistant (local or public address); songs are queued as `opensubsonic://track/<id>` so MA fetches from Navidrome itself
- [x] ~~Direct DLNA route~~ removed once casting via HA worked: SSDP discovery (renderers seen once are remembered and re-checked over HTTP if multicast replies are blocked), AVTransport SetAVTransportURI/Play/Pause/Seek with DIDL-Lite metadata, SetNextAVTransportURI for gapless (falls back to advancing on STOPPED)
- [x] ~~In-app relay for DLNA~~ removed with DLNA: Navidrome is HTTPS-only and off-site, so a tiny HTTP server re-serves each stream on the LAN (Range, DLNA headers); the server's own URL is used directly when it's plain http
- [x] Device picker integration: "Speakers" section under the Continuity devices (Mac player bar + Playback › Play On; Compose device sheet); "Playing on Living Room" labels; choosing a device stops the cast
- [x] Android holds a wake lock + Wi-Fi lock while a speaker plays (ExoPlayer is idle then, so nothing else keeps the polling awake)
- [x] Tests: HA command sequence (mock)
- [ ] **Check:** Mac — the player bar's speaker menu lists "Living Room · Music Assistant"; play on it, then pause, seek, skip, let a song end, and switch back to This Mac
- [ ] **Check:** Android — same from the device sheet, with the screen off for a few songs
- [x] Speaker volume while casting: Mac volume control drives the speaker; Android volume keys / system panel control it (media session as remote playback, 2% steps) plus a drag-only slider in the device sheet; HA `media_player.volume_set`, latest value only while dragging; increases capped at +15 per step so a stray click can't blast it; never changed automatically
- [ ] **Check:** speaker volume from the Mac control and the phone's volume keys
- [x] Home Wi-Fi: optional list of Wi-Fi names (Mac Settings → Network, Compose Settings → Home network, "Add <current Wi-Fi>"); on them the local address is used (after a ping), elsewhere the public one; falls back to "wherever it answers" when the name can't be read. Mac reads it via CoreWLAN (needs Location), Android via the network callback (needs Location; redacted in the background, so falls back then)
- [x] Speaker keeps playing when the app quits and is picked up again on the next launch (remembered `castActive`; matches the speaker's current track to the restored queue by the Navidrome id in MA's provider mappings, since MA reports `library://track/<n>`). Verified: Mac relaunch re-attached to Living Room
- [x] **Check:** cast, quit/relaunch the Mac app → the receiver keeps playing and the app shows "Playing on Living Room" with working controls
- [x] Music Assistant away from home through Home Assistant's public URL (Settings → Speakers: HA URL + long-lived token). MA players come from HA's media players (`mass_player_type`); `music_assistant.play_media` (replace / add / replace_next with the queue from the current song on), `get_queue` for the current index, media_player actions for play/pause/seek/next/volume/repeat; the Yamaha is listed once, via MA
- [x] Casting through HA confirmed at home (Mac → Living Room)
- [x] **Check:** cast to Living Room over mobile data (phone off Wi-Fi): works (2 Dec); the handover is a little slow, acceptable for MA
- [x] Direct DLNA and the in-app relay removed: Music Assistant via HA is the only casting route
- [x] DLNA brought back (rewritten; the first version was never committed) as the at-home route, with MA via HA as the fallback: MA's positions lag and it can't start mid-track. SSDP via ktor-network UDP in common code (no per-platform code) + remembered description URLs; a speaker known to both is listed once ("Music Assistant · DLNA at home"); DLNA is used whenever Navidrome's plain-http local address is active, so no relay is needed; DLNA-only speakers (e.g. Home TV) work at home only
- [x] DLNA engine: Seek before Play where the renderer allows it (else muted until the seek lands), gapless via SetNextAVTransportURI, end-of-song fallback, repeat, renderer's own position, exact stop position on hand-back, volume via RenderingControl, re-attach (`castRoute`)
- [x] Bug: seeking and resuming on the receiver restarted the song (the receiver refused Seek before Play too). The DIDL now marks the stream as range-seekable (`DLNA.ORG_OP=01`); if a resume/seek still lands >3 s off, the engine seeks again and logs it
- [ ] Bug: with only the DIDL flag the receiver answered "Seek mode not supported", then hung at the seek target. In-app relay back (`StreamRelay`, common code on ktor-network, fixed port 47870): the receiver streams through the app, which passes Range on to Navidrome and adds `contentFeatures.dlna.org` / `transferMode.dlna.org` / `Accept-Ranges`; logs each request's method and range. Test: real socket vs. a mock Navidrome
- [x] The relay headers didn't help either: the RX-V4A never sends Range (it Seeks internally, then stalls). Seeking, resuming and mid-song starts now load a fresh stream that starts there (Navidrome `timeOffset`, transcoded to MP3 320 for that song only); position = stream start + renderer RelTime. Next song starts as the original file again
- [x] **Check:** seek and pause/resume on Living Room from the Mac and the phone (2 Dec, DLNA): phone pause/resume/next/seek and Mac pause/resume/next all matched the speaker (stream start + RelTime) to within a second; Mac seek not clicked (same shared engine as the phone)
- [x] Play-on menu tidied (Mac picker + menu bar, Android sheet): "This Mac" always first under Play On (no more jumping to Speakers when no other device is online); speakers by name only; no "Look Again" entry: the Mac refreshes as the pointer reaches the button (at most every 15 s), Android on open; Mac Settings uses a refresh icon. Route details ("DLNA at home, Music Assistant away" / "DLNA, at home only") stay in Settings → Speakers
- [x] Hide speakers from Play On (Settings → Speakers: Mac toggles, Android chips); saved as `castHidden` (id + name), hidden ones stay listed in Settings even when not found so they can be shown again; a hidden speaker that's playing stays in Play On
- [x] Bug (Android): "Add current Wi-Fi" did nothing behind a VPN: the default network is the VPN (no WifiInfo), so the name is now read from WifiManager as a fallback; also re-read on every return to the foreground
- [x] Android used 98% of GPU work while in the foreground: the ambient drift animated every frame (120 Hz) under the haze blur, so the frosted bars re-blurred constantly. The drift is now stepped every 160 ms, and the equaliser steps at ~15 fps and stops when paused. Idle on Home: ~2 frames/s instead of 120
- [x] Android resource use (release build, OnePlus 13): paused with the app open 11.5% → 1% CPU and no frames (the drift now stops while paused, behind the full player, and with the screen off); playing with the app open ~14% of one core (drift stepped every 320 ms); playing with the screen off ~6% and no frames (the activity stays resumed with the screen off when there's no secure lock screen, so the app now also watches screen on/off and stops position tickers and the equaliser)
- [ ] Android: use the release build for daily use (debug Compose is several times heavier)
- [x] **Check:** cast mid-song to Living Room at home → no 0:00 blip; switch back → the Mac continues exactly where the receiver stopped; let a song end (2 Dec, DLNA: Mac back at 88.0 s vs speaker 1:28, phone 18.0 s vs 0:18; songs advanced on their own)
- [x] **Check:** speaker volume over DLNA from the Mac and the phone (2 Dec). Mac: 40/50/45 from the slider landed exactly, and 43 set on the speaker showed on the Mac. Phone: each volume key sent one `SetVolume` and the receiver followed (37 → 38 → 40 → 38 → 36; the first step rounds onto the phone's 2-point steps). Mac seek over DLNA verified too (70% → stream from 92 s, speaker matched the bar)
- [x] Bug: after another device took over, a casting Mac kept its speaker. It only paused through the player, stayed on "Living Room" and kept polling; when the phone then cast the same song there, the Mac took the stream for its own and paused it ("Pause action failed": pausing an already paused Yamaha fails). Now "release", "taken over" and hand-offs go through `stopHere`, which stops casting (`stopCasting(resume = false)`: one pause, read where it stopped, back to a paused local player). `DlnaEngine.stop()` only pauses a playing renderer. Covered by `GrooveContinuityTest.handOffAndControlOverTheHomeNetworkAlone` (fails with the old `player.pause()` calls). Verified once: the Mac let go and the phone's cast kept playing ~15 s
- [x] Bug: phone casting (paused) to Living Room → "Play on" the Mac: a few seconds after the phone let go, the speaker resumed the phone's stream, so both played. The DLNA trace showed the phone sending a second `Pause` right after `stopCasting`: `SwitchingEngine.switchTo` always pauses the previous engine, and the Yamaha treats Pause on a paused stream as resume. Every DLNA pause now goes through `pauseIfPlaying` (checks `GetTransportInfo` first). Covered by `CastTest.dlnaStartsMidSongFromAnOffsetStream` (fake renderer toggles like the Yamaha; fails with 3 Pauses without the guard). Verified 2 Dec: the speaker stayed paused 40 s after the hand-over. Non-`Get` DLNA commands are logged (`GrooveCast DLNA <UTC> → …`)
- [x] Bug: a phone casting over DLNA that left Wi-Fi kept saying "Playing on Living Room" (time frozen) while the speaker played out its buffer and stopped at the next song, which lives on the phone's relay. Leaving home ran `refreshUrls(restartCurrent = true)` into the DLNA engine (hence "No network route"). Now `CastManager.leftHome()` moves a DLNA cast to Music Assistant at the current position with public-address URLs; a DLNA-only speaker comes back here paused with "only reachable on the home network" (not yet tried on a device)
- [x] A receiver busy with a DLNA stream ignores Music Assistant (stays on its DLNA input; checked with a test stream). Before the move, `HomeAssistantEngine(takeSpeaker = true)` finds the speaker's own HA media player (same device name and model as the MA player, e.g. `media_player.yamaha_amp` from MusicCast, via `/api/template`) and selects its AirPlay input; MusicCast `media_stop` doesn't stop DLNA. Just after the switch MA audibly played 0:00 before the seek (heard twice: load-then-seek, then the MA-muted start, whose mute the new stream drops), so the receiver's own mute is held through the start plus 2 s of AirPlay latency. Covered by `CastTest.homeAssistantTakesASpeakerBusyWithDlnaByMovingItsInputFirst` (fails without the switch or the receiver mute)
- [x] Setting "Leaving home" (Speakers; synced as `castLeavingHome`, default not stored): **Pause and bring it here** (default) or **Keep playing on the speaker** (the Music Assistant move above). Pausing also moves an MA speaker's input to AirPlay through HA, since DLNA can't reach it any more; verified 2 Dec: receiver stopped 2 s after Wi-Fi off, phone paused at the same spot. DLNA-only speakers pause either way
- [x] Checked by ear 2 Dec: "Keep playing" after the receiver-mute change: silent ~10 s gap, then the same song from the same spot, no 0:00; pause matched
- [ ] Check: the "Left the home network…" message actually shows on the phone (only seen in the log)
- [x] Checked 2 Dec: Wi-Fi → mobile data → Wi-Fi with "Keep playing" (receiver timer continuous across the return and into the next song; a new cast afterwards went via DLNA). Decided: the cast stays on Music Assistant when Wi-Fi returns (no second gap; only the upcoming songs are re-sent), and any new cast from home, on any device, picks DLNA again (`engineFor` decides per cast; `castRoute` only matters when reattaching after a restart)
- [ ] Bug: an earlier `svc wifi enable` after a test didn't take, and around 23:19 the Living Room started playing on its own through MA (phone session PLAYING, mini bar showing a different song). Cause unknown; logs were cleared
- [ ] Check: a Mac casting over DLNA that leaves Wi-Fi (same `probeLocal` path), and a DLNA-only speaker (Home TV) when the phone leaves
- [ ] Bug: casting from the phone while the Mac holds the session plays the phone's old song for ~3 s (`playing from 133s`), then the Mac's (`from 208s`): `castTo` starts before the pulled session has landed
- [ ] After a long run of DLNA/MA switching, MA on the Living Room got stuck (`media_play` timed out, receiver API briefly unresponsive); it recovered on its own a few minutes later. Watch for it
- [x] Start casts at the volume last used for casting on that speaker (never louder): `CastManager.rememberVolume` (`castRememberVolume`, synced, default on) saves the last Groove-set level per speaker and caps a speaker down to it on a fresh cast start (Settings → Home & Speakers → Remember speaker volume)
- [x] Bug: Mac position fell behind the receiver while casting via HA, and switching back to the Mac restarted the song at 0:00. HA's `media_position` lags (stayed 0 after a seek, 4 s while MA was at 9 s); the position now comes from MA's queue `elapsed_time` (HA's only as fallback), keeping the running position when within 1.5 s
- [x] Switching back from a speaker now pauses it first, reads where it actually stopped from MA's queue (up to 3 s), and resumes there; handing over to another device waits for this too
- [x] Bug (MA route): switching back landed ~5 s behind the receiver. Not reproduced on 2 Dec over mobile data: MA's stop position matched Groove's estimate (115.0 vs 115.15 s) and it sounded right by ear
- [x] Starting mid-track on a speaker briefly played 0:00 before the seek (MA can't start at an offset): the speaker is now muted until the seek lands, if it supports mute
- [x] MA route blipped 0:00 when casting mid-song: the mute was sent after `play_media`, and the position poll showed MA's 0:00 before the seek landed. It now mutes first, then plays, seeks and unmutes, and ignores positions until the seek lands. Confirmed by ear on mobile data (2 Dec: "sounded like the song just started in the correct spot"). A later cast still let the first second through (the Yamaha drops the mute when a new stream starts)
- [x] MA mid-song start without any 0:00: clear the queue, `play_media` with `enqueue: add` (loads without playing), then `media_seek`, which starts MA's stream at that position. Falls back to the muted start (mute, confirm, play, re-mute if dropped, seek, unmute) if the seek is refused. Confirmed by ear (2 Dec: "started from the right spot"). Covered by `CastTest.homeAssistantStartsMidSongByLoadingThenSeeking` / `homeAssistantFallsBackToAMutedStartWhenSeekNeedsPlayback`
- [x] The position shown while a cast starts no longer runs ahead and jumps back 3–4 s: the in-app player, the Android media session and the HA engine all hold still while the engine is buffering, and the HA engine reads the speaker's real position as soon as the start lands. Verified on DLNA at home (held at 1:07, then counted on); not yet watched on an MA cast Verified on the phone over mobile data (2 Dec): MA started at 1:55 with no jump back, the shown time stayed within 1 s of MA's queue position through a song change, and the receiver paused at 51 s with the phone at 0:50–0:51
- [ ] Maybe (backup, undecided): DLNA on any network, e.g. a friend's TV. Every DLNA stream already goes through `StreamRelay`, so the "Navidrome's plain-http local address" requirement (`dlnaUsable()`) could go; the device would then carry the stream (battery, mobile data, must stay awake)
- [ ] **Check:** Mac position stays in sync with the receiver over a whole song, and switching back to the Mac resumes at the same spot; then remove the `GrooveCast HA position` / `GrooveCast reattach:` traces
- [x] Home Assistant local address: used on the home Wi-Fi (same list as Navidrome) when it answers, public URL elsewhere; re-checked on Wi-Fi/network changes and followed mid-cast
- [ ] **Check:** HA local `http://192.168.1.40:8123` at home ("Now: local address"), public on mobile data
- [x] Settings reorganised: "Home network" holds the home Wi-Fi list plus one local-address block each for Navidrome and Home Assistant (own Save / Test / Remove and "Now: local/public address"); "Speakers" holds only Home Assistant's public URL + token and the speaker list. Android/desktop Settings is a menu of sections (Server, Home network, Speakers, Playback, Storage, Devices, SoulSync), each opening its own page with back navigation
- [ ] **Check:** walk through the new Settings on Mac and phone (sub-pages, back gesture, each Remove)
- [x] Every saved setting can be removed: local address, each home Wi-Fi, Home Assistant, SoulSync (Mac + Compose)
- [x] Windows: read the Wi-Fi name (`netsh wlan show interfaces` every 15 s; `nmcli` on Linux). Wired, or Location off on Windows 11 24H2: unknown, so reachability decides
- [ ] **Check (Windows PC):** Settings → Home network shows the current Wi-Fi and "+ Add current Wi-Fi"
- [x] Other devices show "Living Room via <device>" (speaker published in the Continuity status; player bar, device sheet, Home card, Android notification)

- [x] Bug: casting to the Living Room failed on Android with "No network route to the speaker" while the Pangolin VPN is connected (needed for SoulSync): the speaker answers over DLNA, but the relay looked up its own address through the route to the speaker, which the VPN breaks. The relay now uses this device's address on the speaker's subnet (`lanAddresses`: NetworkInterface on Android/desktop, getifaddrs on Mac), falling back to the route lookup. Also, a speaker that is in Music Assistant moves there if DLNA never reached it at the start of a cast
- [x] **Check:** with Pangolin on, cast to the Living Room from the phone
- [x] Reach DLNA speakers over Wi-Fi despite a VPN: done by the subnet fix above (no picker warning needed)

### Device switching (Spotify Connect–style)

- [x] Continuity through Navidrome only (no hub): each device keeps a hidden "Groove · " playlist whose comment holds its status + outgoing commands; the session queue is the server play queue; devices poll every 3 s (1 s while someone has the app on screen, 5 s in the background while playing, paused otherwise)
- [x] Hand off, pull to this device ("This device" in the picker), remote play/pause/seek/skip/load with ~1 s latency; the device you leave pauses itself
- [x] Mailbox playlists hidden from our library views; stale ones (30 days) cleaned up; device goes offline on quit (Mac/desktop)
- [x] Integration test against a local Navidrome (`GROOVE_IT_SERVER=http://localhost:4533 ./gradlew :core:desktopTest`)
- [x] Settings: hub fields removed, only the device name (hub code kept dormant; used when hubUrl/hubToken are set)
- [x] Verified on real devices (phone ↔ Mac): hand-off, pull, remote pause/skip/seek
- [x] Live positions (extrapolated, not the last 0.5 s engine report); re-sync once after buffering on pull/takeover; status republished when buffering ends
- [x] ~1 s command latency: devices poll every second while the app is on screen somewhere (`focus` flag in the status; Mac = app active, Android = in foreground, desktop = window focused)
- [x] Mac: start position applied once the stream is ready (no early seek)
- [x] Mac: end-of-track watchdog (AVPlayer sometimes never posts didPlayToEnd on streamed FLAC and the clock ran past the end, e.g. 3:22 / 3:09); positions clamped to the track length everywhere
- [x] Saved session at/after the end of a track resumes from 0:00
- [x] Device picker labels ("Mac", "Playing · Mac"; "This device" only "Playing" when it is)
- [x] Spotify Connect: Android notification / lock screen / headset buttons show and control the session on whichever device is playing (`ConnectPlayer`, a media3 `SimpleBasePlayer` over `NowPlaying`)
- [x] Spotify Connect: keep following a playing remote device in the background (Android), so the notification stays current
- [x] Spotify Connect: last known device statuses + session queue cached, so the active device shows instantly at launch (~0.1 s, was ~2 s) and "play" routes there right away
- [x] Verified on the phone: notification shows "Song · Artist · On Filippo's MacBook Pro"; pause/next from it control the Mac (~2–3 s with the screen off)
- [x] Mac: Playback › Play On menu (device switching from the menu bar)
- [x] A device that just handed off or follows a paused remote keeps polling (background too) so its notification stays current
- [x] Removed the temporary `GrooveContinuity` debug logging and the Mac engine seek/start traces (kept: end watchdog, item errors, cast logs)
- [x] "Continue on this device" card on Home when another device is playing (Mac + Android/desktop; "Play here" pulls the session)
- [x] Idle devices in the background used to stop polling entirely; they now look every 60 s, so one that starts playing elsewhere shows up (Android may still freeze a cached app; then it shows on open)
- [x] Mac: found why AVPlayer missed the end of FLACs. Without `AVURLAssetPreferPreciseDurationAndTimingKey`, its FLAC seeks land seconds off while the clock shows the requested time, so after any seek (including resuming a session or a Continuity handoff) a song either ended early, cutting off its end, or seeked past the end and ran on in silence. Reproduced with local files and a local HTTP server, both before and after the fix. Assets now open with precise timing; durations are exact too, e.g. 218.0 s instead of 218.08 s. The watchdog stays as a safety net and logs when it fires
- [x] **Check (Mac):** seek near the end of a FLAC (also one that isn't cached yet): it plays to the real end and moves on with no gap; long seeks in a song that's still streaming may buffer briefly
- [x] Settings sync between devices (`core/.../sync/SettingsSync.kt`): Settings → Sync between devices → "Add a device" shows a 6-digit code; the new device enters it (Settings → Join with a code, or "Set up from another device" on the sign-in screen) and gets the Navidrome sign-in, local server address, home Wi-Fi list, SoulSync / Home Assistant / Spotify / YouTube settings, hidden speakers and version skip/dim settings. Devices find each other on the LAN (UDP broadcast, port 47823) and swap changes over TCP whenever they're together, newest change per setting wins, deletions included. Encrypted end to end (pairing: ECDH P-256 + PBKDF2 of the code, one guess per code; afterwards AES-GCM with a shared group key); nothing stored off the devices. Sign-in is only handed over at setup, never synced afterwards (so signing out on one device doesn't sign out the others). Appearance and layout stay per device. "Stop syncing" removes it. Tested between two instances on JVM and macOS native
- [x] Bug: Android ↔ Mac pairing failed ("Couldn't join"): `InetSocketAddress.hostname` did a reverse DNS lookup on the main thread (NetworkOnMainThreadException). Now uses the raw IP and joins off the main thread; the sync test uses its own port so a running app can't interfere
- [x] Android Sync page: back button overlapped the page kicker (now `LocalBackInset` gives page headers room on pushed pages, also fixes the shelf pages), card no longer repeats the page title ("Shared settings"), buttons wrap instead of truncating ("Join with a…")
- [x] Security: cover-art URLs handed to Android's media session contained the Subsonic token+salt, and the OnePlus system UI logged them to logcat. The session now gets `groove-cover:<id>` links that its own bitmap loader resolves through Coil (downloads and disk cache first); error messages that get logged or shown have `t`/`s`/`p`/`apiKey` masked
- [ ] Change the Navidrome password since the old token was in the phone's log
- [x] DLNA speakers get covers through the relay (`/cover/<id>.jpg`) instead of a signed Navidrome link; the relay answers only speakers it handed a link to
- [x] Navidrome API keys (OpenSubsonic `apiKeyAuthentication`): a key typed in the password field signs in (username from `tokenInfo`); Settings → Server switches an existing sign-in to a key. API calls go as form posts, so credentials stay out of URLs except for streams and covers
- [x] Credentials in secure storage: Android Keystore (AES-GCM) and `allowBackup=false`; Mac Keychain (app signed with the Apple Development identity so access survives rebuilds); Windows DPAPI. Old plain values move over on first read
- [ ] **Check:** API key sign-in and "Use key" on each platform; Windows keeps its sign-in after the update (DPAPI migration); DLNA covers still show on the speaker
- [ ] Pangolin/Traefik access logs: mask query strings so stream/cover URLs aren't logged with credentials (needs approval)
- [x] Sign-in screen (Android/Windows): "Sign in" / "Use a setup code" choice at the top, so setting up from another device isn't hidden below the form
- [x] Setup code shows an "Expires in m:ss" countdown (Mac, Android, Windows); a code re-issued after a wrong guess now expires too
- [x] Windows: dark title bar in the app's background colour (DWM immersive dark mode + caption colour) instead of the default white
- [ ] Check: Windows title bar and setup-code sign-in on the PC (needs a new Windows build)
- [x] Windows installer: Inno Setup (`desktopApp/windows/groove.iss`) instead of the stock jpackage MSI: dark modern wizard with Groove artwork (`icons/make.sh`), per-user install in `%LOCALAPPDATA%\Programs\Groove` (no admin prompt), no folder picker, optional desktop shortcut, "Open Groove" at the end; closes a running Groove; offers to remove the old all-users MSI. Workflow builds `Groove-x.y.z-setup.exe`; a branch name instead of a tag gives a test build as an artifact
- [ ] Check: new Windows installer on the PC (fresh install, upgrade over the 0.1.4 MSI, uninstall)
- [x] Bug (Windows 0.1.4): joining with a code fails with "Provider …JdkCryptographyProviderContainer not found": the release shrinker (ProGuard) dropped the crypto library's provider, found at runtime through ServiceLoader. Fixed locally (`-keep class dev.whyoleg.cryptography.**` + `jdk.crypto.ec` in the bundled runtime; checked the shrunk jars load the provider); needs a Windows build and a re-test (confirmed: the PC paired as "Mainframe")
- [x] Bug (Windows 0.1.4): no album covers anywhere. ProGuard emptied Coil's network module (its fetcher is found through ServiceLoader), so no image ever downloaded. `-keep class coil3.**`; checked covers load in the shrunk release build on the Mac (`runReleaseDistributable`); all other ServiceLoader entries were already kept
- [ ] Check: covers on the PC with a new Windows build
- [x] Bug: Windows installer couldn't close a running Groove ("Setup was unable to automatically close all applications") and listed it twice: the installer and uninstaller now close Groove themselves; Groove runs as a single copy and a second launch brings its window forward
- [ ] Check: upgrading over a running Groove on the PC
- [x] Windows: the close button hides Groove to the tray and music keeps playing; clicking the tray icon brings it back; right-clicking opens Groove's own menu (current song, previous / play / next, Open Groove, Quit Groove) instead of the cramped native one. The installer quits it with `Groove.exe --quit` (saves the session) instead of a window close
- [x] Windows installer: choose the install folder (pre-filled with the current one on upgrades; moving it removes the old copy, settings stay); "for me only" or "all users" so Program Files works
- [ ] Check on the PC: custom install folder, moving it on upgrade
- [ ] Check on the PC: close to tray, tray click and menu, installer upgrade while Groove sits in the tray
- [ ] Bug: the desktop build briefly shows the sign-in screen at launch before the saved sign-in loads
- [ ] Desktop build run on the Mac (`./gradlew :desktopApp:run`): window takes no clicks; `GROOVE_JOIN=<code>` env var signs it in with a setup code instead. The code search now also asks 127.0.0.1, because macOS broadcasts don't loop back to apps on the same machine
- [ ] SmartScreen "Windows protected your PC" on downloaded installers: needs code signing with reputation. Microsoft's Artifact Signing is US/Canada-only for individuals; an OV certificate is ~€130+/yr and still needs reputation. For personal use: "More info → Run anyway", or the in-app updater (downloads aren't marked, so no warning)
- [ ] **Check:** pair the Mac and the phone (and the Windows PC; Windows may ask to allow Groove through the firewall); change a key on one and see it on the other within ~2 min of both being open on the home Wi-Fi
- [ ] **Isolation rules (required for every layer):** each Navidrome user has their own pool of devices; nobody sees or controls another user's devices, queue or search history
  - Layer 1: the play queue is per user on the server; `getNowPlaying` lists every user, so keep only entries for the signed-in user (and treat it as optional; servers can hide it)
  - Layer 2: only devices in the same encrypted sync group talk to each other; every message carries server + username and mismatches are ignored; signing out or switching user leaves the group
  - Layer 3: the sidecar asks Navidrome who each connection belongs to (never trusts a username sent by the app); devices, commands and search history are kept per user
- [x] Bug (fixed by the redesign): Continuity reads any playlist with the marker without checking its owner, so another user's public mailbox would join this user's device pool
- [x] Continuity redesign, layer 1 (nothing on the server): save the queue to Navidrome's play queue (`savePlayQueue`/`getPlayQueue`, also read by NaviBeat, Feishin and the web UI); "Continue here" when another device saved it recently, taking over pauses the other one; who's playing comes from `getNowPlaying`; the per-device "Groove · " playlists go away (old ones cleaned up). Done as `GrooveContinuity`: a playing device that finds someone else saved the queue pauses; "Continue here" card on Home (Mac, Android, Windows) names the other app when it isn't Groove; the user's old mailboxes are deleted once (owner-checked)
- [ ] Layer 1: show who's playing from `getNowPlaying` (filtered to the signed-in user), not built yet
- [x] Bug (fixed by layer 1): a failed playlist update creates a fresh "Groove · <device>" playlist every poll without the hidden marker, so copies pile up and are never hidden or cleaned up
- [x] Continuity redesign, layer 2 (home network, nothing on the server): Spotify Connect–style control between Groove devices over the encrypted settings-sync channel: send playback to another device, remote control; instant, no polling. Status and commands go device to device (`SettingsSync.sendToPeers`); peers learn addresses from pairing, syncs and hellos; statuses from another Navidrome user are ignored; signing out says goodbye and leaves the group. Android holds a multicast lock. Covered by `GrooveContinuityTest`
- [ ] Layer 2: remote volume control
- [ ] **Check:** Mac and phone paired at home: the phone shows the Mac playing within a second, pause/skip/seek from the phone, "Play on this Mac" and sending playback to the phone; then play on the phone away from home (mobile data) and see "Continue here" on the Mac, which pauses the phone when used
- [ ] **Check:** Continue from NaviBeat or Feishin: the Home card says "in NaviBeat"/"in feishin" and continues at the right spot
- [x] Continuity redesign, layer 3 (optional sidecar): the hub as a Docker container next to Navidrome, reached on the same address under `<server>/groove/` through a Pangolin path rule (one entry point, CrowdSec still in front; no LAN port). Signs in through Navidrome (no extra passwords); live connection for full Connect control and search history away from home. Groove finds it on its own after sign-in and falls back to layers 1–2 without it. Not counting on Navidrome plugin endpoints (navidrome/navidrome#5045, stale). Done: `hub` is now the sidecar (`Sidecar`, `NavidromeVerifier`); credentials go in headers and are checked with Navidrome's `tokenInfo` (form POST, cached 5 min) before the WebSocket upgrade, so refusals are plain 401s CrowdSec can see; one room per user relays the same Continuity statuses the LAN uses and keeps each device's latest; only known message kinds and documents are accepted. App: `SidecarLink` probes `<server>/groove/health` (again every 10 min in front), stays connected while in front or playing, and Continuity sends every status both ways (duplicates dropped by timestamp). Settings → Devices says whether it's on. Covered by `SidecarTest` and `GrooveContinuityTest` (end to end through a real sidecar). The old token hub and `ContinuityClient` are gone
- [x] Sidecar deployed on home-server as the Arcane stack `groove-sidecar` (built there from `hub/build/install/hub`, image `groove-sidecar:local`, on the `pangolin` network only, no ports, named volume for `/data`). Checked: Newt reaches `/groove/health`, the sidecar reaches Navidrome, connecting without credentials gets a 401; ~100 MB RAM, idle CPU ~0.5%
- [x] Pangolin: on the `music.example.com` resource, a target `groove-sidecar:8090` for path prefix `/groove` (health check path `/groove/health`). `https://music.example.com/groove/health` answers, `/groove/ws` without credentials gets a 401, and the Mac app connects
- [x] Sidecar stored data encrypted end to end (0.2.0): paired devices seal search history with their shared AES-GCM sync-group key (`e2e1:<groupId>:<ciphertext>`) before sending it, and the sidecar refuses any plaintext document on read or write. Redeployed on home-server; the old unencrypted `searchHistory.json` was deleted and the new copy is sealed
- [x] Bug: sending playback from the phone to the Mac loaded the song paused. The phone's own save of its pause reached Navidrome after the Mac had started, so the Mac read it as another device taking over and stopped (the sidecar made the handoff fast enough to lose that race). The sending device now saves the paused position once and then stops saving until it plays again (`QueueMemory.handOver`); the receiver also resets take-over detection (`tookOver`). Covered by `HandOverTest`
- [x] Bug: on Android, home-network (layer 2) Continuity messages never left the phone. Its sends opened sockets on the main thread, Android refused them, and the phone dropped the Mac as unreachable; only the sidecar hid it. Socket work now runs off the main thread. Checked with the sidecar stopped: phone → Mac handoff, remote album play, next, pause/play and "Play here" back to the phone all work over the LAN. From the Mac: handoff to the phone, pause/play, next, previous, "Shuffle all" played on the phone, and "This Mac" pulling it back work too. Covered by `MainThreadSendTest`, which runs on a connected phone (`./gradlew :core:connectedAndroidDeviceTest`) and fails without the fix, and by `GrooveContinuityTest.handOffAndControlOverTheHomeNetworkAlone` (handoff, next, pause, remote album, pull back, against a fake Navidrome play queue)
- [x] Bug: on Android the sync UDP socket never opened (Ktor's `reusePort` isn't supported there), so the phone couldn't hear other devices' hellos or answer a pairing code, and only learned about the Mac when the Mac connected to it. It now binds without `reusePort` when that fails. Covered by `MainThreadSendTest` (pairing finds the host over UDP)
- [x] Bug: the phone's lock screen / notification position for music playing on another device could stay several seconds off (9 s after a "This Mac" pull): the media session rebuilt its state from a position up to one heartbeat (30 s) old. `ConnectPlayer` now reads the live position when it builds the state
- [ ] Bug: after the Android app restarts (e.g. an update), it treats a paused Mac as the active device even when the phone was the last one playing, so its play button controls the Mac
- [ ] Bug: "Play here" right after starting an album on another device can pick up the previous song if that device's update hasn't arrived yet (pull uses the last status, not the newer server queue)
- [ ] Release the sidecar image on GHCR (`ghcr.io/filbr/groove-sidecar`, `.github/workflows/sidecar.yml` builds amd64 + arm64 on pushes touching `hub/`): versioned tags alongside the app releases, public once the repo is open source; then switch the home-server stack from the local build to the published image
- [ ] **Check (after deploying):** Settings → Devices says "Away from home: on" on the Mac and the phone; on mobile data the phone sees and controls the Mac; search history added on one shows on the other (connected at home confirmed: both devices on the sidecar). Continuity on mobile data confirmed 2 Dec, phone off Wi-Fi: Mac → phone handoff (phone audio plays), pause, play, next from the Mac, then "This Mac" back; pause, play, next from the phone; still to check: Settings → Devices text, search history

### Public release / open-source polish

- [x] Sign-in redesigned on all three apps (same fields, wording and validation: password required, username optional with an API key; "Set up with a code from another device")
- [x] Guided setup after sign-in (core `SetupStep`, `setupDone` per device, "1"/"0"; installs signed in before it skip it): Home network → Speakers (found speakers, optional Home Assistant, leaving home) → Discover (SoulSync, Spotify, YouTube Music) → Your devices (name, Groove Connect, pairing) → summary. Skip, Back and "Set up later" on every step; steps already set up (e.g. after a setup code) say so. Signing out or About → "Run setup again" shows it again (survives a relaunch; `SetupTest`)
- [x] Settings restructured, same order and titles everywhere: Account; Listening (Playback, Downloads & storage); Look & feel (Appearance, Now Playing, Layout); Connections (Home network, new; Speakers, now with Home Assistant; Discover, was Integrations; Devices, Groove Connect + sync merged); About. One group/footer pattern, one connection component (test first, save only if it passes; Remove… confirms), one status line, one "Reset to defaults" per page, confirmations for sign out, remove, clear cache, stop syncing
- [x] Connection tests in core throw on failure instead of returning a "Not reachable…" string the UIs had to parse
- [x] Fixed a startup crash risk: `watchScrobbles()` ran in `init` before `scrobbles` was assigned (flaky core tests)
- [x] About (all three apps): version and build, server, "Run setup again", source code link
- [x] About shows the server version from the OpenSubsonic ping (`serverVersion()`, e.g. "Navidrome 0.65.0"; `ServerVersionTest`) and the licence
- [x] Licensed GPL-3.0 (`LICENSE`, README section; the Windows installer shows it). Matches Navidrome and the bundled libmpv
- [x] Settings → Discover lists SoulSync, Spotify and YouTube Music with their status; each opens its own page (no folding). One service definition shared with setup's folded Discover step
- [x] Mac Discover service pages checked: back chevron and ⌘[ return to the list, changing panes resets it; the hidden back button keeps the Settings window at one height (612 pt)
- [ ] Check the new sign-in and setup on Windows itself (only seen via the desktop app on the Mac)
- [x] Remove the remaining Last.fm / external metadata link from the Mac artist About card (`ArtistInfo.lastFmUrl` dropped; Compose already showed none)

### Offline

- [x] Download albums / playlists for offline listening: shared `Downloads` in core saves original files (`format=raw`) two at a time, resumes after restart, retries when the network changes, keeps saved collections in sync when their page loads, and the player uses the local file instead of streaming. Mac: Download button in the header, Downloads in the sidebar, Settings → Storage. Android/desktop: download icon in the header, Library → Downloads, Settings → Storage. Pages open offline from the saved copy. Covered by `DownloadsIT`
- [x] Download and play checked on the Mac and the phone
- [ ] **Check:** play a downloaded album in airplane mode (part of offline play)
- [x] Spotify-style download progress: header toggle (outline arrow → filling ring → solid accent circle), "Downloading 34 of 208" under the header, per-track badge (faint arrow waiting, mini ring receiving, filled arrow saved). Core reports per-song progress in ~2% steps
- [x] Download progress UI checked on the phone; downloads work on Wi-Fi and mobile data
- [x] Pause / resume downloads per album or playlist (tap the progress button), plus Pause all / Resume all in Settings → Storage. Paused state survives restarts; the song in flight stops and its partial file is deleted, finished songs stay. Covered by `DownloadsIT`
- [x] Pause and resume checked on the phone
- [x] Downloads: "Download on Wi-Fi only" (Android, Settings → Storage): holds downloads on metered connections, stops the song in flight, picks up again on Wi-Fi; "Waiting for Wi-Fi" under the header
- [x] Downloaded songs always play from disk, even online: proper `file://` URIs (spaces on Mac, Windows drive paths), and queued songs switch to the local copy as soon as it's saved (or back to streaming if removed). Speakers still get the server stream
- [x] Checked: downloaded songs play from disk on the phone and the Mac, and Wi-Fi only holds downloads on mobile data
- [x] Rolling cache of recently streamed tracks (size limit, LRU) — Android: media3 SimpleCache, 2 GB LRU keyed by song id, Settings → Storage shows usage + Clear
- [x] Shared rolling song cache in core (`SongCache`, `downloads/cache`) for Mac, desktop and Android, replacing the media3 cache: the playing song and the next two are saved as original files (on mobile data only the upcoming ones, since the playing one is already streaming), queued songs switch to the file once it's there, least recently played go first. Size set in Settings → Storage (Off / 1 / 2 / 5 / 10 / 20 GB, default 2 GB) with Clear cache
- [x] Cached songs play offline: not dimmed, kept in the queue when going offline, found by offline Search, and offline Home lists "Played recently"
- [x] **Check:** play a few songs, go to airplane mode / Offline mode: they play, and show under "Played recently" on Home (phone and Mac)
- [x] Offline play: core tracks whether the server answers (a failed request triggers two confirming pings, then a 20 s re-check), plus an "Offline mode" switch (Settings → Storage) that makes no server requests and holds downloads. While offline only downloaded songs play: Play starts at the next downloaded song, upcoming non-downloaded songs leave the queue, other tracks are dimmed. Indicator: pill above the mini player (phone), foot of the sidebar (Mac, desktop); tap to go online or open Downloads. Pages reload when back online. Covered by `ServerStatusTest`
- [x] Offline Home shows what plays: "Downloaded playlists" and "Downloaded albums" shelves instead of server shelves, Shuffle plays downloads. Android/desktop pages skip server requests while offline (saved copies only, "Not downloaded" otherwise) and reload when back online
- [x] Library: no separate Downloads tab/sidebar item; a "Downloaded" filter on Albums, Artists and Playlists (always on while offline). Albums include ones with songs downloaded through playlists; artists come from album artists; album/artist pages open offline from the downloads index. Covered by `DownloadsIT`
- [x] Mac pages (album, artist, playlist, artists, playlists) skip the server while offline and show saved copies or "Not Downloaded"
- [x] Bug: Mac still showed SoulSync results (search, "Not in your library", missing tracks) in Offline mode; now hidden and not polled while offline
- [x] Search while offline searches downloaded songs, albums, artists (and saved playlists on the Mac) locally. Covered by `DownloadsIT`
- [x] Covers and album artists' pictures of downloads are saved under `downloads/covers` (removed with the download), so they show offline on Android, desktop and Mac. Cover cache keys no longer depend on the server address (LAN vs public). Covered by `DownloadsIT`
- [x] Android: "Downloaded" chip was clipped; the Library chip row now scrolls
- [ ] **Check:** artist pictures and covers offline on the Mac (phone confirmed)
- [ ] **Check:** airplane mode and Offline mode on the phone and the Mac (indicator, dimmed tracks, downloads play, back online reloads)
- [x] Plays that fail to scrobble (offline or server error) are kept on disk (`ScrobbleQueue`, up to 5000) and sent with their original time when back online. Covered by `ScrobbleQueueTest`
- [ ] **Check:** play a few downloaded songs in Offline mode, go back online, and confirm they appear in Navidrome's play history at the right time

- [x] Leftover `.part` files from downloads cut off by quitting are deleted at startup (tracks and covers)
### Discovery (lean on SoulSync)

- [x] Survey: SoulSync's web-app routes accept our admin key; `/api/player/discover-playlists` (+ `/<key>`, `/<key>/get`) lists its mixes in sections Made for you / New for you / Picks / ListenBrainz with owned/missing per song and a "get missing" call; plus `/api/discover/recent-releases`, `similar-artists`, `listening-recommendations`, `because-you-listen-to`, `seasonal/current`, `deezer/editorial` and `/api/deezer/playlist/<id>`
- [x] Core `SoulSyncDiscovery` (`soulSync.discovery`): `page()` loads every section in parallel (kept 10 min, failing sections left out), `mix(key)`, `playlist()`, `request(tracks)` (mix songs via SoulSync's own get-missing, others like its download dialog), SoulSync-hosted images loaded with the key. `GrooveCore.libraryMatches` finds owned songs in Navidrome by title/artist
- [x] Mac: Discover in the sidebar (hidden when SoulSync isn't set up, Show missing is off, or offline) with Made for you, New releases, New for you, Artists for you (with why), Because you listen to, Picks, Based on what you play, Seasonal, ListenBrainz and Deezer editorial shelves; mix/playlist pages with Play/Shuffle of owned songs and Request missing; Home gets Made for you + New releases shelves after Recently Played
- [x] Request straight from discovery shelves (per song, whole mix, album tiles)
- [x] Bug: requesting a Daily Mix song said "Already in your library or wishlist". SoulSync's get-missing skips mix songs stored without a source id; skipped songs are now found via SoulSync search and requested from their album
- [x] **Check (Mac):** Discover shelves fill in, mixes open and play, requesting a missing song shows Wishlisted, artist pictures from SoulSync's image cache load
- [x] Android/desktop: Discover tab (hidden like the Mac's) with the same shelves, mix/editorial pages (Play/Shuffle owned, Request missing), Made for you + New releases on Home; plus Compose's first SoulSync browsing: "not in your library" artist pages (discography, Request all albums) and album pages (owned tracks play, Request album/missing, Open in library, Remove from wishlist), request buttons with live wishlist/download status (long-press to remove)
- [x] **Check (Android):** Discover tab shows, a mix opens and plays, requesting a song shows Wishlisted, a New releases album and an artist page open
- [x] Compose: "Not in your library" releases on library artist pages (type filters, albums first), "Missing from this album" with Request on library album pages, and SoulSync songs/artists/albums in Search (respecting the filter chips); long-press a SoulSync release tile to request it or remove it from the wishlist
- [x] Bug: with no library matches, Search's big "No results" block pushed the SoulSync results below the keyboard; with SoulSync on it's now a one-line note
- [x] **Check (Android):** an artist with releases you don't own shows them; an incomplete album lists its missing tracks; Search shows "Not in your library" results

### Library features

- [x] Multi-select tracks → batch add to playlist. Mac: click / ⌘-click / ⇧-click rows, right-click → Add to Playlist (existing or New Playlist…). Android/desktop: long-press → Select, then a floating bar with Play / Add to playlist; picker dialog with existing playlists or a new name
- [x] Remove songs from a playlist (Mac: right-click, works on the selection; Android/desktop: long-press → Remove from playlist)
- [x] Reorder playlist tracks: Mac drags rows (or the selection) with an insertion line, plus Move to Top / Bottom in the context menu; Android/desktop has an Edit mode with drag handles, saved on Done. Saved via `createPlaylist` with `playlistId` (replaces the entries; covered by the integration test), shown at once while the server catches up
- [ ] **Check:** reorder a playlist by hand on the Mac and the phone (not tried on real data yet)
- [x] Mac sidebar: hold a playlist under "Your playlists" for a moment, then drag it to reorder; the others make room as it moves. The order is kept on this Mac, new playlists go on top, right-click "Your playlists" → Reset Order removes it. With the sidebar collapsed, it opens over the page for the length of the hold and drag, then collapses again
- [x] **Verified:** reorder the sidebar playlists (expanded and collapsed sidebar: it opens while dragging and collapses on drop), a plain click still opens a playlist, Reset Order
- [x] Album ratings (OpenSubsonic `setRating`): stars under the album header on Mac and Android/desktop; tap the current rating to clear
- [x] Song ratings in the Android/desktop track list: long-press menu with stars, favourite, go to album/artist; favourites show a small heart in the row
- [ ] Visually check tonight's UI changes (screens were locked): album rating stars, shuffle/repeat buttons, home refresh icon, Mac shelf "see all" pages, Home "Playing on …" card, Compose track long-press menu, multi-select + playlist picker (both apps)
- [x] Discography filters like SoulSync: albums, EPs, singles, live, compilations, featured ("Appears on": search3 songs crediting the artist on other artists' albums)
- [ ] Check "Appears on" against the real library (test server has no features); search3 caps at 500 songs, so very prolific artists may miss some
- [x] Track-variant filters: skip live / instrumental / remix / acoustic / demo / karaoke versions (title patterns) when shuffling and in autoplay; Settings → Playback on both apps; never empties a queue
- [x] Versions on album pages and artist popular songs: Settings → Playback → Show / Dim / Hide for the versions skipped when shuffling (Mac: segmented picker). Hide leaves a "N versions hidden · Show" line; albums made only of them (live albums) always show everything; Play and Shuffle use what's shown
- [x] **Verified:** pick Live, set Dim then Hide, open a studio album with a live bonus track and an artist with live songs in Popular (Android and Mac)
- [x] Medium-width screens (600–840 dp: small tablets, unfolded foldables, split screen) use the frosted side rail instead of the bottom tab bar; 840 dp and wider keep the sidebar layout
- [x] **Verified:** split screen on the phone (or a tablet) shows the rail (narrow split-screen panes keep the bottom tabs; the rail shows when the pane is wider than tall and under 560 dp high, or at least 600 dp wide)
- [x] Spotify-style search history: artists, albums, songs and playlists opened or played from search results are kept (newest first, up to 20, shared core `SearchHistory`). Tapping one opens it again (songs play) and moves it to the top; ✕ removes one, "Clear" removes all
- [x] Search history shared between devices through a hidden "Groove · Search history" playlist (comment holds the list; hidden like the Continuity mailboxes). Opens, removals and clears carry timestamps and merge, so a removal on one device doesn't come back from another. Pulled when search opens and at startup, pushed 2 s after a change
- [x] Android Search tab: from another tab an empty search opens with the keyboard; from a page opened in search it goes back to the results without the keyboard; on the results, tapping Search again clears the search, opens the keyboard and shows the history
- [x] Mac: Back while the search field was focused left the cursor in it; Back now behaves like Esc
- [x] Mac search works like Spotify's: clicking into the field opens a dropdown (recent searches before typing, the top artists, songs, albums and playlists while typing, arrow keys to move); Enter or "Show all results" opens the full results page; opening something from it keeps the results behind, so Back returns to them; Esc or a click outside closes the dropdown. On the results page itself, typing updates the page live and the dropdown only shows recent searches (empty field)
- [x] Mac: reopening the window after closing it (music still playing) focused the search field and opened its dropdown; focus macOS gives the field within 1 s of the window becoming key is now dropped unless it came from a click or typing
- [ ] **Check (Mac):** close the window while music plays, click the Dock icon: search isn't selected; clicking the field still opens the dropdown
- [x] **Verified:** search history on Android and Mac: open an artist, play a song, reopen from the list, remove one, clear; the same list shows on the other device after opening search there
- [x] Search history moved off the server: it now travels with settings sync between paired devices on the home network (same timestamped merge, sent 2 s after a change, asked for when search opens). The old "Groove · Search history" playlist is merged in once per launch and deleted, so no Groove playlist is left for search. Covered by `SettingsSyncTest`
- [ ] **Check:** search history syncs between paired Mac and phone on the home Wi-Fi, and the old playlist disappears from Navidrome
- [x] Sidecar: full shared search history away from home too (the sidecar keeps the merged copy per user; devices send theirs on connecting and on every change, and merge what arrives)
- [x] **Verified:** Android Search tab taps (Home → Search → artist → Search → Search) and the Mac dropdown (type, arrows, Enter, Back, Esc, click outside)
- [x] Shuffle / repeat (Spotify-style: current song stays, the rest is shuffled; turning it off restores the order; repeat off/all/one; saved across launches; follows the session across devices and works as a remote control; Mac menu ⌃⌘S / ⌃⌘R)
- [x] Shuffle / repeat buttons in the Android notification (media button preferences + player shuffle/repeat state; icons follow the mode)
- [x] Verified (user): the notification shuffle/repeat buttons by hand (phone was dozing; custom actions confirmed in `dumpsys media_session`)
- [x] Home shelves (Recently Added, Recently Played, Most Played, Discover): tapping the section title opens a dedicated page with all items as a paged grid — [x] Android/desktop Compose, [x] Mac (title + chevron opens the grid; random = one page of 60)

### SoulSync

- [x] Missing releases/tracks on artist, album and search pages; request tracks/albums/many albums; wishlist & download status
- [x] Pages reload when downloads finish (now, +15 s, +45 s, +2 min); Cmd+R refreshes any page
- [x] "Awaiting scan" label for finished downloads not yet in Navidrome; "Open in library" on SoulSync album pages
- [x] Trigger a Navidrome scan when a SoulSync download completes (`startScan`, best effort: silently ignored without an admin user), then the library reloads as before
- [x] SoulSync offline: mix list, each mix, Discover sections and Deezer playlists saved to disk (`ResponseCache`, now also on Android and Windows) and shown when SoulSync can't be reached; the last saved page shows at once on launch. A web page instead of JSON (Pangolin login) now says "SoulSync isn't reachable right now"
- [x] Mix covers: SoulSync's copies of library covers load straight from Navidrome; other SoulSync/Deezer images kept on disk under an address-independent key (Mac, Android, Windows)
- [x] Flow (the mix SoulSync builds on opening) has its own artwork instead of a placeholder
- [x] Discover hidden (tab, sidebar) while SoulSync can't be reached and nothing is saved; tried again every 2 min and on network changes, so it comes back by itself
- [ ] **Check:** with SoulSync unreachable, Discover, a Daily Mix and its covers still show; Flow artwork; with nothing saved, Discover is hidden and returns when SoulSync answers

### Other

- [x] Share a song or album: Share menu with song.link / Spotify / YouTube Music (Mac and desktop copy, Android opens the share sheet). The song.link API closed in July 2026, so Groove finds the song on Deezer (ISRC, else name) and links its song.link page (`song.link/d/<id>`, `album.link/d/<id>`), which lists every service; Spotify and YouTube Music links are searches. Falls back to a Spotify search when Deezer doesn't know the song; no lookups in Offline mode
- [x] "Open in YouTube Music" for songs and albums not in the library (Discover, missing tracks, SoulSync search results and releases)
- [x] **Verified:** Mac: right-click a song → Share → Copy Link, paste it (should be a song.link page for the right song); right-click a missing track / Discover song → Open in YouTube Music
- [x] **Verified:** Android: long-press a song → Share → song.link opens the share sheet; long-press a song not in the library → Open in YouTube Music
- [x] Share: direct Spotify and YouTube Music links (song/album pages instead of searches) with the user's own keys under Settings → Integrations (Spotify client ID + secret via the Web API, ISRC first; YouTube Data API v3 key, "Artist - Topic" uploads and OLAK5uy_ album playlists preferred); ⓘ button explains where to create the keys; removable; falls back to search links; looked-up links cached for the session
- [x] Android launch screen: the glowing disc on Groove's dark background instead of the square icon on grey; it swells and fades into the app (`splash_disc.png` from `icons/make.sh`)
- [ ] **Check:** open the Android app from fully closed and look at the launch screen
- [x] Android Now Playing: lyrics under the title as plain text, no card: the line being sung in full and white, the next one in full, dimmed, in the same serif (or the first lines of plain lyrics); tap opens the full lyrics page
- [x] Android Now Playing: leaving lyrics/queue. The top-left button turns into a back arrow to the cover, and the back gesture returns to the cover before closing the player
- [x] Android: smoother switch to full-screen lyrics. Opens already on the current line (no scroll from the top), lyrics are cached so no spinner the second time, the small lyrics fade out instantly instead of shrinking
- [x] Add to queue (Spotify-style): inserts before autoplay's (AudioMuse-AI) picks, after anything added earlier, otherwise at the end. Android: song menu, selection bar, swipe a track left; Mac: "Add to Queue" in track menus. Works on another device through Groove Connect (`enqueue` command)
- [x] Reorder the queue: Android Up next has a drag handle per upcoming song and swipe left removes; Mac queue panel: drag a song onto another row, right-click for Move to Top / Bottom and Remove from Queue. Also over Groove Connect (`move` / `remove`)
- [x] Fix: Android selection bar was cramped ("3 selected" wrapped letter by letter). Now the count on one line, then round buttons for add to queue, add to playlist, and play (white); near-solid dark background so the tracks behind don't show through
- [ ] **Check:** add to queue during an album and during autoplay; swipe-left on a track; drag and remove in Up next (Android and Mac); the same while controlling another device
- [x] More customisation in Settings (user picked all of these; each setting removable, Android Settings sub-menus):
  - [x] Swipe actions (Android): left and right, each one of add to queue / play next / favourite / add to playlist / nothing. Settings → Playback
  - [x] Now Playing layout: lyrics preview on/off, waveform or plain bar, cover size, background (moving / still / plain dark). Android: Settings → Appearance; Mac: lyrics preview in the player bar
  - [x] Accent colour: from the album art (default) or one of nine fixed colours
  - [x] Home sections: choose and reorder (Android: Settings → Layout)
  - [x] Library defaults: which section opens first, album sort
  - [x] Library: list view as an alternative to the grid (via Settings → Appearance → Section layout: Showcase / Compact / List)
  - [x] Tab bar (Android/Windows): which tabs and their order; Settings can't be hidden; the first tab opens on start
  - [x] Fonts and density: serif headings on/off, text size (Android/Windows), compact rows
  - [x] Playback behaviour: what tapping a song in a list does, autoplay on/off in Settings, "Play next" in song menus (Spotify-style, right after the current song)
  - [ ] Crossfade between songs (not started; gapless already works on Android through media3)
- [x] Windows: replace vlcj with a bundled libmpv engine (`libmpv-2.dll` in the installer, small JNA binding) so VLC needn't be installed; gapless via mpv's playlist prefetch
- [x] Windows: trim the installer with a ProGuard release build (app jars 105 → 54 MB)
- [x] Mac: browser-style history: ⌘[ / ⌘] (and the back arrow) step through sidebar sections, search results and pages
- [x] Multi-disc albums: "Disc N" headers (with OpenSubsonic disc titles) on library album pages and SoulSync release pages (Android, Mac, Windows)
- [x] Windows: ReplayGain toggle (mpv `replaygain=no|track|album`, Settings → Playback → ReplayGain)
- [ ] **Check:** 0.1.1 msi on the Windows PC without VLC: plays, seeks, gapless album, next/prev, quit
- [x] Windows: audio-only libmpv build (`libmpv.yml`: FFmpeg audio decoders only, static, 14.6 MB instead of 122 MB; smoke-tested on FLAC/MP3/AAC/ALAC/Vorbis/Opus/WAV/HTTPS)
- [x] Android Settings reorganised: account card on top (opens Account & server: sign-in, local address, home Wi-Fi), then groups Listening (Playback, Downloads & storage), Look & feel (Appearance, Now Playing, Layout), Connections (Speakers, Groove Connect, Integrations = SoulSync + Home Assistant with its local address). Rows have icons; cards have one title + description; on/off settings are switches, multiple choice are chips; version settings merged into one card
- [x] Mac Settings reorganised the same way: a sidebar with the account on top, then Listening / Look & feel / Connections with the same pages, names and section titles as Android (Home Wi-Fi with the account, Home Assistant under Integrations). Platform-only options stay where they fit: text size, tabs, swipes, cover size and background are Android-only; "Open at launch" is the Mac's equivalent of the first tab
- [x] Settings density, on every platform: rows stay within a phone-width column (Mac window 640×500, desktop settings centred at 560dp) so a switch isn't pinned to the far edge of a wide window; Remove, refresh, save and reset are icons with a tooltip instead of a sentence on its own row; reset lives in the page header / toolbar and only appears once something changed; sign-out and About actions sit in the section they belong to
- [x] Home Wi-Fi is one row per saved network. The current network is a check on that row, and "Use current Wi-Fi" only appears when it isn't saved yet (same idea as Immich's "Use current connection")
- [x] Devices → Share settings is one task, not four buttons. "Add a device" holds Show a code and Enter a code. Sync now and Stop syncing are in the sharing menu, only once devices are already sharing
- [x] Unified Settings redesign (macOS, Android, Windows): consolidated 11 sparse pages into 7 balanced pages (`Account` with `About Groove`, `Playback`, `Downloads & Storage`, `Appearance`, `Home & Speakers`, `Services`, `Devices`) governed by `settings-spec.json` and `scripts/check-settings-parity.py`. Removed low-value layout knobs (`coverSize`, `background`, `textSize`, `serif`, `librarySection`, `startPage`, `tabs`), gated phone-only options (`swipeLeft`, `swipeRight`, `waveformSeekBar`, `downloadsWifiOnly`) off desktop/macOS, replaced inline forms and nested Discover sub-pages with Immich-style summary rows + modal editors (with optional local URLs and inline key help), made Settings Sync strictly state-driven (Unpaired vs Paired vs Active Code), fixed macOS album-art tint bleed onto native controls/destructive buttons, and added a two-pane `WideSettingsScreen` on Windows desktop
- [x] Login & Account API key auth: explicit `Password` / `API key` mode switcher on Login (macOS, Android, Windows) so API key sign-in doesn't require username/password fields, plus `Change key` in Account settings for rotating or assigning a per-device API key without signing out
- [x] Settings follow-ups & per-section UI presets (macOS, Android, Windows):
  - **Per-section styles & curated mixed presets** in `Settings → Appearance` and inline on every Home section & Library header: 4 mixed presets (**Editorial**, **Quick Access**, **Collector**, **Minimalist**, plus automatic **Custom** detection) paired with independent **Visual style** (`Editorial` / `Modern` / `Minimal`), 5 per-shelf styles (**Tiles**, **Compact**, **2-row grid**, **Cards**, **Paged list**), 3 Just Added styles (**Banner**, **Compact**, **Large poster**), and per-Library-page layouts (**Grid**, **Compact**, **List** for Albums, Artists, Playlists)
  - Split SoulSync's Home Discover block into independent **Made for You** and **New Releases** sections so each can be reordered and styled on its own (migrating legacy `"discover"` saved orders automatically)
  - Relocated **Sort albums by** out of Settings into the Albums page header (sort pill on macOS, `Sort: …` chip on Android/Windows)
  - Added **Scrobble plays** toggle in Settings → Playback on all platforms, **Mobile data quality** (`Original` / `320` / `192` / `128 kbps` on metered networks) on Android, **ReplayGain** (`Off` / `Track` / `Album`) on Windows, and **Remember speaker volume** in Settings → Home & Speakers
- [ ] **Check:** Settings on Windows desktop (`WideSettingsScreen` two-pane split, phone-only controls hidden, modal connection editors, Devices sync states)
- [x] Bug (Mac): Settings fields showed placeholders instead of saved values (SoulSync, HA local address); placeholders now consistently grey, HA example no longer the real IP; placeholders drawn trailing like typed text (`SettingsField`)
- [x] Bug (Android): "Sign out" button truncated to "Sign" in Account & server; buttons now wrap
- [x] Settings: song cache size as a slider with discrete steps (Android, Mac)
- [x] Settings: hold-and-drag reordering for Home sections and tabs instead of arrows (Android, Mac); the lifted row follows the finger/pointer and the others slide aside to make room
- [x] Settings: each local address lives inside its service's section (Navidrome under the account, Home Assistant, SoulSync)
- [x] SoulSync local address, used on the home Wi-Fi when it answers
- [x] Bug: Android doesn't connect on mobile data (29 Nov). Not Groove: CrowdSec on the Pangolin VPS banned the phone's mobile IP. blocklist-import couldn't read existing decisions (stray `"` in the compose `CROWDSEC_LAPI_KEY` line), so it re-added ~137k IPs every run; the 2.4 GB DB made bouncer lookups time out → 403s → ban scenarios. Fixed: duplicates deleted, WAL on, 5h duration, importer key fixed (dedup works)
  - [ ] **Check:** each new setting on the phone and the Mac, and that Reset (or picking the default) puts it back
- [x] Lyrics centred: Android Now Playing preview and full lyrics page; Mac lyrics view (synced and plain) and the player bar preview
- [x] Player bar lyrics preview like Android's: current and next line centred, never cut off (both lines when they fit, else the current one alone, shrunk if needed). Mac bar updated; Windows bar now has one too (Settings → Now Playing → Lyrics under the title), tap opens lyrics
- [ ] **Check:** bar lyrics preview with long lines on Mac and Windows
- [x] Bug (Mac): opening/closing the queue made cover grids (artist discography) jiggle while the page width animated and the grid reflowed. Grids now use fixed-size tiles like the home shelves (albums 180 pt, artists 150 pt): opening the queue drops a column instead of resizing covers, and the page and tiles animate into place
- [x] Mac artist page: "Fans also like" is a scrolling shelf like the home page's (all similar artists, no reflow when the queue opens)
- [x] Bug (Mac): artist genre tags swapped places on redraw (ties sorted in dictionary order, which differs per redraw); ties now by name
- [x] Mac artist page: when the page reflows (queue open/close), the scroll keeps the nearer end anchored, so content near the bottom (Fans also like) doesn't jump
- [x] Perf (Mac): opening/closing the queue animated the page width, re-laying out the whole page every frame (~35 fps, app CPU ~95%). Now the queue slides over the page and the page settles once it's in (closing: widens underneath at once), with covers gliding; artist page, song lists and grids keep only threshold/column state so resizes don't rebuild them per frame. Queue bench (`bench.sh queue`): app CPU ~33%, WindowServer 30% (was 63%)
- [ ] **Check:** queue open/close on an artist page and the library grids
- [x] Bug (Mac): picking a search suggestion while on a page left several pages drawn on top of each other. A window-wide dropdown animation also animated the page push and NavigationStack's transition got stuck; the animation is now scoped to the dropdown (reproduced with `GROOVE_DEBUG=hop`)
- [x] Bug (Mac): artist bio link always said "Last.fm ↗", but Navidrome's `lastFmUrl` holds whatever page its metadata source gives (often the artist's own site, bios come from Deezer without Last.fm). The link now names the real site
- [x] Android Now Playing: waveform seek bar (Symfonium-style). Worked out on the phone from a 64 kbps MP3 copy from Navidrome (or the downloaded file), 200 slices cached in `cacheDir/waveforms`; plain bar until it's ready. Settings → Appearance → Seek bar: Waveform / Plain (on by default)
- [x] Android Now Playing: album name opens the album
- [x] Several credited artists: tapping the artist (Android Now Playing, "Go to artists" in the song menu) asks which one; the Mac player bar's artist opens a small chooser. Mac track lists already link each artist separately
- [ ] **Check:** Android Now Playing lyrics card, waveform (also on mobile data and with a downloaded song), album tap, a song with several artists; Mac player bar with several artists
- [x] Go to artist from any song (also released as 0.1.5 from main): Mac song, queue and Discover menus get "Go to Album" and "Go to Artist" (a submenu to pick one when several are credited); Windows song rows open their menu on right-click. On Mac and Windows each artist name (and the album) under a song's title is its own link
- [ ] Bug: an artist credited only on other artists' tracks (e.g. a featured artist) opens an empty page ("0 releases · 0 songs"); show the songs they appear on

- [ ] Windows build on the PC (`gradlew.bat :desktopApp:packageMsi`)
- [x] Refresh library button on the home page (small icon next to Shuffle all; Mac also ⌘R)
- [x] Renamed to **Groove** everywhere: app names, Windows installer, bundle/package IDs (`dev.filippo.groove`), Kotlin packages, `GrooveCore` framework, Mac target, debug variables (`GROOVE_*`). Fresh data on every device (new IDs); the Windows MSI keeps its upgrade UUID, so it replaces the old install. `NAVI-CONTINUITY:` marker kept so server-side Continuity data still matches
- [x] App icon: frosted-glass record on a "Deep night" navy/indigo gradient (`icons/groove.png`, `icons/make.sh` generates all sizes). Mac `.icns` (system applies the rounded shape), Android adaptive icon with a monochrome layer so it follows themed icons, Windows `.ico` and desktop window icon with rounded corners
- [ ] **Check:** Groove icon on the Mac Dock and Windows (Android themed icon verified by the user) (build MSI on the PC; it should replace Navi Player) (old Navi Player on Android: uninstalled by the user) to Groove
- [x] README
