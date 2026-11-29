<div align="center">

# SkinClub GW Finder

**Windows Desktop & Android Mobile Giveaway Tracker, Scanner, and Wireless QR Sync Suite (`v2.4.1`)**

[![Windows](https://img.shields.io/badge/Windows-10%20%2F%2011%20(.NET%204.8)-5426FF?style=for-the-badge&logo=windows)](SkinClubGWFinder.exe)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(APK%20v2.4.1)-FF005E?style=for-the-badge&logo=android)](SkinClubGWFinder-Mobile.apk)
[![Release](https://img.shields.io/github/v/release/Smokianlord/SkinClub-GW-Finder?style=for-the-badge&color=00E5FF)](https://github.com/Smokianlord/SkinClub-GW-Finder/releases)

Track active SkinClub creator giveaways and community quizzes across any language, see ticket odds, deposits, prize pools, and deadlines at a glance, and sync seamlessly between Windows PC and Android over Wi-Fi QR pairing.

**[Download Windows EXE](SkinClubGWFinder.exe)** · **[Download Android APK](SkinClubGWFinder-Mobile.apk)** · **[All Releases](https://github.com/Smokianlord/SkinClub-GW-Finder/releases)**

</div>

---

## Previews

### Windows Desktop — Dashboard & Finder (`v2.4.1`)
![SkinClub GW Finder Desktop](docs/screenshot.png)

### Windows Desktop — Integrated Wireless & QR Sync View
![SkinClub GW Finder Desktop Sync](docs/desktop-sync.png)

### Android Mobile App — Fullscreen Icon, Animated Splash & Wireless QR Sync (`v2.4.1`)
![SkinClub GW Finder Mobile Showcase](docs/mobile-showcase.png)

---

## Android Mobile App Review & Highlights (`v2.4.1`)

Built natively in **Kotlin + Jetpack Compose** inside [`mobile/`](mobile/), the companion Android app mirrors the full Desktop engine with standalone scanning support — no USB cables or cloud accounts required.

### What stands out in v2.4.1
- **Fullscreen Adaptive App Icon:** Full-bleed edge-to-edge SkinClub indigo & radiant 3D gift adaptive icon (`mipmap-anydpi-v26` + monochrome Material You icon) with **zero white borders** on any Android launcher shape.
- **Premium Animated Startup Splash:** Smooth Android 12–15 platform splash handoff into a GPU-accelerated Compose reveal (`StartupSplashOverlay`) with an orbiting neon ring, specular sheen across the 3D emblem, and a live initialization rail that holds until local data finishes loading — zero blank screens or `"Loading..."` flashes.
- **Fast, Lag-Free Performance (~2.5 MB APK):** Compiled with full **R8 minification & resource shrinking**, `@Immutable` Compose state models, cached `drawWithCache` radial backdrops, and off-main-thread scanning & storage I/O so scrolling long giveaway lists stays locked smoothly on mobile devices.
- **Full Desktop Feature Parity:**
  - All 5 views (`Creator`, `Quizzes`, `Joined`, `History`, `Logs`) with live count badges and persistent per-tab sorting.
  - Defaults to **All fields** filter on launch so searching works immediately across creator names, promocodes, deposits, prizes, URLs, and deadlines.
  - Built-in standalone online scanner (**Deep Search** across Telegram, YouTube, creator `.club` domains, and Community Quizzes) with an offscreen `WebView` fallback for JavaScript-rendered giveaway pages.
- **Effortless Wireless QR Sync:** Point the phone's CameraX scanner at the Desktop **Sync** QR code to merge giveaways, quizzes, and join/unjoin actions over local Wi-Fi in seconds, plus one-tap **Quick Sync**, **My QR Code**, and JSON **Import / Export Giveaway List**.

---

## Windows Desktop Features

### Finding & Reading Giveaways
- **Deep Search:** Searches Telegram, YouTube, web results, and ~50 built-in creator domains automatically probing current and upcoming monthly giveaway dates, plus newly discovered creators learned from added links.
- **Multi-Language Support:** Parses giveaways in English, Spanish, Portuguese, Turkish, Arabic, Russian, and more — extracting prize pools, tickets left, dated STEP 2 entry promocodes, normalized USD minimum deposits (e.g. `2$`), and live countdown deadlines.
- **Quizzes Tab:** Tracks live & recently closed `community.skin.club` quizzes with 1st-place prize, participant count, and exact end time ordering.
- **Background Monitoring & System Tray:** Runs quiet automatic checks (60-minute Deep Search and 10-minute saved giveaway refresh, configurable in Settings), hides cleanly to the system tray on close, and sends optional Windows notifications for new finds or giveaways closing today.

### Integrated Wireless QR Sync (`Sync` Tab)
- Located right in the main header bar (`SETTINGS | SYNC | ADD LINKS | REFRESH | DEEP SEARCH`).
- **One-Scan Wi-Fi Pairing:** Displays your live LAN QR code on port `47821` alongside a one-click **Show APK Download QR** toggle so anyone on the same Wi-Fi can install the Android app straight from the desktop host.
- **Multi-User Profile Isolation (`SCU-XXXXXXXX`):** Create, rename, and switch isolated User Profiles so multiple users or phones never overwrite each other's Joined or History data.
- **Wi-Fi Discovery & Firewall Helper:** Includes **Scan Wi-Fi for Phone** subnet discovery, one-click **Allow Wi-Fi Firewall** setup, **New Pairing Secret** rotation, and **Import / Export Giveaway List** (`JSON`).

---

## Quick Start: Desktop + Mobile Wireless Sync

1. Launch [`SkinClubGWFinder.exe`](SkinClubGWFinder.exe) on Windows 10/11 and click **`SYNC`** in the header bar.
2. Need the mobile app on your phone? Click **`Show APK Download QR`** on PC and scan it with your phone's camera (or download [`SkinClubGWFinder-Mobile.apk`](SkinClubGWFinder-Mobile.apk) directly).
3. Open **SkinClub GW Finder** on Android, tap **`SYNC`**, then tap **`Scan QR Code`** and point it at your PC monitor.
4. Your giveaways, quizzes, and joined/history items sync bi-directionally over local Wi-Fi with timestamp-accurate conflict resolution.

---

## Installation & Downloads

Both prebuilt binaries are kept ready to run in the repository root as well as attached in [GitHub Releases](https://github.com/Smokianlord/SkinClub-GW-Finder/releases):

| Platform | File | Requirements |
| :--- | :--- | :--- |
| **Windows Desktop** | [`SkinClubGWFinder.exe`](SkinClubGWFinder.exe) | Windows 10 / 11 (.NET Framework 4.8 included with Windows; Edge/Chromium used automatically for dynamic pages) |
| **Android Mobile** | [`SkinClubGWFinder-Mobile.apk`](SkinClubGWFinder-Mobile.apk) | Android 8.0+ (API 26+), Camera permission optional for QR scanning |

Saved desktop data is preserved across upgrades in `%LOCALAPPDATA%\SkinClub GW Finder\`.

---

## Building from Source

### Windows Desktop
- **Build & Launch:** Run `BUILD_EXE.bat`
- **Build Only:** `scripts/build.ps1`
- **Tests:**
  - `tests/run.ps1` — UI layout, navigation, Sync view, sorting, parsing, and atomic persistence regression suite (`127` checks)
  - `tests/run-browser.ps1` — Headless Chromium/Edge process containment lifecycle suite
- **Package Release Kit:** `scripts/package-release.ps1` (outputs Windows portable ZIP, standalone `.exe`, `.apk`, source ZIP, and `SHA256SUMS.txt` into `dist/`)

### Android Mobile (`mobile/`)
Requires Android SDK (`compileSdk 36`, `minSdk 26`) and JDK 21:
```bash
cd mobile
./gradlew testDebugUnitTest assembleRelease
```
- **Unit Tests:** `mobile/app/src/test/.../CoreParityTests.kt`
- **Release APK Output:** `mobile/app/build/outputs/apk/release/app-release.apk` (also published at root as [`SkinClubGWFinder-Mobile.apk`](SkinClubGWFinder-Mobile.apk))
