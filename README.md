# Minilyrics Android

Native Android floating synced-lyrics overlay, companion to [minilyricsv2](https://github.com/py7hon/minilyricsv2) for Windows.

Built with pure Kotlin and Android Views/Canvas (`minSdk 26`, `targetSdk 34`) — no Gradle, AndroidX, Compose, or WebView.

## Features

- **Floating Overlay:** Lyrics-only overlay (`SYSTEM_ALERT_WINDOW`) driven by a `Choreographer` vsync loop, with solo/duet alignment, backing vocals, 30+ built-in effects, a custom ASS/keyframe effect editor, and keyboard (IME) avoidance.
- **Lock Screen & AOD:** Full-screen lyrics activity (`AodActivity`), `DreamService` screensaver, and ongoing lock-screen notification.
- **Transliteration & Translation:** Romaji/romaja/pinyin sub-lines and automatic lyric translation cached per track.
- **Themes & Fonts:** 16 preset themes + Custom color pickers, local `.ttf`/`.otf` import, and a live Google Fonts browser.
- **Lyrics Providers:** Apple, LyricsPlus, LrcRed, bLyrics, Unison, AMLL, LRCLIB, NetEase, and RMM (reimplemented from endpoint specs following Morphe's default order; no Morphe code copied). Provider order and per-track selection are configurable in-app.

## Setup

1. Install `minilyrics-floating.apk` (debug) or `minilyrics-release.apk` (release).
2. Open **Minilyrics** and grant **Display over other apps** (`SYSTEM_ALERT_WINDOW`).
3. Grant **Notification access** so `MediaListener` can read active `MediaSession` metadata and playback position.
4. Start playback in your music app and tap **Mulai overlay** (or use **Manual test mode** if notification access is not granted).

## Build & Test

Requires JDK 17, Android SDK (`platforms;android-34`, `build-tools;34.0.0`), and `kotlinc`:

```bash
# Build debug (minilyrics-floating.apk) and release (minilyrics-release.apk)
cd android && ./build.sh

# Run pure-JVM unit tests
cd android && ./test.sh

# Check lyric provider endpoint availability
cd android && ./check_providers.sh
```

GitHub Actions workflows in [.github/workflows](.github/workflows) run tests and APK builds automatically on push/PR.

## Privacy

Track metadata (title, artist, album, duration) is queried against the configured lyrics providers. No user accounts or embedded API keys are used; lyrics and fonts are cached locally on-device.

## License

Licensed under the **MIT License** — see [LICENSE](LICENSE).
Third-party attributions and licenses are listed in [NOTICE](NOTICE).
