# Contributing to Groove

Thanks for your interest in contributing to Groove! Groove is a cross-platform music player with a shared Kotlin Multiplatform core, native SwiftUI apps on Apple platforms, and Compose Multiplatform on Android, Windows, and Linux.

## Before you start

- **Bug reports & questions:** Use [GitHub Discussions](https://github.com/FilBr/groove/discussions) for setup help or general questions, and [Issues](https://github.com/FilBr/groove/issues) for reproducible bugs or focused feature requests.
- **Large changes:** Open an issue or discussion first before implementing a new music server provider, major UI redesign, or protocol change so we can agree on the approach and avoid duplicated work.

## Architecture guidelines

Keep business logic shared and platform layers thin:

- **`core/`** — Put music server providers, library/FTS5 indexing, player queue, Continuity, AutoRadio, downloads, discovery/acquisition, and shared models here so every platform gets them.
- **`GrooveKit/`** — Shared Swift package (`AppModel`, `AVEngine`, `ImageLoader`, theming) used by both `macApp` and `iosApp`.
- **`macApp/` & `iosApp/`** — Native SwiftUI views, platform audio/media hooks, CarPlay, and SiriKit.
- **`ui/`** — Shared Compose Multiplatform screens and components used by Android, Windows, and Linux.
- **`androidApp/` & `desktopApp/`** — Thin platform hosts (ExoPlayer/Media3/Android Auto on Android; `libmpv`, MPRIS2, tray, keyring on desktop).
- **`hub/`** — Optional Continuity sidecar. Keep it credential-free (verify tokens upstream, never persist plaintext secrets or user data).

### Cross-platform settings parity

All five client platforms follow a single contract in `scripts/settings-spec.json`. If you add, rename, or remove a setting, update `scripts/settings-spec.json` and wire it across all applicable platforms so `python3 scripts/check-settings-parity.py` passes.

## Local setup & testing

Requires JDK 21 (plus Xcode on macOS if touching Apple targets). You can test UI changes without connecting to a personal music server using deterministic offline demo mode:

```sh
./gradlew :desktopApp:run --args="--demo"
```

Run the verification suite before opening a pull request:

```sh
# Full cross-platform suite (contracts, settings parity, JVM/Compose/Android tests, plus GrooveKit Swift tests on macOS)
./scripts/test-all.sh
```

Or run targeted checks:

```sh
python3 scripts/check-settings-parity.py
python3 scripts/check-contracts.py
./gradlew :core:desktopTest :hub:test :ui:desktopTest :desktopApp:test :androidApp:testDebugUnitTest
```

If you modify `core/` and need to build or test `macApp` / `iosApp` locally, rebuild the XCFramework first:

```sh
./gradlew :core:assembleGrooveCoreReleaseXCFramework
cd GrooveKit && swift test
```

## Pull request rules

- **Keep PRs focused:** One bug fix or feature per PR. Avoid unrelated refactors or formatting churn in untouched files.
- **Include tests:** Add or update unit/UI tests for bug fixes and new behavior (especially in `core/` and `hub/`).
- **Attach screenshots for UI changes:** Before/after screenshots make visual review much faster.
- **No personal data or secrets:** Never commit real server URLs, personal domains, API keys, tokens, or local machine paths. Use `*.example.com`, `*.test`, or `--demo` fixtures in tests and screenshots.
- **Keep comments minimal:** Prefer clear code over verbose comments; when a comment is needed, keep it brief and explain *why*, not *what*.
- **AI-assisted contributions:** AI tools are welcome, provided you understand, test, and take responsibility for every line in your PR. Unreviewed or untested PRs will be closed.
- **All CI checks must pass** before merge.

## Licensing

By contributing to Groove, you agree that your contributions will be licensed under the [GNU General Public License v3.0 or later](LICENSE).
