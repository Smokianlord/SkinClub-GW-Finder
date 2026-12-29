# SkinClub GW Finder Mobile (Android v2.6.0)

Native Kotlin + Jetpack Compose Android app for **SkinClub GW Finder** — works both standalone on Android (8.0+) and synced wirelessly with the Windows Desktop app.

## Features
- **All 5 Views with Live Counts:** `Creator`, `Quizzes`, `Joined`, `History`, and `Logs`, mirroring desktop ordering and rules.
- **Dashboard Stats Strip:** Active giveaways & remaining tickets, closing within 48h, Joined count, and lowest minimum deposit.
- **Smart Search & Per-Tab Sort:** Defaults to **All fields** filter on launch; supports Creator, URL, Prize pool, Ticket, Promocode, Deposit, and Deadline filtering plus persistent per-tab sorting.
- **Daily Refresh:** Checks the saved giveaways and your wins once a day at 6 AM (the time is set in Settings). Turn on "Do the daily Refresh also when the app is closed" to get it, with notifications, while the app is closed; it never runs a Deep Search. Some phones also need auto launch and background activity allowed for the app.
- **Standalone Mobile Scanner:** Quick Refresh, full Deep Search (Telegram, YouTube, Bing socials, web probes, `.club` scanning, SkinClub Quizzes), manual Add Links, and offscreen `WebView` fallback for JS-rendered pages.
- **Wireless QR & Wi-Fi Sync:**
  - Open **Sync** on the Windows Desktop app (`SETTINGS | SYNC | ...`) and scan the QR code from Mobile (`SYNC -> Scan QR Code`) to sync over LAN (`port 47821`) with timestamp-resolved conflict merging and multi-user (`SCU-XXXXXXXX`) isolation.
  - Also supports **Show My QR**, **Quick Re-Sync**, manual LAN/USB URL sync, and JSON Giveaway List Import/Export.
- **Mobile Polish & Performance:** Full-bleed edge-to-edge adaptive icon, animated startup splash screen, `@Immutable` UI state, cached radial backdrop drawing, and R8 minification + resource shrinking (`~2.5 MB` APK).

## Building from Source
Requires Android SDK (`compileSdk 36`, `minSdk 26`) and JDK 21:
```bash
cd mobile
./gradlew testDebugUnitTest assembleRelease
```
The release APK is written to `mobile/app/build/outputs/apk/release/app-release.apk` (prebuilt copy kept in the repository root as `SkinClubGWFinder-Mobile.apk`).
