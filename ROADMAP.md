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

- [x] Per-network server address: optional local URL (Settings → Home network / Mac Settings → Network), used whenever it answers a ping; re-checked on network change and every 2 min; queue stream URLs swap over (playing song restarts in place when leaving home). Reachability instead of SSID, so no location permission
- [ ] Try the local address at home: set it in Settings on each device and confirm the status line says "Connected through the local address"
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
- [x] Verified on the phone: notification shows "Song · Artist · On Filippo's MacBook Pro"; pause/next from it control the Mac (~2–3 s with the screen off)
- [x] Mac: Playback › Play On menu (device switching from the menu bar)
- [x] A device that just handed off or follows a paused remote keeps polling (background too) so its notification stays current
- [ ] Remove the temporary `NaviContinuity` debug logging once Connect is verified
- [x] "Continue on this device" card on Home when another device is playing (Mac + Android/desktop; "Play here" pulls the session)
- [x] Idle devices in the background used to stop polling entirely; they now look every 60 s, so one that starts playing elsewhere shows up (Android may still freeze a cached app; then it shows on open)
- [ ] Mac: find why AVPlayer misses the end of some streamed FLACs (watchdog covers it for now)
- [ ] Optional hub as a sidecar next to Navidrome for instant control (only if polling feels too slow)
- [ ] Hub: deploy Dockerfile + compose behind Pangolin (needs approval before deploy)

### Offline

- [ ] Download albums / playlists for offline listening
- [x] Rolling cache of recently streamed tracks (size limit, LRU) — Android: media3 SimpleCache, 2 GB LRU keyed by song id, Settings → Storage shows usage + Clear
- [ ] Check by hand that a replayed song comes from the Android cache (airplane mode)
- [ ] Rolling cache on Mac (AVAssetResourceLoader or a local caching proxy) and desktop/VLC
- [ ] Offline indicators and offline-only mode

### Discovery (lean on SoulSync)

- [ ] Discovery section: SoulSync recommendations, similar artists, new releases from followed artists, charts — survey which SoulSync endpoints exist
- [ ] Request straight from discovery shelves

### Library features

- [x] Multi-select tracks → batch add to playlist. Mac: click / ⌘-click / ⇧-click rows, right-click → Add to Playlist (existing or New Playlist…). Android/desktop: long-press → Select, then a floating bar with Play / Add to playlist; picker dialog with existing playlists or a new name
- [x] Remove songs from a playlist (Mac: right-click, works on the selection; Android/desktop: long-press → Remove from playlist)
- [ ] Reorder playlist tracks (drag)
- [x] Album ratings (OpenSubsonic `setRating`): stars under the album header on Mac and Android/desktop; tap the current rating to clear
- [x] Song ratings in the Android/desktop track list: long-press menu with stars, favourite, go to album/artist; favourites show a small heart in the row
- [ ] Visually check tonight's UI changes (screens were locked): album rating stars, shuffle/repeat buttons, home refresh icon, Mac shelf "see all" pages, Home "Playing on …" card, Compose track long-press menu, multi-select + playlist picker (both apps)
- [x] Discography filters like SoulSync: albums, EPs, singles, live, compilations, featured ("Appears on": search3 songs crediting the artist on other artists' albums)
- [ ] Check "Appears on" against the real library (test server has no features); search3 caps at 500 songs, so very prolific artists may miss some
- [x] Track-variant filters: skip live / instrumental / remix / acoustic / demo / karaoke versions (title patterns) when shuffling and in autoplay; Settings → Playback on both apps; never empties a queue
- [ ] Variant filters on artist/album pages too (hide or dim versions), if wanted
- [x] Shuffle / repeat (Spotify-style: current song stays, the rest is shuffled; turning it off restores the order; repeat off/all/one; saved across launches; follows the session across devices and works as a remote control; Mac menu ⌃⌘S / ⌃⌘R)
- [x] Shuffle / repeat buttons in the Android notification (media button preferences + player shuffle/repeat state; icons follow the mode)
- [ ] Check the notification shuffle/repeat buttons by hand (phone was dozing; custom actions confirmed in `dumpsys media_session`)
- [x] Home shelves (Recently Added, Recently Played, Most Played, Discover): tapping the section title opens a dedicated page with all items as a paged grid — [x] Android/desktop Compose, [x] Mac (title + chevron opens the grid; random = one page of 60)

### SoulSync

- [x] Missing releases/tracks on artist, album and search pages; request tracks/albums/many albums; wishlist & download status
- [x] Pages reload when downloads finish (now, +15 s, +45 s, +2 min); Cmd+R refreshes any page
- [x] "Awaiting scan" label for finished downloads not yet in Navidrome; "Open in library" on SoulSync album pages
- [ ] Optionally trigger a Navidrome scan when a download completes (needs admin user)

### Other

- [ ] Windows build on the PC (`gradlew.bat :desktopApp:packageMsi`)
- [x] Refresh library button on the home page (small icon next to Shuffle all; Mac also ⌘R)
- [ ] App icon
- [x] README
