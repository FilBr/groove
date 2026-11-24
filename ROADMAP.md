# Navi Player — work log & roadmap

Personal Navidrome/OpenSubsonic client: native SwiftUI Mac app, Compose Android + Windows apps on a shared Kotlin core, Continuity hub (Ktor, Docker on the home server), optional SoulSync.

Legend: `[x]` done · `[~]` in progress · `[ ]` to do

## Now

### Mac resource usage (target: Feishin + mpv ≈ 14% CPU playing, ~0% paused)

- [x] Lyric preview `TimelineView` re-laid out the whole window 4×/s → replaced with `lyricLine` that changes only when the line does (paused: 55% → 0.1% in release)
- [x] Ambient mesh moved to Core Animation (pre-rendered frames, CA cross-fades and drift)
- [x] `now` only republished when something other than the position changes; Now Playing info only updated on real changes or seeks
- [x] Animated `symbolEffect` waveform on the playing track row cost ~50% CPU → replaced with a Core Animation equaliser (`EqualizerIcon`)
- [x] Result: paused ≈ 0.1%, playing ≈ 2% baseline with short bursts from FLAC decoding/streaming (~3–8% average) vs Feishin + mpv ≈ 14%

- Rule of thumb: no `TimelineView`, `symbolEffect` or `repeatForever` SwiftUI animations in always-visible views; use Core Animation layers instead

- [ ] Ask whether scrolling now feels smooth; if not, profile a real scroll (large shadows / materials are the next suspects)
- [ ] Shimmer skeletons use `repeatForever` — fine while loading, but check they stop once content appears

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

- Note: the `ui` module doesn't compile until App.kt/AppState.kt are rewritten

## Roadmap

### Casting & home network (high priority)

- [ ] Per-network server address: local URL on a given SSID (like Home Assistant/Immich), public URL elsewhere; switch automatically on network change
- [ ] Casting to the Yamaha RX-V4A — must work reliably (investigate MusicCast API, DLNA/UPnP AVTransport, AirPlay 2 from Mac; compare with what Symfonium uses)
- [ ] Device picker integration: cast targets alongside Continuity devices

### Device switching (Spotify Connect–style)

- [x] Continuity through Navidrome only (no hub): each device keeps a hidden "Navi Player · " playlist whose comment holds its status + outgoing commands; the session queue is the server play queue; devices poll every 3 s (1 s while someone has the app on screen, 5 s in the background while playing, paused otherwise)
- [x] Hand off, pull to this device ("This device" in the picker), remote play/pause/seek/skip/load with ~1 s latency; the device you leave pauses itself
- [x] Mailbox playlists hidden from our library views; stale ones (30 days) cleaned up; device goes offline on quit (Mac/desktop)
- [x] Integration test against a local Navidrome (`NAVI_IT_SERVER=http://localhost:4533 ./gradlew :core:desktopTest`)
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
- [ ] Verify the Connect notification on the phone while the Mac plays
- [ ] Remove the temporary `NaviContinuity` debug logging once Connect is verified
- [ ] "Continue on this device" card on Home when another device is playing
- [ ] Mac: find why AVPlayer misses the end of some streamed FLACs (watchdog covers it for now)
- [ ] Optional hub as a sidecar next to Navidrome for instant control (only if polling feels too slow)
- [ ] Hub: deploy Dockerfile + compose behind Pangolin (needs approval before deploy)

### Offline

- [ ] Download albums / playlists for offline listening
- [ ] Rolling cache of recently streamed tracks (size limit, LRU)
- [ ] Offline indicators and offline-only mode

### Discovery (lean on SoulSync)

- [ ] Discovery section: SoulSync recommendations, similar artists, new releases from followed artists, charts — survey which SoulSync endpoints exist
- [ ] Request straight from discovery shelves

### Library features

- [ ] Multi-select tracks → batch add to playlist
- [ ] Album ratings (OpenSubsonic `setRating`)
- [ ] Discography filters like SoulSync: albums, EPs, singles, live, compilations, featured
- [ ] Track-variant filters: include/exclude instrumentals, live, remixes, acoustic, etc.
- [ ] Shuffle / repeat
- [ ] Home shelves (Recently Added, Recently Played, Most Played, Discover): tapping the section title opens a dedicated page with all items as a paged grid — [x] Android/desktop Compose, [ ] Mac

### SoulSync

- [x] Missing releases/tracks on artist, album and search pages; request tracks/albums/many albums; wishlist & download status
- [x] Pages reload when downloads finish (now, +15 s, +45 s, +2 min); Cmd+R refreshes any page
- [x] "Awaiting scan" label for finished downloads not yet in Navidrome; "Open in library" on SoulSync album pages
- [ ] Optionally trigger a Navidrome scan when a download completes (needs admin user)

### Other

- [ ] Windows build on the PC (`gradlew.bat :desktopApp:packageMsi`)
- [ ] Refresh library button on the home page (top right, small icon)
- [ ] App icon
- [ ] README
