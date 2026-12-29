package com.smokianlord.skinclubgwfinder.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.smokianlord.skinclubgwfinder.background.Alerts
import com.smokianlord.skinclubgwfinder.background.BackgroundChecks
import com.smokianlord.skinclubgwfinder.background.DailyRefresh
import com.smokianlord.skinclubgwfinder.data.ActivityLog
import com.smokianlord.skinclubgwfinder.data.DataStore
import com.smokianlord.skinclubgwfinder.data.JsonCodec
import com.smokianlord.skinclubgwfinder.model.AppData
import com.smokianlord.skinclubgwfinder.model.AppSettings
import com.smokianlord.skinclubgwfinder.model.FilterField
import com.smokianlord.skinclubgwfinder.model.GiveawayItem
import com.smokianlord.skinclubgwfinder.model.JoinedEditRecord
import com.smokianlord.skinclubgwfinder.model.MainTab
import com.smokianlord.skinclubgwfinder.model.ProfilesState
import com.smokianlord.skinclubgwfinder.model.QrSyncPayload
import com.smokianlord.skinclubgwfinder.model.SortColumn
import com.smokianlord.skinclubgwfinder.model.SortState
import com.smokianlord.skinclubgwfinder.model.SyncMeta
import com.smokianlord.skinclubgwfinder.model.UserProfile
import com.smokianlord.skinclubgwfinder.scanner.GiveawayInfo
import com.smokianlord.skinclubgwfinder.scanner.ScanProgress
import com.smokianlord.skinclubgwfinder.scanner.ScannerEngine
import com.smokianlord.skinclubgwfinder.scanner.ScannerParsing
import com.smokianlord.skinclubgwfinder.scanner.ScannerQuizzes
import com.smokianlord.skinclubgwfinder.scanner.WebRenderer
import com.smokianlord.skinclubgwfinder.sync.MobileSyncServer
import com.smokianlord.skinclubgwfinder.sync.QrHelper
import com.smokianlord.skinclubgwfinder.sync.SyncClient
import com.smokianlord.skinclubgwfinder.sync.SyncMerger
import com.smokianlord.skinclubgwfinder.sync.WirelessApplyPayload
import com.smokianlord.skinclubgwfinder.sync.WirelessExportSnapshot
import com.smokianlord.skinclubgwfinder.util.DateUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.Locale

@Immutable
data class DashboardStats(
    val activeCount: Int = 0,
    val activeSubtitle: String = "Deep Search finds new ones",
    val endingCount: Int = 0,
    val endingSubtitle: String = "Nothing about to close",
    val joinedCount: Int = 0,
    val joinedSubtitle: String = "Tap + on a giveaway to save it",
    val cheapestValue: String = "–",
    val cheapestSubtitle: String = "No deposit known yet"
)

@Immutable
data class TabCounts(
    val creator: Int = 0,
    val quizzes: Int = 0,
    val joined: Int = 0,
    val history: Int = 0,
    val won: Int = 0
)

enum class StatusTone { NORMAL, SUCCESS, WARNING, ERROR }

@Immutable
data class MainUiState(
    val activeTab: MainTab = MainTab.CREATOR,
    val items: List<GiveawayItem> = emptyList(),
    val counts: TabCounts = TabCounts(),
    val stats: DashboardStats = DashboardStats(),
    val searchQuery: String = "",
    val filterField: FilterField = FilterField.ALL_FIELDS,
    val sortState: SortState = SortState(SortColumn.CREATOR, true),
    val scanning: Boolean = false,
    val syncing: Boolean = false,
    val statusText: String = "Ready",
    val statusTone: StatusTone = StatusTone.NORMAL,
    val lastCheckedText: String = "Last checked: never",
    // Creator sites still to be searched once for their old giveaways (History tab button).
    val oldGiveawaySites: Int = 0,
    val viewTitle: String = "CREATOR GIVEAWAYS",
    val viewSubtitle: String = "Running and not joined yet",
    val scanProgress: ScanProgress = ScanProgress(),
    val settings: AppSettings = AppSettings(),
    val syncMeta: SyncMeta = SyncMeta(),
    val activeProfile: UserProfile = UserProfile("", "My Profile", ""),
    val profiles: List<UserProfile> = emptyList(),
    val pendingQrMismatch: QrSyncPayload? = null,
    val usbBridgeOnline: Boolean = false,
    val wirelessListening: Boolean = false,
    val wirelessAddress: String = "",
    val wirelessPcSeen: Boolean = false,
    val toastMessage: String? = null,
    val infoDialogTitle: String? = null,
    val infoDialogMessage: String? = null,
    val initialLoaded: Boolean = false
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val dataStore = DataStore(application)
    @Volatile private var profilesState: ProfilesState = ProfilesState("", "", emptyList())
    @Volatile private var appData: AppData = AppData()
    @Volatile private var settings: AppSettings = AppSettings()
    @Volatile private var syncMeta: SyncMeta = SyncMeta()

    private val sortByView = mutableMapOf(
        MainTab.CREATOR to SortState(SortColumn.CREATOR, true),
        MainTab.JOINED to SortState(SortColumn.CREATOR, true),
        MainTab.HISTORY to SortState(SortColumn.DEADLINE, false),
        MainTab.WON to SortState(SortColumn.DEADLINE, false),
        MainTab.QUIZZES to SortState(SortColumn.DEADLINE, true)
    )

    private var lastAutoDeepAttemptUtc: Instant? = null
    private var autoLoopJob: Job? = null
    private var progressJob: Job? = null
    private var toastClearJob: Job? = null
    private var wirelessWaitJob: Job? = null
    private var renderJob: Job? = null
    private val syncMutex = Mutex()
    private val storeMutex = Mutex()
    @Volatile private var syncRequestedFlag: Boolean = false
    @Volatile private var lastPcPingMs: Long = 0L
    @Volatile private var initialLoadCompleted: Boolean = false

    private fun currentActiveProfile(): UserProfile {
        return profilesState.profiles.firstOrNull { it.userId == profilesState.activeUserId }
            ?: profilesState.profiles.firstOrNull()
            ?: UserProfile(profilesState.activeUserId, "My Profile", "")
    }

    private fun currentWirelessSnapshot(): WirelessExportSnapshot {
        val active = currentActiveProfile()
        val expectedPcToken = QrHelper.parseQrPayload(syncMeta.lastPairedQrJson)?.token.orEmpty()
        return WirelessExportSnapshot(
            userId = active.userId,
            userName = active.displayName,
            deviceId = syncMeta.deviceId,
            pairToken = syncMeta.pairToken,
            expectedPcToken = expectedPcToken,
            data = appData,
            joinedEdits = syncMeta.joinedEdits,
            revision = computeDataRevision(),
            syncRequested = syncRequestedFlag
        )
    }

    private val wirelessServer = MobileSyncServer(
        scope = viewModelScope,
        getSnapshot = { currentWirelessSnapshot() },
        onApplyFromRemote = { payload -> applyWirelessFromRemote(payload) },
        onRemotePinged = {
            val now = System.currentTimeMillis()
            val shouldUpdate = now - lastPcPingMs > 2500L
            lastPcPingMs = now
            if (shouldUpdate) {
                _uiState.update { it.copy(wirelessPcSeen = true) }
            }
        }
    )

    private val _uiState = MutableStateFlow(MainUiState(statusText = "Loading..."))
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    // Runs only while the Logs tab is open.
    val logLines: Flow<List<String>> = flow {
        var seen = -1L
        while (true) {
            ActivityLog.linesSince(seen)?.let { (version, lines) -> seen = version; emit(lines) }
            delay(400)
        }
    }.flowOn(Dispatchers.Default)

    // Not tied to the screen, so a save that has started is finished even when the app is being closed.
    private val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // The list, joined marks and pairing are changed on the main thread only and saved in the background in
    // that same order, so an older copy is never written over a newer one.
    private fun keepList(changed: AppData): Job {
        val owner = currentActiveProfile().userId
        val data = DataStore.tagWithUser(changed, owner)
        appData = data
        return saveInOrder { dataStore.saveForUser(owner, data, settings) }
    }

    private fun keepSyncMeta(changed: SyncMeta): Job {
        val owner = currentActiveProfile().userId
        syncMeta = changed
        return saveInOrder { dataStore.saveSyncMetaForUser(owner, changed) }
    }

    private fun saveInOrder(write: () -> Unit): Job = saveScope.launch {
        storeMutex.withLock {
            try {
                withContext(Dispatchers.IO) { write() }
            } catch (e: Exception) {
                ActivityLog.write("ERROR", "Saving failed: ${e.message}")
                showInfo("Could not save", "The last change could not be saved on this phone (${e.message}). Check that there is free storage.")
            }
        }
    }

    private fun showInfo(title: String, message: String) {
        _uiState.update { it.copy(infoDialogTitle = title, infoDialogMessage = message) }
    }

    private fun showRestoreNote() {
        dataStore.restoreNote?.let { showInfo("List restored", it) }
        dataStore.restoreNote = null
    }

    private val backgroundCheck: suspend () -> Boolean = { refreshFromBackground() }

    init {
        WebRenderer.init(application)
        BackgroundChecks.appOpened(backgroundCheck)
        viewModelScope.launch {
            val loaded = BackgroundChecks.guard.appLoads {
                withContext(Dispatchers.IO) {
                    val pState = dataStore.loadProfilesState()
                    val loadedSettings = dataStore.loadSettings()
                    val loadedData = dataStore.load(loadedSettings)
                    val loadedMeta = dataStore.loadSyncMeta()
                    listOf(pState, loadedSettings, loadedData, loadedMeta)
                }
            }
            profilesState = loaded[0] as ProfilesState
            settings = loaded[1] as AppSettings
            appData = loaded[2] as AppData
            syncMeta = loaded[3] as SyncMeta
            val active = currentActiveProfile()
            ActivityLog.write(
                "APP",
                "Ready (Mobile v2.6.0). User ${active.displayName} (${active.userId}) · ${appData.items.size} giveaways, ${appData.quizzes.size} quizzes."
            )
            _uiState.update { it.copy(statusText = "Ready") }
            refreshWirelessServerState()
            initialLoadCompleted = true
            showRestoreNote()
            render()
            startAutoTimer()
            BackgroundChecks.schedule(getApplication<Application>(), settings)
            probeUsbBridgeSilent()
        }
    }

    fun selectTab(tab: MainTab) {
        val currentTab = _uiState.value.activeTab
        if (currentTab != MainTab.LOGS && tab != currentTab) {
            sortByView[currentTab] = _uiState.value.sortState
        }
        val nextSort = sortByView[tab] ?: SortState(SortColumn.CREATOR, true)
        _uiState.update { it.copy(activeTab = tab, sortState = nextSort) }
        render()
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        render()
    }

    fun updateFilterField(field: FilterField) {
        _uiState.update { it.copy(filterField = field) }
        render()
    }

    fun selectSortColumn(col: SortColumn) {
        val tab = _uiState.value.activeTab
        val cur = _uiState.value.sortState
        val next = if (cur.column == col) {
            cur.copy(ascending = !cur.ascending)
        } else {
            val defaultAsc = !(((tab == MainTab.HISTORY || tab == MainTab.WON) && col == SortColumn.DEADLINE) ||
                (tab == MainTab.QUIZZES && col == SortColumn.TICKET))
            SortState(col, defaultAsc)
        }
        sortByView[tab] = next
        _uiState.update { it.copy(sortState = next) }
        render()
    }

    fun toggleJoin(item: GiveawayItem) {
        // Works while a scan runs too: a scan reads a copy of the list, and its results are merged back without
        // touching Joined (ScannerEngine.applyScanResults).
        val tab = _uiState.value.activeTab
        val key = GiveawayInfo.giveawayKey(item.url)
        val nowIso = DateUtils.nowUtcIso()

        val updatedItems = appData.items.map { existing ->
            if (GiveawayInfo.giveawayKey(existing.url) != key) existing
            else if (tab == MainTab.JOINED || existing.joined) {
                existing.copy(joined = false, joinedAt = null, joinedUpdatedAt = nowIso)
            } else {
                existing.copy(joined = true, joinedAt = nowIso, joinedUpdatedAt = nowIso)
            }
        }
        val newJoinedState = updatedItems.firstOrNull { GiveawayInfo.giveawayKey(it.url) == key }?.joined ?: false
        keepList(appData.copy(items = updatedItems))
        keepSyncMeta(syncMeta.copy(joinedEdits = syncMeta.joinedEdits + (key to JoinedEditRecord(newJoinedState, nowIso))))

        val msg = if (newJoinedState) "Saved to Joined" else "Removed from Joined"
        _uiState.update {
            it.copy(
                statusText = msg,
                statusTone = if (newJoinedState) StatusTone.SUCCESS else StatusTone.NORMAL
            )
        }
        showToast(if (newJoinedState) "SAVED TO JOINED" else "REMOVED FROM JOINED")
        render()
    }

    fun copyText(value: String, label: String) {
        if (value.isBlank() || value == "-") {
            showToast("Nothing to copy")
            return
        }
        val ctx = getApplication<Application>()
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, value))
        showToast(label)
    }

    fun openUrl(url: String) {
        val trimmed = url.trim()
        val parsed = try { Uri.parse(trimmed) } catch (_: Exception) { null }
        val scheme = parsed?.scheme?.lowercase(Locale.ROOT)
        if (parsed == null || (scheme != "http" && scheme != "https")) {
            showToast("Not a valid web link")
            return
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW, parsed).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            getApplication<Application>().startActivity(intent)
        } catch (e: Exception) {
            ActivityLog.write("ERROR", "Could not open URL $trimmed: ${e.message}")
            showToast("Could not open browser")
        }
    }

    fun clearLogs() {
        ActivityLog.clear()
        render()
    }

    fun copyLogs() {
        val text = ActivityLog.snapshot()
        if (text.isBlank()) {
            showToast("Logs are empty")
            return
        }
        // The clipboard refuses very large texts; the newest lines are the useful ones.
        copyText(text.takeLast(200_000), "LOGS COPIED")
    }

    fun dismissInfoDialog() {
        _uiState.update { it.copy(infoDialogTitle = null, infoDialogMessage = null) }
    }

    fun refresh(manual: Boolean = true) {
        if (_uiState.value.scanning) return
        viewModelScope.launch {
            val before = activeKeys()
            val wonBefore = wonKeys()
            val firstScan = appData.lastScan.isNullOrBlank()
            setScanning(true, if (manual) "Checking tickets and deadlines..." else "Refreshing live status...")
            try {
                // Also the automatic one is the quick check: tickets, deadlines and winners, without a browser.
                ScannerEngine.quickRefresh = true
                val snapshot = appData.copy()
                val refreshed = withContext(Dispatchers.IO) {
                    ScannerEngine.refreshSaved(snapshot, settings)
                }
                keepList(ScannerEngine.applyScanResults(appData, refreshed))
                render()
                if (!manual && !firstScan) notifyChanges(before)
                notifyWins(wonBefore)
                if (manual) showToast("REFRESH COMPLETE")
            } catch (e: Exception) {
                ActivityLog.write("ERROR", "Refresh failed: ${e.message}")
                if (manual) {
                    _uiState.update {
                        it.copy(
                            infoDialogTitle = "Refresh failed",
                            infoDialogMessage = e.message ?: "Network error while refreshing"
                        )
                    }
                }
            } finally {
                ScannerEngine.quickRefresh = false
                setScanning(false, "Ready")
            }
        }
    }

    // History tab: search each creator site not done yet for its old giveaways (back to December
    // 2024), once. Sites whose pages could not all be read stay on the list for the next press.
    fun findOldGiveaways() {
        if (_uiState.value.scanning) return
        val sites = _uiState.value.oldGiveawaySites
        if (sites == 0) return
        viewModelScope.launch {
            val wonBefore = wonKeys()
            setScanning(true, "Finding old giveaways on $sites site${if (sites == 1) "" else "s"}...")
            var doneText = "Ready"
            var doneTone = StatusTone.NORMAL
            try {
                val snapshot = appData.copy()
                val scanned = withContext(Dispatchers.IO) { ScannerEngine.findOldGiveaways(snapshot, settings) }
                keepList(ScannerEngine.applyScanResults(appData, scanned))
                render()
                notifyWins(wonBefore)
                val left = ScannerEngine.pendingArchiveSites(appData).size
                val found = ScannerEngine.lastOldGiveawaysFound
                doneText = "Old giveaways: $found found" + if (left > 0) " · $left site${if (left == 1) "" else "s"} not fully read, press again later" else " · all sites done"
                doneTone = if (left > 0) StatusTone.WARNING else StatusTone.SUCCESS
                showToast("OLD GIVEAWAYS SEARCH DONE")
            } catch (e: Exception) {
                ActivityLog.write("ERROR", "Finding old giveaways failed: ${e.message}")
                doneText = "Finding old giveaways failed"
                doneTone = StatusTone.ERROR
                _uiState.update { it.copy(infoDialogTitle = "Finding old giveaways failed", infoDialogMessage = e.message ?: "Check internet connection and try again") }
            } finally {
                setScanning(false, doneText, doneTone)
            }
        }
    }

    fun deepSearch(manual: Boolean = true) {
        if (_uiState.value.scanning) return
        viewModelScope.launch {
            val before = activeKeys()
            val wonBefore = wonKeys()
            val firstScan = appData.lastScan.isNullOrBlank()
            setScanning(
                true,
                if (manual) "Deep searching partners, YouTube, Telegram and web..."
                else "Searching for new giveaways..."
            )
            var doneText = "Ready"
            var doneTone = StatusTone.NORMAL
            try {
                ScannerEngine.recheckDeadlines = manual
                val snapshot = appData.copy()
                val webSearch = manual || ScannerEngine.webSearchDue(snapshot.lastWebSearch, Instant.now())
                val scanned = withContext(Dispatchers.IO) {
                    ScannerEngine.deepScan(snapshot, settings, webSearch)
                }
                keepList(ScannerEngine.applyScanResults(appData, scanned))
                render()
                if (!manual && !firstScan) notifyChanges(before)
                notifyWins(wonBefore)

                val ac = appData.items.count { it.status.equals("active", ignoreCase = true) && !it.joined }
                val unreachable = ScannerEngine.lastUnreachable
                val failures = ScannerEngine.lastDiscoveryFailures
                val incomplete = unreachable > 0 || failures > 0
                doneText = buildString {
                    append("Deep Search complete · $ac active giveaway${if (ac == 1) "" else "s"}")
                    if (unreachable > 0) append(" · $unreachable unreachable")
                    if (failures > 0) append(" · $failures source(s) unreadable")
                    if (incomplete) append(" (see Logs)")
                }
                doneTone = if (incomplete) StatusTone.WARNING else StatusTone.SUCCESS
                showToast("DEEP SEARCH COMPLETE")
            } catch (e: Exception) {
                ActivityLog.write("ERROR", "${if (manual) "Deep Search" else "Auto Deep Search"} failed: ${e.message}")
                doneText = "Deep Search failed"
                doneTone = StatusTone.ERROR
                if (manual) {
                    _uiState.update {
                        it.copy(
                            infoDialogTitle = "Deep Search failed",
                            infoDialogMessage = e.message ?: "Check internet connection and try again"
                        )
                    }
                }
            } finally {
                ScannerEngine.recheckDeadlines = false
                setScanning(false, doneText, doneTone)
            }
        }
    }

    fun addLinks(rawInput: String) {
        if (_uiState.value.scanning) {
            showToast("Scan in progress")
            return
        }
        val (links, rejected) = ScannerParsing.parseLinkList(rawInput)
        if (links.isEmpty()) {
            if (rejected.isNotEmpty()) {
                _uiState.update {
                    it.copy(
                        infoDialogTitle = "Invalid link",
                        infoDialogMessage = "No giveaway links were found. Use direct dated links, for example:\nhttps://creator.club/011126/"
                    )
                }
            }
            return
        }

        viewModelScope.launch {
            setScanning(true, if (links.size == 1) "Checking 1 giveaway link..." else "Checking ${links.size} giveaway links...")
            try {
                val knownMap = appData.items.associateBy { GiveawayInfo.giveawayKey(it.url) }
                val validated = withContext(Dispatchers.IO) {
                    ScannerEngine.validateMany(links, knownMap, settings)
                }
                // Read again here: a giveaway may have been joined while the links were checked.
                val mutable = appData.items.toMutableList()
                ScannerEngine.mergeItems(mutable, validated)
                keepList(appData.copy(items = mutable))
                render()

                val active = validated.count { it.status == "active" }
                val ended = validated.count { it.status == "ended" }
                val other = validated.size - active - ended
                val summary = ArrayList<String>()
                if (active > 0) summary.add("$active running giveaway${if (active == 1) "" else "s"} added to Creator.")
                if (ended > 0) summary.add("$ended ended giveaway${if (ended == 1) "" else "s"} saved in History.")
                if (other > 0) {
                    val sample = validated.filter { it.status != "active" && it.status != "ended" }
                        .take(5).joinToString(", ") { GiveawayInfo.shortUrl(it.url) }
                    summary.add("$other page(s) saved but could not be checked yet: $sample")
                }
                if (rejected.isNotEmpty()) {
                    summary.add("${rejected.size} piece(s) skipped (not a dated .club giveaway link).")
                }
                _uiState.update {
                    it.copy(
                        infoDialogTitle = if (links.size == 1) "Link added" else "Links added",
                        infoDialogMessage = summary.joinToString("\n\n")
                    )
                }
            } catch (e: Exception) {
                ActivityLog.write("ERROR", "Add link failed: ${e.message}")
                _uiState.update {
                    it.copy(
                        infoDialogTitle = "Add links failed",
                        infoDialogMessage = e.message ?: "Could not check links"
                    )
                }
            } finally {
                setScanning(false, "Ready")
            }
        }
    }

    fun saveSettings(updated: AppSettings) {
        settings = dataStore.saveSettings(updated)
        refreshWirelessServerState()
        startAutoTimer()
        BackgroundChecks.schedule(getApplication<Application>(), settings)
        render()
        showToast("SETTINGS SAVED")
    }

    fun refreshWirelessServerState() {
        if (settings.wirelessSyncEnabled) {
            wirelessServer.start(settings.syncPort)
        } else {
            wirelessServer.stop()
        }
        val ips = MobileSyncServer.localWifiAddresses()
        val address = ips.firstOrNull()?.let { "$it:${settings.syncPort}" }.orEmpty()
        val pcRecent = (System.currentTimeMillis() - lastPcPingMs) < 12_000L
        _uiState.update {
            it.copy(
                wirelessListening = settings.wirelessSyncEnabled,
                wirelessAddress = address,
                wirelessPcSeen = pcRecent
            )
        }
    }

    private fun reloadActiveProfileState() {
        profilesState = dataStore.loadProfilesState()
        appData = dataStore.load(settings)
        syncMeta = dataStore.loadSyncMeta()
        refreshWirelessServerState()
        showRestoreNote()
        render()
    }

    // Waits for the saves still under way, so that the files read next are up to date.
    private fun changeProfile(then: () -> Unit = {}, change: () -> Unit) {
        viewModelScope.launch {
            storeMutex.withLock {
                change()
                reloadActiveProfileState()
            }
            then()
        }
    }

    fun createUserProfile(displayName: String) = changeProfile {
        val created = dataStore.createProfile(displayName)
        ActivityLog.write("USER", "Created profile ${created.displayName} (${created.userId})")
        showToast("USER ${created.displayName.uppercase()}")
    }

    fun switchUserProfile(userId: String) = changeProfile {
        val switched = dataStore.switchProfile(userId)
        ActivityLog.write("USER", "Switched to profile ${switched.displayName} (${switched.userId})")
        showToast("SWITCHED TO ${switched.displayName.uppercase()}")
    }

    fun renameUserProfile(userId: String, newName: String) = changeProfile {
        val renamed = dataStore.renameProfile(userId, newName)
        ActivityLog.write("USER", "Renamed profile ${renamed.userId} to ${renamed.displayName}")
        showToast("PROFILE RENAMED")
    }

    fun buildMyQrJson(): String {
        val active = currentActiveProfile()
        val urls = MobileSyncServer.localWifiAddresses().map { "http://$it:${settings.syncPort}" }
        return QrHelper.buildQrJson(
            userId = active.userId,
            userName = active.displayName,
            deviceId = syncMeta.deviceId,
            token = syncMeta.pairToken,
            urls = urls,
            port = settings.syncPort
        )
    }

    fun dismissQrMismatch() {
        _uiState.update { it.copy(pendingQrMismatch = null) }
    }

    fun handleScannedQr(raw: String) {
        val payload = QrHelper.parseQrPayload(raw)
        if (payload == null) {
            _uiState.update {
                it.copy(
                    infoDialogTitle = "Invalid QR Code",
                    infoDialogMessage = "This QR code or text is not a valid SkinClub GW Finder sync code."
                )
            }
            return
        }
        val firstUrl = payload.urls.firstOrNull().orEmpty()
        if (firstUrl.endsWith("/download", ignoreCase = true) || firstUrl.endsWith("/app.apk", ignoreCase = true)) {
            openUrl(firstUrl)
            return
        }
        val active = currentActiveProfile()
        if (payload.userId.isBlank() || payload.userId.equals(active.userId, ignoreCase = true)) {
            executeQrSync(payload)
        } else {
            _uiState.update { it.copy(pendingQrMismatch = payload) }
        }
    }

    fun resolveQrMismatchMerge() {
        val qr = _uiState.value.pendingQrMismatch ?: return
        _uiState.update { it.copy(pendingQrMismatch = null) }
        changeProfile(then = { executeQrSync(qr) }) {
            val active = currentActiveProfile()
            val unified = dataStore.mergeProfileInto(
                sourceUserId = active.userId,
                targetUserId = qr.userId,
                targetName = qr.userName.ifBlank { active.displayName },
                settings = settings
            )
            ActivityLog.write("USER", "Merged ${active.userId} into ${unified.displayName} (${unified.userId})")
        }
    }

    fun resolveQrMismatchSwitchProfile() {
        val qr = _uiState.value.pendingQrMismatch ?: return
        _uiState.update { it.copy(pendingQrMismatch = null) }
        changeProfile(then = { executeQrSync(qr) }) {
            val profile = dataStore.createProfile(qr.userName.ifBlank { qr.userId }, qr.userId)
            ActivityLog.write("USER", "Activated separate profile ${profile.displayName} (${profile.userId})")
        }
    }

    fun resolveQrMismatchKeepCurrent() {
        val qr = _uiState.value.pendingQrMismatch ?: return
        _uiState.update { it.copy(pendingQrMismatch = null) }
        executeQrSync(qr)
    }

    fun quickReSyncLastQr() {
        val paired = QrHelper.parseQrPayload(syncMeta.lastPairedQrJson)
        if (paired != null) {
            executeQrSync(paired)
            return
        }
        val custom = settings.customSyncUrl.trim()
        if (custom.isNotEmpty()) {
            syncOverUsbOrLan(custom)
            return
        }
        _uiState.update {
            it.copy(
                infoDialogTitle = "No Saved QR Pairing Yet",
                infoDialogMessage = "Tap 'Scan QR Code to Sync' once to pair with PC or another phone. After pairing, Quick Re-Sync works in one tap."
            )
        }
    }

    private fun executeQrSync(qr: QrSyncPayload) {
        if (_uiState.value.syncing) return
        val qrSnapshotJson = QrHelper.buildQrJson(
            userId = qr.userId,
            userName = qr.userName,
            deviceId = qr.deviceId,
            token = qr.token,
            urls = qr.urls,
            port = qr.port
        )
        keepSyncMeta(syncMeta.copy(lastPairedQrJson = qrSnapshotJson))
        _uiState.update {
            it.copy(
                syncing = true,
                statusText = "Syncing via QR Wi-Fi...",
                statusTone = StatusTone.NORMAL
            )
        }
        viewModelScope.launch {
            val active = currentActiveProfile()
            val sent = appData
            try {
                val res = SyncClient.syncWithQrPayload(
                    qr = qr,
                    userId = active.userId,
                    userName = active.displayName,
                    deviceId = syncMeta.deviceId,
                    localData = sent,
                    joinedEdits = syncMeta.joinedEdits
                )
                val pcLimit = res.pcHistoryLimit
                if (pcLimit != null && pcLimit > settings.historyLimit) {
                    settings = dataStore.saveSettings(settings.copy(historyLimit = pcLimit))
                }
                keepList(afterSync(sent, res.mergedData))
                val nowIso = DateUtils.nowUtcIso()
                val detail = buildString {
                    append("+${res.addedFromPc} new, ${res.updatedItems} updated, ${res.quizzesCount} quizzes.")
                    if (res.message.isNotBlank()) append(" ${res.message}")
                }
                keepSyncMeta(
                    syncMeta.copy(
                        lastSyncAt = nowIso,
                        lastSyncStatus = if (res.pendingQueuedOnPc) "QR synced (PC app running)" else "QR Wi-Fi synced",
                        lastSyncDetails = detail,
                        lastPairedQrJson = qrSnapshotJson
                    )
                )
                lastPcPingMs = System.currentTimeMillis()
                _uiState.update {
                    it.copy(
                        wirelessPcSeen = true,
                        statusText = "QR Wi-Fi sync complete",
                        statusTone = StatusTone.SUCCESS
                    )
                }
                showToast("QR SYNC COMPLETE")
                render()
            } catch (e: Exception) {
                ActivityLog.write("ERROR", "QR wireless sync failed (${qr.urls.joinToString()}): ${e.message}")
                keepSyncMeta(
                    syncMeta.copy(
                        lastSyncStatus = "QR sync failed",
                        lastSyncDetails = e.message ?: "Connection failed"
                    )
                )
                _uiState.update {
                    it.copy(
                        statusText = "Wi-Fi sync could not connect",
                        statusTone = StatusTone.WARNING,
                        infoDialogTitle = "Could Not Reach Sync Partner",
                        infoDialogMessage = buildString {
                            append("Make sure PC and phone are on the same Wi-Fi.\n\n")
                            append("If syncing with your PC, open SkinClub GW Finder there, go to the SYNC tab and:\n")
                            append("1. Click 'Allow Firewall' once, OR\n")
                            append("2. Click 'Find Phone on Wi-Fi' so the PC connects to this phone.\n\n")
                            append("Tried: ${qr.urls.joinToString(", ")}\n")
                            append("Details: ${e.message}")
                        }
                    )
                }
                render()
            } finally {
                _uiState.update { it.copy(syncing = false) }
            }
        }
    }

    // A scan that finished or a Join made while the sync was on its way must not be undone by its answer.
    private fun afterSync(sent: AppData, synced: AppData): AppData =
        if (appData === sent) synced else SyncMerger.merge(appData, synced, syncMeta.joinedEdits, emptyMap()).mergedData

    // Called from the sync server's thread; the list itself is only changed on the main thread. The PC gets its
    // answer after the list has been saved here.
    private suspend fun applyWirelessFromRemote(payload: WirelessApplyPayload): WirelessExportSnapshot = syncMutex.withLock {
        withContext(Dispatchers.Main) { applyOnMain(payload) }
    }

    private suspend fun applyOnMain(payload: WirelessApplyPayload): WirelessExportSnapshot {
        val pcLimit = payload.pcHistoryLimit
        if (pcLimit != null && pcLimit > settings.historyLimit) {
            settings = dataStore.saveSettings(settings.copy(historyLimit = pcLimit))
        }
        val merged = SyncMerger.merge(appData, payload.pcData, syncMeta.joinedEdits, payload.pcEdits)
        val saved = keepList(merged.mergedData)
        val nowIso = DateUtils.nowUtcIso()
        val detail = buildString {
            append("+${merged.addedFromRemote} new, ${merged.updatedCount} updated, ${merged.mergedData.quizzes.size} quizzes.")
            if (payload.message.isNotBlank()) append(" ${payload.message}")
        }
        keepSyncMeta(
            syncMeta.copy(
                lastSyncAt = nowIso,
                lastSyncStatus = if (payload.pendingQueuedOnPc) "Synced wirelessly (PC app running)" else "Synced wirelessly",
                lastSyncDetails = detail
            )
        )
        syncRequestedFlag = false
        lastPcPingMs = System.currentTimeMillis()
        ActivityLog.write("SYNC", "Wireless sync applied: $detail")
        _uiState.update {
            it.copy(
                syncing = false,
                wirelessPcSeen = true,
                statusText = "Wireless sync complete",
                statusTone = StatusTone.SUCCESS
            )
        }
        showToast("SYNCED WIRELESSLY")
        render()
        saved.join()
        return currentWirelessSnapshot()
    }

    private fun computeDataRevision(): String {
        val sb = StringBuilder()
        sb.append(appData.lastScan.orEmpty()).append('|')
        sb.append(appData.lastDeepScan.orEmpty()).append('|')
        sb.append(appData.items.size).append('|')
        sb.append(appData.quizzes.size).append('|')
        for (i in appData.items) {
            sb.append(GiveawayInfo.giveawayKey(i.url)).append(':')
                .append(i.joined).append(':')
                .append(i.joinedUpdatedAt.orEmpty()).append(':')
                .append(i.lastChecked.orEmpty()).append(':')
                .append(i.readAt.orEmpty()).append(';')
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(sb.toString().toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    fun probeUsbBridgeSilent() {
        refreshWirelessServerState()
        viewModelScope.launch {
            val url = SyncClient.buildUsbUrl(settings.syncPort)
            val alive = SyncClient.checkBridge(url)
            _uiState.update { it.copy(usbBridgeOnline = alive) }
        }
    }

    fun syncOverUsbOrLan(overrideUrl: String? = null) {
        if (_uiState.value.syncing) return
        val targetUrl = overrideUrl?.trim().takeIf { !it.isNullOrBlank() }
            ?: settings.customSyncUrl.takeIf { it.isNotBlank() }
            ?: SyncClient.buildUsbUrl(settings.syncPort)

        viewModelScope.launch {
            val active = currentActiveProfile()
            _uiState.update {
                it.copy(
                    syncing = true,
                    statusText = "Syncing...",
                    statusTone = StatusTone.NORMAL
                )
            }
            val sent = appData
            try {
                // The PC refuses a sync over Wi-Fi without the token from its QR code (only a USB cable is
                // trusted without one), so send the token saved when this phone last scanned that QR code.
                val res = SyncClient.syncWithEndpoint(
                    baseUrl = targetUrl,
                    deviceId = syncMeta.deviceId,
                    localData = sent,
                    joinedEdits = syncMeta.joinedEdits,
                    userId = active.userId,
                    userName = active.displayName,
                    token = QrHelper.parseQrPayload(syncMeta.lastPairedQrJson)?.token.orEmpty()
                )
                val pcLimit = res.pcHistoryLimit
                if (pcLimit != null && pcLimit > settings.historyLimit) {
                    settings = dataStore.saveSettings(settings.copy(historyLimit = pcLimit))
                }
                keepList(afterSync(sent, res.mergedData))
                val nowIso = DateUtils.nowUtcIso()
                val detail = buildString {
                    append("+${res.addedFromPc} new, ${res.updatedItems} updated, ${res.quizzesCount} quizzes.")
                    if (res.message.isNotBlank()) append(" ${res.message}")
                }
                keepSyncMeta(
                    syncMeta.copy(
                        lastSyncAt = nowIso,
                        lastSyncStatus = if (res.pendingQueuedOnPc) "Synced PC -> Phone (PC app running)" else "Synced cleanly",
                        lastSyncDetails = detail
                    )
                )
                lastPcPingMs = System.currentTimeMillis()
                _uiState.update {
                    it.copy(
                        usbBridgeOnline = targetUrl.startsWith("http://127.0.0.1"),
                        wirelessPcSeen = true,
                        statusText = "Sync complete",
                        statusTone = StatusTone.SUCCESS
                    )
                }
                showToast("SYNC COMPLETE")
                render()
            } catch (e: Exception) {
                ActivityLog.write("ERROR", "Manual URL sync failed ($targetUrl): ${e.message}")
                val isLocalUsb = targetUrl.startsWith("http://127.0.0.1")
                val hint = if (isLocalUsb) {
                    "Could not reach $targetUrl.\n\nTo sync wirelessly without USB, open SYNC and tap 'Scan QR Code to Sync'."
                } else {
                    "Could not reach $targetUrl.\n\nCheck Wi-Fi, then click 'Allow Firewall' in the SYNC tab of SkinClub GW Finder on your PC.\n(${e.message})"
                }
                keepSyncMeta(
                    syncMeta.copy(
                        lastSyncStatus = "Sync failed",
                        lastSyncDetails = e.message ?: "Connection failed"
                    )
                )
                _uiState.update {
                    it.copy(
                        usbBridgeOnline = false,
                        statusText = "Sync unreachable",
                        statusTone = StatusTone.WARNING,
                        infoDialogTitle = "Sync not connected",
                        infoDialogMessage = hint
                    )
                }
                render()
            } finally {
                _uiState.update { it.copy(syncing = false) }
            }
        }
    }

    fun exportList(uri: Uri) {
        viewModelScope.launch {
            try {
                val json = dataStore.exportJson(appData)
                withContext(Dispatchers.IO) {
                    // "wt": a file that is replaced must not keep the end of its old, longer text.
                    val out = getApplication<Application>().contentResolver.openOutputStream(uri, "wt")
                        ?: throw IOException("the file could not be opened")
                    out.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                }
                ActivityLog.write("APP", "Giveaway list exported: ${appData.items.size} giveaways, ${appData.quizzes.size} quizzes")
                showToast("GIVEAWAY LIST EXPORTED")
            } catch (e: Exception) {
                ActivityLog.write("ERROR", "Giveaway list export failed: ${e.message}")
                showInfo("Export failed", "The giveaway list could not be written to that file (${e.message}). Try another folder.")
            }
        }
    }

    fun importList(uri: Uri) {
        viewModelScope.launch {
            try {
                val imported = withContext(Dispatchers.IO) {
                    val input = getApplication<Application>().contentResolver.openInputStream(uri)
                        ?: throw IOException("the file could not be opened")
                    JsonCodec.decodeAppData(input.use { it.readBytes() }.toString(Charsets.UTF_8))
                }
                if (imported.items.isEmpty() && imported.quizzes.isEmpty()) throw IOException("no giveaways in it")
                val merged = SyncMerger.merge(appData, imported, syncMeta.joinedEdits, emptyMap())
                keepList(merged.mergedData)
                val nowIso = DateUtils.nowUtcIso()
                keepSyncMeta(
                    syncMeta.copy(
                        lastSyncAt = nowIso,
                        lastSyncStatus = "Imported giveaway list",
                        lastSyncDetails = "+${merged.addedFromRemote} new, ${merged.updatedCount} updated, ${merged.mergedData.quizzes.size} quizzes."
                    )
                )
                showToast("GIVEAWAY LIST IMPORTED")
                render()
            } catch (e: Exception) {
                ActivityLog.write("ERROR", "Giveaway list import failed: ${e.message}")
                _uiState.update {
                    it.copy(
                        infoDialogTitle = "Import failed",
                        infoDialogMessage = "Selected file is not a valid SkinClub GW Finder giveaway list (${e.message})."
                    )
                }
            }
        }
    }

    private fun setScanning(value: Boolean, message: String, tone: StatusTone = if (value) StatusTone.WARNING else StatusTone.NORMAL) {
        ActivityLog.write("APP", if (value) message else "Operation finished")
        _uiState.update {
            it.copy(
                scanning = value,
                statusText = message,
                statusTone = tone,
                scanProgress = ScannerEngine.currentProgress()
            )
        }
        progressJob?.cancel()
        if (value) {
            progressJob = viewModelScope.launch {
                while (isActive) {
                    _uiState.update { it.copy(scanProgress = ScannerEngine.currentProgress()) }
                    delay(400)
                }
            }
        }
    }

    // While the app is open: the daily Refresh once its time has passed, also when it was missed with the app
    // closed, and a Deep Search now and then only if that is turned on in Settings.
    private fun startAutoTimer() {
        autoLoopJob?.cancel()
        autoLoopJob = viewModelScope.launch {
            var lastTry: Instant? = null
            while (isActive) {
                val now = Instant.now()
                if (!_uiState.value.scanning && refreshDue() && lastTry.let { it == null || now.isAfter(it.plusSeconds(15 * 60L)) }) {
                    lastTry = now
                    refresh(manual = false)
                }
                delay(60_000L)
                if (!_uiState.value.scanning && ScannerEngine.autoDeepSearchDue(appData.lastDeepScan, lastAutoDeepAttemptUtc, settings.autoDeepSearchMinutes, Instant.now())) {
                    lastAutoDeepAttemptUtc = Instant.now()
                    deepSearch(manual = false)
                }
            }
        }
    }

    private fun refreshDue() = DailyRefresh.due(appData.lastScan, settings.dailyRefresh, ZonedDateTime.now())

    // The daily Refresh while the app is open, or kept by Android with its timer asleep: the list is in memory
    // here, so it is refreshed here. False = it could not be done and should be tried again.
    private suspend fun refreshFromBackground(): Boolean {
        while (!initialLoadCompleted) delay(200)
        _uiState.first { !it.scanning }
        if (!refreshDue()) return true
        refresh(manual = false)
        _uiState.first { !it.scanning }
        return !refreshDue()
    }

    private fun activeKeys(): Set<String> = Alerts.activeKeys(appData)

    private fun wonKeys(): Set<String> = Alerts.wonKeys(appData)

    private fun notifyWins(before: Set<String>) = Alerts.showWins(getApplication<Application>(), settings, appData, before)

    private fun notifyChanges(before: Set<String>) = Alerts.showChanges(getApplication<Application>(), settings, appData, before)

    private fun showToast(text: String) {
        toastClearJob?.cancel()
        _uiState.update { it.copy(toastMessage = text) }
        toastClearJob = viewModelScope.launch {
            delay(1500)
            _uiState.update { if (it.toastMessage == text) it.copy(toastMessage = null) else it }
        }
    }

    private fun render() {
        val curState = _uiState.value
        val tab = curState.activeTab
        val searchQuery = curState.searchQuery
        val filterField = curState.filterField
        val sortState = curState.sortState
        val dataSnap = appData
        val settingsSnap = settings
        val syncMetaSnap = syncMeta
        val activeProf = currentActiveProfile()
        val allProfs = profilesState.profiles

        renderJob?.cancel()
        renderJob = viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                val activeItems = dataSnap.items.filter { it.status.equals("active", ignoreCase = true) && !it.joined }
                val endedItems = dataSnap.items.filter { it.status.equals("ended", ignoreCase = true) && !it.joined }
                val historyCount = if (settingsSnap.historyLatestOnly) GiveawayInfo.latestPerCreator(endedItems).size else endedItems.size
                val joinedCount = dataSnap.items.count { it.joined }
                val liveQuizzes = dataSnap.quizzes.count { it.status.equals("active", ignoreCase = true) }

                val counts = TabCounts(
                    creator = activeItems.size,
                    quizzes = liveQuizzes,
                    joined = joinedCount,
                    history = historyCount,
                    won = dataSnap.items.count { !it.wonPrize.isNullOrEmpty() }
                )

                val stats = buildStats(dataSnap, activeItems, joinedCount)
                val filtered = filterAndSort(dataSnap, settingsSnap, tab, searchQuery, filterField, sortState)

                val (title, subtitle) = when (tab) {
                    MainTab.CREATOR -> "CREATOR GIVEAWAYS" to if (searchQuery.isNotBlank()) {
                        "${filtered.size} match${if (filtered.size == 1) "" else "es"}"
                    } else {
                        "Running and not joined yet · tap promo to copy, link to open"
                    }
                    MainTab.QUIZZES -> "QUIZZES" to if (searchQuery.isNotBlank()) {
                        "${filtered.size} match${if (filtered.size == 1) "" else "es"}"
                    } else if (dataSnap.quizzes.isEmpty()) {
                        "Tap Refresh or Sync to load community.skin.club quizzes"
                    } else {
                        "$liveQuizzes live of ${dataSnap.quizzes.size} · live quizzes first"
                    }
                    MainTab.JOINED -> "JOINED GIVEAWAYS" to if (searchQuery.isNotBlank()) {
                        "${filtered.size} match${if (filtered.size == 1) "" else "es"}"
                    } else {
                        "Saved by you · tap × to move an item back"
                    }
                    MainTab.HISTORY -> "GIVEAWAY HISTORY" to if (searchQuery.isNotBlank()) {
                        "${filtered.size} match${if (filtered.size == 1) "" else "es"}"
                    } else if (settingsSnap.historyLatestOnly) {
                        "Newest first · latest per creator"
                    } else {
                        "Every ended giveaway · newest first"
                    }
                    MainTab.WON -> "WON" to if (searchQuery.isNotBlank()) {
                        "${filtered.size} match${if (filtered.size == 1) "" else "es"}"
                    } else if (settingsSnap.steamIdentity.isBlank() && filtered.isEmpty()) {
                        // Wins synced from the PC still show; only ask for the profile when there is nothing yet.
                        "Add your Steam profile link or name in Settings"
                    } else {
                        "Prizes found for your Steam profile · from winners lists"
                    }
                    MainTab.LOGS -> "ACTIVITY LOGS" to "Live scanner and sync diagnostics"
                }
                Triple(filtered, counts, Pair(stats, Pair(title, subtitle)))
            }

            val filtered = result.first
            val counts = result.second
            val stats = result.third.first
            val (title, subtitle) = result.third.second

            _uiState.update {
                it.copy(
                    items = filtered,
                    counts = counts,
                    stats = stats,
                    lastCheckedText = "Last checked: ${DateUtils.formatLastChecked(dataSnap.lastScan)}",
                    oldGiveawaySites = ScannerEngine.pendingArchiveSites(dataSnap).size,
                    viewTitle = title,
                    viewSubtitle = subtitle,
                    settings = settingsSnap,
                    syncMeta = syncMetaSnap,
                    activeProfile = activeProf,
                    profiles = allProfs,
                    initialLoaded = initialLoadCompleted || it.initialLoaded
                )
            }
        }
    }

    private fun buildStats(dataSnap: AppData, running: List<GiveawayItem>, joinedCount: Int): DashboardStats {
        var tickets = 0L
        for (i in running) {
            val pair = ScannerParsing.tryTicketNumbers(i.ticket)
            if (pair != null) tickets += pair.first
        }
        val activeSub = if (tickets > 0) "%,d tickets left to grab".format(Locale.US, tickets) else "Deep Search finds new ones"

        val today = LocalDate.now()
        val ending = running.filter {
            val d = DateUtils.parseLocalDate(it.deadline)
            d != null && DateUtils.daysBetween(today, d) <= 2L
        }
        val endingSub = if (ending.isEmpty()) {
            "Nothing about to close"
        } else {
            ending.take(3).joinToString(", ") { it.creator } + if (ending.size > 3) ", ..." else ""
        }

        val joinedRunning = dataSnap.items.count { it.joined && it.status.equals("active", ignoreCase = true) }
        val joinedSub = if (joinedCount == 0) "Tap + on a giveaway to save it" else "$joinedRunning still running"

        var best: BigDecimal? = null
        var atBest = 0
        for (i in running) {
            val amount = ScannerParsing.tryMinimumDepositValue(i.minimumDeposit) ?: continue
            val cmp = best?.let { amount.compareTo(it) } ?: -1
            if (cmp < 0) {
                best = amount
                atBest = 1
            } else if (cmp == 0) {
                atBest++
            }
        }
        val cheapestVal = if (atBest == 0 || best == null) "–" else ScannerParsing.usdAmount(best.toPlainString())
        val cheapestSub = when (atBest) {
            0 -> "No deposit known yet"
            1 -> "1 giveaway at this deposit"
            else -> "$atBest giveaways at this deposit"
        }

        return DashboardStats(
            activeCount = running.size,
            activeSubtitle = activeSub,
            endingCount = ending.size,
            endingSubtitle = endingSub,
            joinedCount = joinedCount,
            joinedSubtitle = joinedSub,
            cheapestValue = cheapestVal,
            cheapestSubtitle = cheapestSub
        )
    }

    private fun filterAndSort(
        dataSnap: AppData,
        settingsSnap: AppSettings,
        tab: MainTab,
        rawQuery: String,
        field: FilterField,
        sortState: SortState
    ): List<GiveawayItem> {
        var list = when (tab) {
            MainTab.QUIZZES -> dataSnap.quizzes
            MainTab.JOINED -> dataSnap.items.filter { it.joined }
            MainTab.HISTORY -> {
                val ended = dataSnap.items.filter { !it.joined && it.status.equals("ended", ignoreCase = true) }
                if (settingsSnap.historyLatestOnly) GiveawayInfo.latestPerCreator(ended) else ended
            }
            MainTab.CREATOR -> dataSnap.items.filter { !it.joined && it.status.equals("active", ignoreCase = true) }
            MainTab.WON -> dataSnap.items.filter { !it.wonPrize.isNullOrEmpty() }
            MainTab.LOGS -> emptyList()
        }

        val q = rawQuery.trim()
        if (q.isNotEmpty()) {
            list = list.filter { item ->
                when (field) {
                    FilterField.CREATOR_NAME -> item.creator.contains(q, ignoreCase = true)
                    FilterField.URL -> item.url.contains(q, ignoreCase = true)
                    FilterField.PRIZE_POOL -> item.prizePool.contains(q, ignoreCase = true)
                    FilterField.TICKET -> item.ticket.contains(q, ignoreCase = true)
                    FilterField.PROMOCODE -> item.promoCode.contains(q, ignoreCase = true)
                    FilterField.MINIMUM_DEPOSIT -> item.minimumDeposit.contains(q, ignoreCase = true)
                    FilterField.DEADLINE -> item.deadline.contains(q, ignoreCase = true)
                    FilterField.ALL_FIELDS ->
                        item.creator.contains(q, ignoreCase = true) ||
                            item.url.contains(q, ignoreCase = true) ||
                            item.ticket.contains(q, ignoreCase = true) ||
                            item.promoCode.contains(q, ignoreCase = true) ||
                            item.minimumDeposit.contains(q, ignoreCase = true) ||
                            item.prizePool.contains(q, ignoreCase = true) ||
                            item.deadline.contains(q, ignoreCase = true)
                }
            }
        }

        return list.sortedWith { a, b -> compareItems(a, b, tab, sortState) }
    }

    private fun compareItems(a: GiveawayItem, b: GiveawayItem, tab: MainTab, sort: SortState): Int {
        val isQuizzes = tab == MainTab.QUIZZES
        val isHistory = tab == MainTab.HISTORY || tab == MainTab.WON
        val isJoined = tab == MainTab.JOINED

        if (isQuizzes && sort.column == SortColumn.DEADLINE) {
            val order = ScannerQuizzes.quizTimelineOrder(a, b)
            return if (sort.ascending) order else -order
        }

        var cmp = 0
        when {
            isQuizzes && sort.column == SortColumn.TICKET -> {
                val ap = a.ticket.toLongOrNull()
                val bp = b.ticket.toLongOrNull()
                if ((ap != null) != (bp != null)) return if (ap != null) -1 else 1
                if (ap != null && bp != null) cmp = ap.compareTo(bp)
            }
            isQuizzes && sort.column == SortColumn.PRIZE_POOL -> {
                cmp = a.prizePool.compareTo(b.prizePool, ignoreCase = true)
            }
            sort.column == SortColumn.TICKET -> {
                val at = ScannerParsing.tryTicketNumbers(a.ticket)
                val bt = ScannerParsing.tryTicketNumbers(b.ticket)
                if ((at != null) != (bt != null)) return if (at != null) -1 else 1
                if (at != null && bt != null) {
                    cmp = at.first.compareTo(bt.first)
                    if (cmp == 0) cmp = at.second.compareTo(bt.second)
                } else {
                    // Giveaways without a ticket limit: by how many people take part.
                    val ap = a.participants?.toLongOrNull()
                    val bp = b.participants?.toLongOrNull()
                    if ((ap != null) != (bp != null)) return if (ap != null) -1 else 1
                    if (ap != null && bp != null) cmp = ap.compareTo(bp)
                }
            }
            sort.column == SortColumn.DEADLINE && isHistory -> {
                cmp = GiveawayInfo.recency(a).compareTo(GiveawayInfo.recency(b))
                if (cmp == 0) cmp = GiveawayInfo.giveawayDate(a.url).compareTo(GiveawayInfo.giveawayDate(b.url))
            }
            sort.column == SortColumn.DEADLINE -> {
                val ah = ScannerParsing.tryDeadlineDate(a, isHistory || (isJoined && a.status.equals("ended", ignoreCase = true)))
                val bh = ScannerParsing.tryDeadlineDate(b, isHistory || (isJoined && b.status.equals("ended", ignoreCase = true)))
                if ((ah != null) != (bh != null)) return if (ah != null) -1 else 1
                if (ah != null && bh != null) cmp = ah.compareTo(bh)
            }
            sort.column == SortColumn.PRIZE_POOL -> {
                val av = ScannerParsing.tryUsdValue(a.prizePool)
                val bv = ScannerParsing.tryUsdValue(b.prizePool)
                if ((av != null) != (bv != null)) return if (av != null) -1 else 1
                if (av != null && bv != null) cmp = av.compareTo(bv)
            }
            sort.column == SortColumn.PROMOCODE -> {
                cmp = a.promoCode.compareTo(b.promoCode, ignoreCase = true)
            }
            sort.column == SortColumn.MINIMUM_DEPOSIT -> {
                val av = ScannerParsing.tryMinimumDepositValue(a.minimumDeposit)
                val bv = ScannerParsing.tryMinimumDepositValue(b.minimumDeposit)
                if ((av != null) != (bv != null)) return if (av != null) -1 else 1
                if (av != null && bv != null) cmp = av.compareTo(bv)
            }
            sort.column == SortColumn.LINK -> {
                cmp = a.url.compareTo(b.url, ignoreCase = true)
            }
            else -> {
                cmp = a.creator.compareTo(b.creator, ignoreCase = true)
            }
        }

        if (cmp == 0) cmp = a.creator.compareTo(b.creator, ignoreCase = true)
        cmp = if (sort.ascending) cmp else -cmp
        if (cmp == 0) cmp = GiveawayInfo.giveawayDate(b.url).compareTo(GiveawayInfo.giveawayDate(a.url))
        return cmp
    }

    override fun onCleared() {
        renderJob?.cancel()
        wirelessServer.stop()
        wirelessWaitJob?.cancel()
        autoLoopJob?.cancel()
        progressJob?.cancel()
        BackgroundChecks.appClosing(backgroundCheck)
        // Saves already on their way come first: only then may a background check read the list.
        saveScope.launch { storeMutex.withLock { BackgroundChecks.guard.appClosed() } }
        super.onCleared()
    }
}
