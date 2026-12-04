# Groove

A personal music player for [Navidrome](https://www.navidrome.org) (or any OpenSubsonic server), for macOS, Android and Windows.

- **macOS**: native SwiftUI app with an AVPlayer engine.
- **Android**: Compose app with a media3/ExoPlayer engine and a media session (notification, lock screen, Bluetooth controls).
- **Windows / desktop**: Compose Desktop app using libmpv for playback (bundled in the installer).

All three share a Kotlin Multiplatform core that holds the Subsonic client, the player queue, Continuity, autoplay and SoulSync.

## Features

- Home shelves, albums, artists, playlists and search, with curated UI presets (`Editorial`, `Quick Access`, `Collector`, `Minimalist`) and per-section style customization (Tiles, Compact, 2-row grid, Cards, List) directly on each section and in Settings.
- Album and song ratings, favourites, and multi-select to add tracks to playlists.
- Shuffle, repeat and autoplay. Autoplay queues similar songs through `getSimilarSongs` (AudioMuse-AI).
- Synced lyrics.
- **Continuity** (works like Spotify Connect): every device publishes its state to a hidden playlist on the server. You can see and control what plays on another device, pull playback over, or send it to another device. No extra server is needed.
- Optional local server address, used automatically whenever it answers (for example at home).
- Optional SoulSync integration: see what's missing from albums and discographies, request it, and follow the wishlist and downloads.

## Layout

| Module       | What it is                                                                             |
|--------------|----------------------------------------------------------------------------------------|
| `core`       | Kotlin Multiplatform: Subsonic client, player controller, Continuity, caches. Exported to Swift as the `GrooveCore` XCFramework |
| `ui`         | Compose Multiplatform screens shared by Android and desktop                            |
| `androidApp` | Android app: ExoPlayer engine, media session service                                   |
| `desktopApp` | Desktop (Windows) app: libmpv engine (JNA)                                             |
| `macApp`     | SwiftUI app (SwiftPM) on top of `GrooveCore`                                             |
| `hub`        | Optional sidecar next to Navidrome (`<server>/groove/`): Continuity and search history away from home, per user. See `hub/deploy/` |

## Building

You need JDK 21, for example `export JAVA_HOME=/opt/homebrew/opt/openjdk@21`.

```sh
# macOS app -> macApp/build/Groove.app
./macApp/build.sh

# Android debug APK, then install over adb
./gradlew :androidApp:assembleDebug
adb install -r androidApp/build/outputs/apk/debug/*.apk

# Desktop: run, or package an MSI (on Windows)
./gradlew :desktopApp:run
gradlew.bat :desktopApp:packageMsi
```

The Windows installer bundles `libmpv-2.dll`. Running the desktop app elsewhere needs libmpv installed (`brew install mpv` on the Mac).

## Tests

Check cross-platform Settings parity against `settings-spec.json`:

```sh
python3 scripts/check-settings-parity.py
```

The Continuity integration test runs two simulated devices against a real Navidrome:

```sh
docker run -d --name navi-nd-test -p 4533:4533 deluan/navidrome   # create user test/test
GROOVE_IT_SERVER=http://localhost:4533 ./gradlew :core:desktopTest --tests '*ServerContinuityIT*'
```

## Status

This is a personal project: it isn't distributed, signed or published to any store. See `ROADMAP.md` for what's done and what's next.

## Licence

Groove is free software under the [GNU General Public License v3.0](LICENSE): you can use, study, share and change it, and anything you distribute based on it must stay under the same licence. The Windows build bundles libmpv, which is GPL/LGPL.
