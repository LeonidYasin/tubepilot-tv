**English** · [Русский](README.ru.md)

# TubePilot TV — Android TV & Phone YouTube Browser with AI Summary, Live Voice Dubbing & MCP

[![Release](https://img.shields.io/github/v/release/LeonidYasin/tubepilot-tv?display_name=tag&style=flat-square)](https://github.com/LeonidYasin/tubepilot-tv/releases)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg?style=flat-square)](LICENSE)
[![Platform](https://img.shields.io/badge/Platform-Android%20%7C%20Android%20TV-3ddc84?style=flat-square)](#quick-start--installation)
[![Kotlin](https://img.shields.io/badge/Kotlin-Android%20WebView-7F52FF?style=flat-square)](#build-on-device-arm64-android--desktop)
[![Website](https://img.shields.io/badge/Website-GitHub%20Pages-0ea5e9?style=flat-square)](https://leonidyasin.github.io/tubepilot-tv/)

**TubePilot TV** is a lightweight, open-source Kotlin **Android TV** (Xiaomi Mi Box 4, Vontar X3, Leanback boxes) and **Android Smartphone** YouTube & web browser built on the system `WebView` + `Media3 / ExoPlayer`. It adds full TV D-Pad remote navigation across Desktop, Mobile (`m.youtube.com`), and Smart TV (`youtube.com/tv`) layouts, **real-time AI subtitle voice dubbing (`🗣` Male/Female TTS)**, a **Gemini-style AI summary & transcript dock (`✨ AI`)**, **2–4 simultaneous split-screen tabs (`⊞`)**, an embedded **Streamable HTTP MCP server (`:8778/mcp`)**, and **per-domain direct routing via [TunXBox](https://github.com/LeonidYasin/TunXBox)**.

- [Project Website & Guide](https://leonidyasin.github.io/tubepilot-tv/) · [Download Latest APK (`v0.19.14`)](https://github.com/LeonidYasin/tubepilot-tv/releases/latest) · [Русская документация](README.ru.md) · [Navigation & Troubleshooting](README.ru.md#поиск-тв-приставки-и-обновление-по-wi-fi)

<p align="center">
  <img src="screenshots/tv-ai-dock-comments.png" alt="TubePilot TV side AI Summary, Transcript and Comments Dock on Android TV" width="760">
</p>

## Key Capabilities

| Area | What TubePilot TV Provides (`v0.19.47`) |
|---|---|
| **📺 Two Dedicated Modes (`TvMainActivity` Leanback + `MainActivity` Phone/Browser)** | TunXBox-style dual UI: **Pure Android TV Leanback (`TvMainActivity` / `BrowseSupportFragment`)** by default on TV boxes (clean header without redundant yellow Search Orb, collapsible Left Sidebar Rail with `🔍 Поиск и Голос` and `📒 Журнал показов`, optional top-right **24h TV Clock**, unclipped cards with **active-row `✨ Суть` strip** and red YouTube watch-progress bars, **right-side `370dp` action & D-Pad-scrollable AI Summary dock** that reuses active DeepSeek chat sessions without resending transcripts, built-in **D-Pad Russian `ЙЦУКЕН` / English `QWERTY` virtual keyboard + `SpeechRecognizer` (`ru-RU`) + Phone QR remote input**, toggleable **Auto-Refresh Recommendations** setting so home feeds never vanish unexpectedly until `🔄 Обновить ленту`, searchable **Shown Videos Journal (`📒 Журнал показов`)** logging up to 500 shown feed/related/search videos across sessions, deep **Watch History** & **Playlists** with search, Watch player centered cleanly in both windowed and fullscreen modes with buttons ordered by frequency around `⏸ Пауза`, predictable `BACK` destination preservation, **single unified `YouTubeSeekBar` with true chapter-gap track segments (active chapter thickens on focus), "Most Replayed" popularity curve anchored directly on the track, adaptive precision seeking (`±5s` scaling to `±45s`), configurable buffer HUD placement (`Справа от видео / Под полосой / Скрыть`) showing honest buffered-ahead `%`, honest `videoWidth × videoHeight` resolution readout, non-blocking MSE playback, real-time WebAudio Speech Clarity DSP, whole-sentence 2-line balanced Subtitles (`buildDisplayCues`, `tOffsetMs` sentence splitting, never cutting mid-thought or leaving dangling prepositions) with official YouTube TV transparent shadow lower-edge defaults & full customization, plus quick `📑 Разделы` button**, **official PC YouTube settings**, interactive **End Screen** recommendations, and direct Wi-Fi OTA updates), plus one-click switch to **📱 Smartphone / Full Browser Mode (`MainActivity`)**. |
| **Universal D-Pad Navigation & Grab-and-Drag Mouse (`tv_nav.js v49`, `CursorOverlayView`)** | Crisp spatial highlight ring across **Desktop**, **Mobile (`m.youtube.com`)**, and **Smart TV (`youtube.com/tv`)** YouTube (with unified `#__tp_active_essence_strip` above active video rows, reliable `DPAD_UP` escape from YouTube masthead to toolbar), plus a virtual mouse cursor (`🖱`) with **Grab & Drag (`🖐`)** mode, direct `±10s` Player mode, and `BACK`/top-edge cursor D-Pad escape. |
| **Live AI Subtitle Voice Dubbing (`🗣`)** | Works across **Desktop**, **Mobile**, **TV (`youtube.com/tv`)**, **Shorts**, **Fullscreen**, **Split-Screen**, **`Media3 SurfaceView` player**, and arbitrary HTML5 `<video>` / article tabs. Uses `SubtitleCueMatcher` + Android `TextToSpeech` with auto-translated tracks (`tlang=ru`), Male/Female offline/network voice picker, speed (`0.85x–1.6x`), and original video audio ducking (`0%–100%`). |
| **Feed-Wide & Video `✨ Суть` Button (`yt_transcript.js`, `tv_nav.js v45`)** | Always-visible `✨ Суть` badge anchored over the top-right thumbnail of **every video card in YouTube feeds across all 3 modes (Desktop, Mobile, Smart TV)** and over active video players/fullscreen (`tv#/watch` instant SPA sync included). First view opens a **scroll-free 2–3 sentence summary** directly over the screen with D-Pad-focused action buttons right below: **`📖 Суть подробнее`**, **`📚 Суть полностью`**, **`▶ Смотреть`**, and **`◀ Назад`**, plus `⏱ Timestamps`, `💭 +Comments`, and `💬 Ask`. |
| **Lazy Background Web-AI Pool (`WebAiPoolManager` + `DirectApiClient`)** | Reuses signed-in cookies for `DeepSeek`, `Claude`, `ChatGPT`, `Qwen`, `Gemini`, `Grok`, or any OpenAI-compatible API (`192.168.x.x` PC LAN router / OpenRouter), keeping multi-turn per-video API sessions with transcript-first KV prefix order and capping concurrent alive tabs (default `1` on ≤ 2.5 GB RAM TV boxes). |
| **Split-Screen Multitasking (`⊞`)** | Open **2, 3, or 4** tabs side-by-side (`1×2`, `1+2`, `2×2`)—e.g. YouTube + Google Search + DeepSeek—and switch panes from the compact top bar without overlapping video buttons. |
| **Fast Ad/Tracker Stripping & DOM Virtualization (`AdTrackBlocker`)** | Lightweight in-process `204` blocker for `doubleclick.net`, `googlesyndication.com`, `googleadservices.com`, `/pagead/`, `/api/stats/ads`, `/api/stats/qoe`, `/api/stats/atr`, `/youtubei/v1/log_event`, `/ptracking`, and `play.google.com/log` (preserving `googlevideo.com`, `watchtime`, transcripts, and auth), paired with `content-visibility: auto` card/comment virtualization and zero-ripple/zero-shadow CSS on low-end TV GPUs. |
| **Native `Media3 / ExoPlayer` & H.264 Guard** | Optional dedicated `SurfaceView` native playback + WebView hardware `H.264 (avc1)` preference and >32fps clamping for stutter-free playback on low-RAM Android TV hardware, plus fixed bottom-pinned `youtube.com/tv` captions. |
| **Streamable HTTP MCP (`:8778/mcp`) & TunXBox Bypass** | Built-in LAN/localhost MCP & REST server for AI agents (Antigravity, OpenCode): search, page extraction, clicks, typing, scrolling, screenshots, remote key injection, **JS hot-reload (`/api/v1/js_override`)**, UDP `:8779` TV discovery, Wi-Fi APK OTA updates, live IP/country route bar (`🇷🇺 RU · ⚠️` anti-bot mismatch alert + scoped per-app `geetest.com`/`hcaptcha.com` alignment), WebView `setNetworkAvailable` VPN online sync (`WebViewNetworkHelper`, keeping `navigator.onLine` true for Yandex ID/Passport under TunXBox), and one-tap **🌐 Bypass VPN** rules synced with [TunXBox](https://github.com/LeonidYasin/TunXBox) (`:8766`). |
| **No Account Lock-In & System Menu** | Local `⭐ Favorites` bookmarks without Google login, TV code helper (`yt.be/activate`), encrypted `Android Keystore` autofill via QR, full System Menu (`About` live diagnostics, bundled `README`, remote `Help`). |

## Screenshots

| Desktop / TV Watch & Description Focus | Smart TV Leanback + Live Subtitle TTS (`🗣`) | Mobile Portrait Mode (`m.youtube.com`) |
|---|---|---|
| <img src="screenshots/tv-desktop-watch.png" alt="Desktop Watch Mode with D-Pad Ring" width="280"> | <img src="screenshots/tv-leanback-tts-subtitles.png" alt="Smart TV Leanback Mode with Live TTS Subtitles" width="280"> | <img src="screenshots/mobile-portrait-watch.png" alt="Mobile Portrait Watch Navigation" width="160"> |

## Quick Start / Installation

1. Download **`tubepilot-tv-v0.17.27-debug.apk`** from [**Releases**](https://github.com/LeonidYasin/tubepilot-tv/releases/latest).
2. Install on your **Android TV** box (`Xiaomi Mi Box 4`, `Vontar X3`, etc.) or **Android Phone**.
3. Open **Auto UA Profile** (switches cleanly between Desktop/TV in landscape and Mobile `m.youtube.com` in portrait) or pick `ПК` / `Мобильный` / `ТВ` from the Top Bar.
4. Hold **BACK** (`> 0.5s`) or press **`☰`** to open the TV Menu, choose your **D-Pad / Cursor / Player** remote mode, configure **🗣 Live Voice Dubbing**, or copy the LAN OTA token.

### Updating Android TV Over Wi-Fi (`scripts/push_to_tv.py`)

```bash
# Discover TV boxes on local Wi-Fi (UDP :8779 + /24 HTTP :8778 fallback):
python3 scripts/push_to_tv.py --discover

# Check honest install/pending status from a device:
python3 scripts/push_to_tv.py --host 192.168.0.100 --token <TOKEN> --status

# Push signed APK and trigger OTA notification/installer:
python3 scripts/push_to_tv.py --apk app/build/outputs/apk/debug/tubepilot-tv-v0.17.14-debug.apk --token <TOKEN>
```

## Build (ARM64 Android & Desktop)

```bash
# Standard desktop/CI build:
./gradlew testDebugUnitTest assembleDebug

# On-device ARM64 Android (AGY) build:
mkdir -p "$PREFIX/tmp"
GRADLE_USER_HOME="$HOME/.gradle" \
JAVA_HOME="$PREFIX/lib/jvm/java-17-openjdk" \
_JAVA_OPTIONS="-Duser.home=$HOME -Djava.io.tmpdir=$PREFIX/tmp -Dorg.sqlite.tmpdir=$PREFIX/tmp" \
bash gradlew --no-daemon testDebugUnitTest assembleDebug \
  "-Dorg.gradle.jvmargs=-Xmx2g -Duser.home=$HOME -Djava.io.tmpdir=$PREFIX/tmp -Dorg.sqlite.tmpdir=$PREFIX/tmp" \
  -Dkotlin.compiler.execution.strategy=in-process \
  -Pandroid.aapt2FromMavenOverride="$PREFIX/bin/aapt2"
```

The built APK is written to `app/build/outputs/apk/debug/tubepilot-tv-v0.17.14-debug.apk`.

## License & Contact

- **License:** GNU GPL v3.0 — see [LICENSE](LICENSE).
- **Author & Maintainer:** Leonid Yasin ([@LeonidYasin](https://github.com/LeonidYasin)) · [leonidyasin@gmail.com](mailto:leonidyasin@gmail.com)
- **Companion Project:** [TunXBox — Open-source Sing-Box & ByeDPI client for Android TV & Phone](https://github.com/LeonidYasin/TunXBox)
