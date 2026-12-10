# ParcTube — Plan

A personal, ad-free YouTube client for Android TV / Google TV, built as a better SmartTube:
cleaner UI, faster, and with the quality-of-life features SmartTube is missing or hides deep in settings.

UI mockups: https://claude.ai/artifact/TrGXyYBzdmHufZf63zFLSJ

## Decisions (locked in)
- **Home:** Layout A (Cinematic) with an **expandable sidebar**: collapsed icon rail by default; pressing Left or focusing the rail expands it to a labelled panel with pinned channels, dimming the content behind it.
- **Player:** Player B (Rich OSD + seek preview + quick toggles + queue panel).
- **Data layer:** reuse SmartTube's MediaServiceCore, via **our own fork** so we can improve it (see section 1b).
- **Target device:** **JVC LT-43CF810 Fire TV Edition** (43" 4K, HDR10 / HLG / Dolby Vision, 60 Hz, Fire OS). Other Fire TV / Android TV devices are best-effort.

---

## 1. Architecture decision

| Option | What it means | Verdict |
|---|---|---|
| A. Fork SmartTube, restyle | Keep its Leanback UI + old ExoPlayer fork, change themes and add features | Fast start, but Leanback limits the UI and the codebase is large and old-style Java. Perf ceiling stays the same. |
| **B. New app, reuse SmartTube's data layer** | New Kotlin app with **Compose for TV** + **Media3 ExoPlayer**; reuse **MediaServiceCore** (SmartTube's YouTube API/auth/extraction library) as a git submodule | **Recommended.** We get a modern UI and player, and keep riding upstream fixes for the hardest part (YouTube API changes, signature/n-param deciphering, sign-in). |
| C. New app on NewPipeExtractor | Same as B but with NewPipe's extractor | Fallback if MediaServiceCore is too tangled to consume. No TV sign-in / subscriptions sync out of the box. |

Licence: SmartTube and MediaServiceCore are GPL-3.0, so ParcTube is GPL-3.0 too (fine for personal use; keep the repo private or GPL-compliant).

### 1b. Improving MediaServiceCore
We consume it as a git submodule pointing at a ParcTube fork, and merge upstream regularly so YouTube-breakage fixes keep flowing in. Our changes stay small and upstream-friendly where possible:
- A Kotlin coroutine/Flow facade over its RxJava-style callbacks (in our app, not the fork) so the UI never blocks
- Response caching (feed, channel, playlist pages) with TTLs, for instant cold starts
- Parallel fetching of home shelves instead of sequential
- Request deduplication (the same video's metadata fetched once for card, prefetch and player)
- Trim unused code paths from our build with R8 to cut app size and startup time
- Anything generally useful gets offered back upstream as a PR

### Stack
- Kotlin, Jetpack **Compose for TV** (`androidx.tv:tv-material`), single-activity
- **Media3** ExoPlayer + MediaSession (DASH/HLS, AV1/VP9/HEVC, tunneled playback where supported)
- MediaServiceCore (submodule) behind a thin `YouTubeRepository` interface so it can be swapped
- Hilt for DI, Kotlin coroutines/Flow, Room for local data (watch state, per-channel prefs, queue), DataStore for settings
- Coil for images with aggressive disk cache + thumbnail size selection per card size
- Baseline Profiles + R8 full mode; macrobenchmark module for startup and scroll jank

## 2. Performance goals

| Metric | SmartTube (rough) | ParcTube target |
|---|---|---|
| Cold start to focused home row | 2–4 s on a budget Fire TV | < 1.5 s |
| Video start (tap → first frame) | 1.5–3 s | < 1 s for cached manifests |
| Home scroll | occasional jank on low-end boxes | no visible jank on the JVC TV |

How:
- Show cached home feed instantly, refresh in background (stale-while-revalidate)
- Prefetch the player manifest for the focused card after ~400 ms of focus
- Request thumbnails at the exact rendered size; low-res placeholder first
- Baseline Profiles for startup and the home → player path
- Keep the OSD and overlays lightweight composables; no full-screen recomposition on seek

### Target device: JVC LT-43CF810
- Budget TV-integrated Fire TV: reviews of this JVC line note the built-in processor struggles to keep the stock Fire TV UI smooth, so **performance on weak hardware is the #1 constraint**: every screen is profiled on this TV.
- **Fire OS 7.7.1.7** = Android 9 (API 28). ParcTube uses **minSdk 28, targetSdk 34**; no Android 10+ only APIs without a fallback.
- Measured on the TV (in-app Device info): **Amazon AFTJULI1 "juliana"**, Fire OS build PS7717.5744N, **MediaTek M7632, 4 cores, 32-bit only (armeabi-v7a)**, **1.74 GB RAM (~0.57 GB free)**, app heap 192 MB normal / 384 MB large, panel 3840×2160@60.
- Consequences: armeabi-v7a-only APK; small image caches (RGB_565, capped memory cache, disk cache); one player instance; avoid large in-memory feeds. Codec defaults pending the decoder list from Device info.
- Panel is 4K/60: cap default quality at 2160p60 only if decode holds up, else 1080p60; HDR10/HLG passthrough when the stream offers it.

### Fire TV specifics
- **No Google Play Services** on Fire OS: sign-in uses the TV device-code flow (enter a code on your phone), which MediaServiceCore already supports. No Play-dependent libraries anywhere.
- **Low RAM** (1–2 GB on most sticks): small image caches, no heavy blur effects, keep only one player instance; test on a stick, not just an emulator.
- **Codecs:** prefer AV1 only where the hardware decodes it (e.g. Fire TV Stick 4K Max 2nd gen); otherwise VP9/H.264. Detect via `MediaCodecList` at runtime, not by model name.
- **Remote:** no colour buttons or number pad. Remappable actions use Menu (≡), long-press OK, long-press Back, and Rewind/Fast-forward. Fast-forward/Rewind = seek with preview; Menu in the player = Quick Settings drawer.
- **Install/update:** sideload via ADB or the Downloader app; the in-app updater pulls APKs from this repo's GitHub releases.
- **Launcher:** Fire TV needs a 320×180 banner and a launcher-visible `LEANBACK_LAUNCHER` intent; optional voice search via Fire TV's search intent.

## 3. Feature list

### Core (parity with SmartTube)
- Google account sign-in (TV device-code flow), multiple accounts
- Home, Subscriptions, Library (history, playlists, watch later), Channels, Search (voice + keyboard)
- Ad blocking (no ads in feed or player), SponsorBlock, DeArrow (optional)
- 4K/HDR/high-FPS, codec preference, background audio, PiP
- Comments, live chat (read-only), chapters

### QOL additions (the "better" part)
**Playback**
- Per-channel memory: speed, quality, captions, skip rules (e.g. always 1.5× for one channel)
- One-tap quick-settings drawer from the player (mockup: Quick Settings Drawer)
- Loudness normalization across videos
- "Ends at 21:55" clock in the OSD; sleep timer (after this video / N minutes)
- Seek preview thumbnails (storyboards) + chapter names on the seek bar
- SponsorBlock segments drawn on the seek bar with per-category behaviour (auto / ask / show only)
- Smart resume: resume position synced from YouTube history, plus local "start over" / "resume" choice

**Feed & discovery**
- Subscriptions filters: Unwatched, Videos only, Hide Shorts, Hide Live, Hide watched, min/max duration
- Hide videos/channels from feed (local blocklist + keyword filters)
- Pinned channels in the sidebar with "new" dots
- Real **queue**: add to queue from any card, reorder, persists across sessions
- "Mark as watched" / "Mark unwatched" from a long-press menu
- Shorts handled as an optional separate shelf or hidden completely

**Quality of life**
- Remappable remote buttons (e.g. long-press OK = add to queue, color buttons for speed)
- Profiles / kid mode with channel allow-list
- Settings export/import (JSON) and backup to Drive or a URL
- Crash-safe: local watch state survives app updates
- In-app updater from GitHub releases (personal sideload)

**Nice-to-have (later)**
- Watch on phone → cast-style handoff to TV (DIAL / link code)
- Downloads for offline (storage permitting)
- Ambient mode (background tint from current video)

## 4. UI direction

Chosen: **Home A + expandable sidebar** and **Player B**. All options explored on the canvas:

- **Home A — Cinematic**: icon rail + "continue watching" hero + rows. Best for lean-back browsing.
- **Home B — Sidebar + Grid**: labelled sidebar with pinned channels, filter chips, 4-column grid. Closest to SmartTube but denser and cleaner; best for subscription power users.
- **Home C — Leanback Focus**: the focused video takes over the background with title, badges, description; one row at the bottom.
- **Player A — Minimal OSD**: title, seek bar with chapter gaps and SponsorBlock segments, a few pills.
- **Player B — Rich OSD + Queue**: seek preview thumbnail, colour-coded segments, quick toggles, queue side panel.
- **Quick Settings Drawer**: per-channel speed memory and the most-used toggles, one button away.

Shared design system: dark only, Inter + Space Grotesk, one accent colour (configurable), 3 px focus ring + slight scale on focus, all targets ≥ 48 dp.

## 5. Milestones

1. **Skeleton** — Gradle project, Compose for TV, MediaServiceCore submodule wired, sign-in, read Subscriptions feed.
2. **Home + browse** — chosen home layout, channels, search, library; caching layer.
3. **Player** — Media3 player, chosen OSD, quality/codec selection, SponsorBlock, chapters, storyboards.
4. **QOL pass 1** — per-channel prefs, quick settings, queue, feed filters, ends-at clock, sleep timer.
5. **Perf pass** — baseline profiles, macrobenchmarks, prefetch, thumbnail sizing.
6. **QOL pass 2** — remappable buttons, settings backup, updater, profiles.

## 6. Status

**0.2 (in progress):** all screens built (Home, Search, Subscriptions, Library, Channel, Playlist, Settings, Player B with SponsorBlock, chapters, seek preview, queue, quick settings, sleep timer, per-channel speed, loudness normalization) and self-update from GitHub Releases. Not yet: SABR-only streams, comments, live chat, remappable buttons, profiles.

### Earlier
Plan approved. Next: milestone 1 (skeleton). First step on the TV: enable ADB debugging (Settings → My Fire TV → Developer options) so builds can be sideloaded and device specs read.
