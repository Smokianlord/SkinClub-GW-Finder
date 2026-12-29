# Changelog

## [2.6.0] - 2026-12-29

### Saved data (Desktop and Android)
- Fixed: a list damaged by a crash or power cut was replaced by the five starter giveaways, and the next save overwrote the good backup. The list is now restored from its backup, on the desktop also from the copies made before a sync, and a damaged file never replaces a backup.
- Settings, profiles and sync state are backed up and restored the same way.
- New text is written to the disk itself before it replaces the old file.
- Desktop: a list locked by another program is waited for and never replaced.
- Android: all changes are saved in the order they were made.

### Deep Search (Desktop and Android)
- Creator sites are probed for the 1st, 2nd and 3rd giveaway of a month. Links with the numbers 21 to 29, which never exist, are no longer tried.
- The automatic Deep Search checks creator sites and Telegram. YouTube, partner socials and web search are added once a day. The Deep Search button always searches everything.
- A search site that keeps refusing is skipped for the rest of that Deep Search.

### Running in the background
- Desktop: "Start with Windows" in Settings starts the app hidden in the tray when you sign in. It then checks on its usual schedule. Off by default.
- Android: the app refreshes the saved giveaways by itself once a day, at 6 AM on the phone's clock. The time is set in Settings. A refresh that was missed is made when the app is opened.
- Android: with "Do the daily Refresh also when the app is closed" in Settings, this also happens while the app is closed and the phone sleeps. It is the same light check as the Refresh button, never a Deep Search. Off by default.
- Android: the refresh every 10 minutes is gone, and the automatic Deep Search while the app is open is off for new installs.

### Won tab (Desktop and Android)
- Fixed: a skin's condition ("Minimal Wear") was missing, because the redesigned winners table leaves it out. It is now read from the page's prize list. Wins already saved without it are completed by the next scan and are not announced again.
- Desktop: in a wide window the spare room is shared by all columns instead of leaving a big gap after the links, and the copy buttons are next to the link and the skin name.
- The "You won" notification shows the prize instead of the creator. With several new wins it shows the latest one.

### Fixes
- Joining or leaving a giveaway works while a scan is running (Desktop and Android).
- Desktop: a failed automatic refresh is shown in the status bar instead of a pop-up.
- Desktop: a white scroll bar no longer flashes below the table when opening Quizzes or Won in a small window, and the table's scroll bars are dark.
- Desktop: the activity log is also saved in `logs\activity.log` next to the list (two files of about 1 MB at most).
- Android: exporting or importing a list says whether it worked.
- Android: a long scan no longer rebuilds the whole log text after every line.
- Android: the sync help describes the buttons the desktop app has now.

## [2.5.7] - 2026-12-24

### Quizzes (Desktop and Android)
- Fixed: the 1st-place prize was missing for quizzes in the site's new layout ("place 1 prize 1"). Every 1st-place prize is read, with its value.
- Fixed: a shared 1st place ("1st - 2nd places") was not read.
- Closed quizzes without a saved prize get it from their own page. A live quiz's prize is checked again on every refresh; if the page cannot be read, the saved prize stays.
- Sync keeps a quiz prize or end time that only one device knows.
- A long prize stays on one line. The full name shows while the mouse is on it (desktop) or after a tap (Android).
- Android: the number of people is at the right edge of the card.

### New creator (Desktop and Android)
- MojoOnPc added to the built-in list, now 108.

## [2.5.6] - 2026-12-22

### New creators (Desktop and Android)
- 24 creator sites added to the built-in list, now 107: Barisg, BigPuffer, c0ker, Chedid, CoconutB, FranzJ, Gattouze, h0nda, Horcus, Imantado, Its voo, Jcorko, JonVlogs, Monkdl, naoww, NESTAZZZ, pigzadaxd, POKER, RemValorant, saragalovic, Softwilly, SoloBean, Unspeakable, Zerrgy. The one-time old-giveaway search runs for each of them as well.

## [2.5.5] - 2026-12-21

### Won tab (Desktop and Android)
- Fixed: since the sites' redesign only skins counted as prizes, so "free coins" prizes were missed. They are listed as "500 free coins". Every winners list is read again once.
- Fixed: a Steam name in Settings was matched to its account only if that name had won something. Taking part is now enough, when exactly one account has the name.
- Each Steam profile keeps its own wins. Changing the profile in Settings no longer clears the wins found for the previous one, and a sync between devices set to different profiles keeps both.

## [2.5.4] - 2026-12-21

### New creators (Desktop and Android)
- 31 creator sites added to the built-in list, now 83: AdilsWrld, AustinCS, BLACK, DAVOS, Deni, ESA, Freakazoid, Guizzi, Hexawi, HOLMESO, KASSAD, LIONHEARTZ CS, LousyBucket, LoveBup, LUCAS1, MattCS, michel, NANO, Nerdzito, oAlexCS, peacemaker, roman, SAVAGECS, Snake, SrzRox, TodoCS2, togsfps, Trippy, ValGang, vini, Zelicon. None of them were linked on Telegram, YouTube or the web, so Deep Search could not find them. The one-time old-giveaway search runs for each of them as well.

### Reading giveaway pages (Desktop and Android)
- Entry codes that leave out the date's first zero (`LP-NERDZITO-21126` for 021126) are read.
- The end date written into the page is kept; a browser reading in local time could show it a day late.
- Thai pages: the minimum deposit is read.

## [2.5.3] - 2026-12-20

### Reading giveaway pages (Desktop and Android)
- Fixed: while the giveaway server has trouble, its pages show 0/0 tickets, 0 people, a 0$ deposit and no end date. That was read as "sold out" and moved running giveaways to History, where Refresh never reads them again. Such a page is now ignored and tried again later; saved numbers stay.
- Giveaways already moved to History this way go back to running when the app opens (a copy of the data file is kept first). A sync with a device that still has the false numbers cannot bring them back.
- An empty page no longer counts as "winners checked, no win".

### Deep Search (Desktop and Android)
- Nearly all creator sites share one server. Their requests are now counted together, at most 8 at once instead of up to 64. The limit halves when pages time out, fail or come back empty, and recovers after good answers.
- The log says "Site took too long to answer" instead of "A task was canceled".

## [2.5.2] - 2026-12-17

### Won tab (Desktop and Android)
- Fixed: with a Steam name in Settings, only giveaways drawn while you had that exact name were found. A name match now learns your Steam ID (kept with the checked pages), and the other winners lists are read again once and matched by it. Two accounts with the same name are never guessed between.
- If Steam cannot be reached to look up a custom profile link, winners lists are checked again next time instead of being marked as checked with no wins.
- A re-check or a sync no longer drops the skin condition ("Minimal Wear") from a prize saved earlier; the redesigned winners lists often leave it out.
- Settings recommends pasting your Steam profile link.

## [2.5.1] - 2026-12-14

### Sync
- Fixed: the phone could overwrite the PC's ticket counts with older ones. Sync compared the time of the last attempt, which also moved when a page could not be read. Each giveaway now stores when its page was last really read (`ReadAt`), and the newest real read wins on both sides.
- A scan that finishes after a sync no longer undoes the newer numbers the sync brought, and an entry with missing fields no longer fails the whole sync.

### Desktop and Android
- Works with the giveaway sites' new page design in every language: tickets left, end date, prize pool, closed or running, and winners lists (the Won tab).
- New: the number of participants, under the ticket count or on its own when a giveaway has no ticket limit.
- Android: a check that cannot read a page no longer hides a known giveaway's status.

## [2.5.0] - 2026-12-11

### Desktop (Windows)
- **Won tab:** ended giveaways' winners lists are checked for your Steam profile; each prize is listed in coral with a copy button, and the prize column sizes itself to the longest skin name.
- **Find old giveaways:** a History-tab button searches each creator site once for giveaways back to December 2024 and records finished sites (`ArchivedHosts`); unreadable sites are retried next time. Deep Search no longer does this, so it stays fast.
- Fixed: the old-giveaway search opened a hidden browser for every guessed date on sites that answer any date with a page, taking hours. Guessed dates now use the same "only if it looks like a giveaway" rule as Deep Search (about 1.5 minutes for 52 sites).
- History is never trimmed and the History limit setting is removed; ended giveaways in History have no join button.
- New look: flat rounded buttons, pill tabs with badges, calmer stat cards, a non-overlapping Sync view, larger and brighter text, crisp selected-tab badges.
- Added creator `thewindoh.club`. Shorter tray message. Project files tidied (`assets/`, `scripts/`, `docs/release-notes/`).

### Android Mobile App (`v2.5.0`)
- Won tab with full-length skin names and copy button; History tab **Find old giveaways** button with the same fast search; History never trimmed.
- New look: Settings beside Sync, three-button action row, four compact stat cards, scrolling pill tabs; shorter History and Won subtitles.

### Sync
- Hardened sync checks; win results merge by the most recently read winners list.
- Sync keeps the list of sites already searched for old giveaways (joined from both devices, never dropped).

## [2.4.1] - 2026-11-29

### Desktop (Windows)
- **Embedded Wireless & QR Sync (`Sync` view):** Moved wireless sync directly into the main window (`SETTINGS | SYNC | ADD LINKS | REFRESH | DEEP SEARCH` header order), removing any need for a separate companion tool or USB cable.
- **QR Code Pairing & In-App APK Installer:** Generates a live QR code on the left panel to pair Android phones over Wi-Fi (`port 47821`) or toggle to an APK download QR code so phones on the same LAN can download `SkinClubGWFinder-Mobile.apk` directly.
- **Multi-User Profile Isolation (`SCU-XXXXXXXX`):** Supports creating, renaming, and switching isolated sync user profiles with separate per-user giveaway/quiz/joined data and conflict-safe merge rules.
- **Import & Export Giveaway List:** Added JSON giveaway list import/export alongside Wi-Fi phone scanning and one-click Windows Firewall port rule configuration.
- **UI & Default Filter Polish:** Changed default search filter to `All fields`, aligned the Sync profile/action button grids evenly, and fixed button/picker flat-panel backgrounds (`Ui.ResolveOpaqueBackColor`) so chamfered controls render cleanly with zero corner or shadow artifacts.

### Android Mobile App (`v2.4.1`)
- **Full Feature Parity & Optimization:** Native Kotlin + Jetpack Compose companion & standalone Android app (minSdk 26 / targetSdk 36) with all 5 tabs (`Creator`, `Quizzes`, `Joined`, `History`, `Logs`), dashboard stats strip, per-tab sort memory, `All fields` default search filter, standalone online scanner + `WebView` renderer fallback, and `R8` optimization (`~2.5 MB` release APK).
- **Wireless QR & Wi-Fi Sync:** CameraX + ZXing QR pairing, Show My QR, quick one-tap Re-Sync, local Wi-Fi server/discovery, conflict-free join/unjoin timestamp resolution, and multi-user profile management.
- **Fullscreen Adaptive Icon & Premium Startup Splash:** Full-bleed edge-to-edge adaptive & legacy launcher icons (`mipmap-anydpi-v26` + full-bleed `ic_launcher.png` with zero white borders) paired with Android 12–15 `windowSplashScreen` integration and an animated neon Compose launch reveal (`StartupSplashOverlay`).

## [2.3.1] - 2026-11-13

- Fixed: closed quizzes were listed alphabetically, so a quiz that had just ended could land anywhere. Each quiz's real end time is now saved (closed quizzes read it once from their own page), and the Quizzes tab lists live quizzes first, then closed ones from the most recently ended to the oldest. Closed quizzes show their end date and "ended today", "ended yesterday" or "N days ago".

## [2.3.0] - 2026-11-12

- New **Quizzes** tab: the SkinClub community quizzes (community.skin.club/en/quizzes) with link, 1st-place prize (live quizzes), participants and end date; live quizzes first. The list is updated by Refresh, Deep Search and the automatic checks.
- The **Active** tab is now called **Creator**.
- Fixed: giveaways whose entry code carries a different date than their link (for example `joispoi.club/021126` with `LP-JOISPOI24-011126`, `theasylum.club/011126` with `LP-ASYLUM-011226`) were saved without promocode and deposit. Any dated entry code is now accepted; the undated discount code is still ignored.

## [2.2.0] - 2026-11-10

- Closing the window now keeps the app running in the system tray, still checking for giveaways. The tray icon's menu has Open, Deep Search, Refresh, Joined giveaways and Exit; a search started from the tray reports its result in a tray pop-up. Exit really closes the app.
- The tray icon is always shown; the Notifications setting only controls the pop-ups about new giveaways.
- Windows, the taskbar, Alt+Tab and the tray use the full multi-size app icon, so it stays sharp at every size. The app has its own taskbar identity, so the taskbar shows the current icon instead of an old one Windows cached for the exe.
- Tray menu: icons, text and separator lines share one left edge, and icons are centred on their row.

## [2.1.0] - 2026-11-10

- New **Prize Pool** column: each giveaway's total prize value in USD (for example `1,000$`), read from the page in any language. It sorts by amount and can be searched. Saved giveaways, including ended ones, get their prize pool filled in on the next Refresh or Deep Search.
- The window's minimum width is 1290 px so every column, names, links and codes stay fully visible.

## [2.0.0] - 2026-11-08

- New look in the SkinClub style: deep indigo background with pink and electric-blue glows and faint 3D gifts, coins, cash, gems and knives behind the whole window (including the table); angular cut-corner buttons with the pink-to-red primary gradient; a stats strip (active giveaways and tickets left, ending within 48 hours, joined, cheapest entry); creator tiles, neon ticket bars, promo chips, gold coin deposits and "in N days" under each deadline; restyled Settings and Add links dialogs.
- 3D icons, embedded in the exe. New app icon and header: a 3D gift on a dark tile, "SkinClub GW Finder" with the version beside it.
- Text uses Segoe UI and Consolas, which Windows draws sharply (variable fonts such as Bahnschrift come out with uneven edges).
- Smoother window: resizing by dragging an edge no longer stutters (layout waits while the edge moves and catches up when the mouse rests or is released; about 9 ms per mouse move instead of about 180 ms), the background art is drawn once at screen size and re-laid out off the UI thread after a resize, and buttons, tiles and panels keep their finished picture instead of redrawing gradients and icons on every repaint (a full repaint dropped from about 48 ms to 18 ms; maximising from about 160 ms to 55 ms).
- Columns are sized so creator names, links and entry codes are shown in full, down to the smallest window size; long values step down a font size instead of being cut off.

- Fixed: giveaway pages in Spanish, Portuguese, Turkish and Arabic were often saved as "unknown", got the discount code instead of the entry code, or had no minimum deposit. The end date is now read from the page's own data (`data-giveaway-complete-date`), which every page carries in every language, so no browser is needed for it; ticket labels in more languages are recognised, plus any "label: 12 / 50" line in other languages; the entry code is the one ending with the giveaway's date.
- 15 more creators are built in (Peereira, Neok, Lekoen, Lukinhas, Garmour, Pinkdrive, BrunoCS2, TACO, Paulinhoeletric, Vitokng, Wtcn, Imorr, Skinwin, Maherco, Elfanta). Every creator domain that is saved is probed as well, and Deep Search also probes next month's dates.
- Refresh is now a quick check: tickets, deadline and ended status of the saved giveaways, without opening a browser.
- Add links: paste many giveaway links at once, one per line.
- Minimum deposits are shown in one USD form, for example `5$` (no more `US$5` / `$5` mix). Saved values are converted on start-up.
- The browser is chosen automatically (Edge first, then Chrome, Brave, Chromium); the browser field, "Open settings.json" and the `BrowserPath` / `ExtraCreators` options were removed from Settings.

- Fixed: automatic refreshes only re-checked giveaways that were already saved, so new giveaways were found only when you pressed Deep Search and the "new giveaway" notification almost never appeared. The app now also runs a Deep Search automatically every 60 minutes (set in Settings; minimum 15, 0 turns it off). Start-up itself only refreshes the saved giveaways; the first automatic Deep Search comes on a later timer tick. An automatic Deep Search uses at most two browsers, shows no error pop-ups, waits a full interval before retrying after a failure, and sends the tray notification for new finds.
- Settings: the refresh field is now labelled "Recheck saved giveaways every", next to the new "Search for new giveaways every" field.

## [1.5.3] - 2026-10-30

- Fixed: a giveaway's deadline was never updated once it had been saved, so an extended giveaway kept its old date. The live timer is now read again whenever you press Refresh or Deep Search, and on automatic refreshes when the saved deadline is older than 30 minutes (`DeadlineRecheckMinutes` in `settings.json`). Automatic re-checks use at most two browsers at a time.

## [1.5.2] - 2026-10-27

- History now opens with the most recently ended giveaway on top (newest ended first), the sort arrow shows on the Deadline column, and clicking that header reverses the order. Each tab (Active, Joined, History) remembers its own sort.

## [1.5.1] - 2026-10-23

- Fixed: Portuguese giveaway pages show "FIM" for "ended"; the app did not know the word and a refresh reopened ended giveaways. "FIM" and the "ended" word in several other languages are now recognised, and an ended giveaway is only reopened by a real future deadline.
- Fixed: a Join click (or an added link) made while a scan was running was overwritten when the scan finished. Scan results are now merged into the live data.
- Fixed: the Settings dialog note overlapped the buttons; dialogs now have a layout test.
- Logs tab: shows the scan phase, sources read, page progress and running browsers instead of a bare process count.
- Security and robustness: a typed link must be one giveaway link and nothing else, only web links are opened, TLS 1.3 is allowed where Windows supports it, and dead code was removed.
- Faster and lighter: browser pages use one DevTools connection instead of about 40, the heavy whole-page scan only runs while a promocode or deposit is still missing, and Deep Search no longer re-downloads giveaways already saved as ended. The status message no longer keeps the buttons disabled for several seconds after a scan.

## [1.5.0] - 2026-10-23

- Only one copy of the app can run; starting another brings the first to the front.
- Unhandled errors are logged to `crash.log`; empty `catch` blocks now log to the Logs tab.
- New Settings dialog and `settings.json` (refresh interval, History size, notifications, browser, timeouts, `ExtraCreators`).
- Optional tray notifications for new giveaways and giveaways ending today.
- Faster, lighter Deep Search: headers-first requests, capped page sizes, page checks overlap with discovery, higher probe concurrency, scan data copied without a JSON round-trip, memory trimmed after scans.
- Fixed: History showed an unrelated code (for example `LP-XTVFAGX7QP9W`) instead of the giveaway's entry code, because ended pages only show that other code. A code is now accepted only if it ends with the URL's DDMMYY slug, ended pages never overwrite saved codes or deposits, and existing damaged entries are repaired on load (a one-time copy is kept as `data.json.before-code-repair`).
- History now shows each creator's latest giveaway (newest dated link) and sorts a creator's rows newest first; older entries stay saved. A creator's latest ended giveaway is never pruned by the History limit. Turn this off in Settings.
- Logs tab: shows live page-check progress (running / done of total) next to browser processes, refreshes twice a second, and no longer freezes the window while browser cleanup is waiting.
- Limits raised: up to 6 pages render in parallel (each browser in its own Windows job with a process limit and a share of a 4 GB memory budget), 64 concurrent page checks, 128 connections. All configurable in `settings.json`. Deep Search from scratch dropped from about 330 s to about 15 s with identical results.
- `Program.cs` split into `src/` files; `scripts/build.ps1` is the single build entry point; CI now runs the UI and browser-lifecycle tests.

## [1.4.0] - 2026-10-04

- Much faster refresh: metadata already resolved for a saved giveaway (deadline, promocode, minimum deposit) is reused instead of relaunching a headless browser for every page on every refresh. Pages that still lack metadata are retried at most every 12 hours.
- Complete interface redesign: flat dark theme, underline tabs with count badges, rounded search field with a dark field picker, 56px rows with creator avatars, ticket progress bars, promocode chips, deadline countdown, hover states, scan progress strip, status bar and dark title bar.
- 3D buttons everywhere, interactive per-view coloured tabs, Logs moved to the bottom-left corner, deadline shows the date only, more padding and no clipped text.
- Fixed: the wrong (discount / special bonus) promocode could be shown; the STEP 2 entry code is now used.
- Fixed: crash (disposed ContextMenuStrip) when choosing a search filter.
- Faster HTTP checks (16 concurrent page checks during refresh).
- Faster browsing and searching: rows are built in one batch, searching only rebuilds the table rows, and sort comparisons use precompiled patterns.
- Log view updates once per second instead of twice.
- Repository cleanup: removed loose per-fix notes (history lives in this changelog and git).

## [1.3.0] - 2026-09-22

- Added a live Logs tab with process counts, queued pages, errors, Copy/Clear, and a bounded 2,000-event session history.
- Added dedicated Active, Joined, and History navigation with counts, rounded controls, dark search, and clearer table headers.
- Render one page at a time with a Windows-enforced cap of five app-owned browser processes, including children.
- Contain browser descendants before launch and terminate the complete group after each page, even if the root exits first.
- Added render timeout, cleanup watchdog, shutdown cancellation, and temporary-profile removal retries.
- Keep the 30 most recent History giveaways instead of applying a one-month retention rule. Joined entries are preserved.
- Improved filtering performance and preserved row selection.
- Added atomic saves with backups, corrupt-file preservation, and invalid saved-row handling.
- Fixed redirect identity handling and accidental right-click actions.
- Added UI, persistence, lifecycle, and real-link validation scripts.

## [1.2.4] - 2026-09-18

- Isolated Chromium/CDP sessions to prevent metadata mixing between creators.
- Validated rendered-page hostnames and repaired mismatched saved metadata.

## Earlier release notes

### v1.2.2

- Added the app version to the window title and main header.
- Added v1.2.2 EXE version metadata.
- Includes all fixes from the current sorting/deep-search build.

## [1.0.0] - 2026-09-08

### Added
- Active giveaway dashboard with direct-link Copy/Open actions.
- History view for ended giveaways.
- Joined view with exclusive Active/History behavior.
- Remove-from-Joined behavior that restores the giveaway to its real status view.
- Creator/all-fields/URL/ticket/deadline filtering.
- Numeric ticket sorting and chronological deadline sorting.
- Deep Search across YouTube, Telegram, web search, and creator partner domains.
- Direct giveaway-page validation.
- Automatic 10-minute refresh and manual Refresh.
- Persistent local tracker data with legacy migration.
- Uppercase date presentation and 12-hour AM/PM Last Check display.
- View-specific polished UI accents and dimensional action buttons.

### Fixed
- Giveaway header helper-text clipping at Windows DPI scaling.
- Joined giveaways incorrectly remaining visible in Active/History.
- Joined removal routing.
- Date capitalization consistency.

## Focus and Deep Search performance fix
- Prevented animated copy confirmation from taking window focus.
- Reduced Deep Search brute-force probing and parallelized discovery requests.
- Prevented unnecessary Chromium/CDP rendering for guessed non-giveaway URLs.

## v1.2.2 resource hotfix
- Fixed excessive CPU/RAM usage during Deep Search caused by concurrent headless Chromium fallback processes.
- Serialized rendered-page checks, lowered scan concurrency, added short-lived render caching, and ensured spawned browser process trees are cleaned up.
- Giveaway discovery coverage is unchanged.

