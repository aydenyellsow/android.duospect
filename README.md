# Duospect Android Client (v2)

Native Kotlin + Jetpack Compose Android client backed by the existing Duospect Cloudflare Worker (`https://mcp.duospect.workers.dev`) and Supabase OAuth 2.1 Server (`https://nfbjrsllqknjrmmdagrz.supabase.co/auth/v1`).

## Supported Android Versions & Build

- **Supported Android versions:** Android 8.0 Oreo (API 26) through Android 16 (API 36) (`minSdk = 26`, `targetSdk = 36`, `compileSdk = 36`, `versionCode = 2`, `versionName = "2.0.0"`).
- **Application ID & Signing:** Preserves `com.aistudio.duospect.qvrxmn` and the root `debug.keystore` signing certificate (`SHA-256: 4f872d03...57668a`) so v2 installs directly as an update over v1.
- **Deliverable APK:** `duospect.apk` in the repository root (copied from `app/build/outputs/apk/debug/app-debug.apk`).

## What's New in v2

- **Continuous Zoomable Time Canvas:** Opens near the current time (~5-hour default span), pans smoothly across past, future, empty days, and midnight boundaries, and pinches to zoom the time axis around the pinch midpoint from **24 hours** (widest) down to **1 minute** (closest) while keeping text size and lane width stable.
- **Unified Timestamp-to-Pixel Geometry:** Shared millisecond-precision mapping drives the left pinned adaptive ruler (`10s`–`6h` ticks), entry start/end positions, zero-duration marks, thin strokes, progressive text reveal (no ellipsis-only cards), and independent `48.dp` touch targets.
- **Simplified Chrome:** Restored `24.dp` empty band below the status-bar inset above the sticky top-date header, removed day arrows and bottom-left profile button, moved Account/Zoom/Refresh/Sign-Out into the header menu sheet, replaced card mode badges with dashed (Prospect) vs solid (Retrospect) edges, and replaced the extended button with a compact icon-only pencil FAB (`"New entry"`).
- **Virtualized Rendering & Windowed Loading:** Renders/hit-tests only visible time ranges and lanes + buffer, fetches paginated 24-hour UTC windows with bounded Space concurrency, coalesces duplicate requests, prefetches in travel direction, and evicts distant chunks/entries.

## Physical Phone Verification Checklist

- [ ] **Install Update Over v1:** Sideload `duospect.apk` over v1 without uninstalling; confirm existing OAuth session restores seamlessly.
- [ ] **Continuous Pan & Pinch Zoom:** Drag continuously across empty days and midnight; pinch-zoom between 24h and 1m and verify the timestamp under your fingers stays anchored and ruler ticks adapt cleanly.
- [ ] **Crowded Afternoon Density:** Open an afternoon with a 2-hour Prospect (`16:32–18:32`), sequential second-long sessions, and 6+ simultaneous entries; confirm exact ruler alignment, horizontal lane panning with overflow cue, progressive card text reveal, and tap reachability on tiny strokes/zero-duration marks.
- [ ] **Simplified Header & Pencil FAB:** Verify the `24.dp` empty band below status bar, sticky top-viewport date header, absence of day arrows/bottom-left button, and `"New entry"` pencil FAB + header account/sign-out menu.
- [ ] **CRUD & Offline/Partial Space Recovery:** Create, edit, and creator-delete entries; verify partial Space failures and network retries preserve the viewport anchor.
