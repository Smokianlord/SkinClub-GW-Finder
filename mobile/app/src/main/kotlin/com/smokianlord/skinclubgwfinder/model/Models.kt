package com.smokianlord.skinclubgwfinder.model

import com.smokianlord.skinclubgwfinder.background.DailyRefresh

import androidx.compose.runtime.Immutable

enum class MainTab(val label: String) {
    CREATOR("Creator"),
    QUIZZES("Quizzes"),
    JOINED("Joined"),
    HISTORY("History"),
    WON("Won"),
    LOGS("Logs")
}

enum class FilterField(val label: String) {
    CREATOR_NAME("Creator name"),
    ALL_FIELDS("All fields"),
    URL("URL"),
    PRIZE_POOL("Prize pool"),
    TICKET("Ticket"),
    PROMOCODE("Promocode"),
    MINIMUM_DEPOSIT("Minimum deposit"),
    DEADLINE("Deadline")
}

enum class SortColumn(val label: String) {
    CREATOR("Creator"),
    LINK("Link"),
    PRIZE_POOL("PrizePool"),
    TICKET("Ticket"),
    PROMOCODE("PromoCode"),
    MINIMUM_DEPOSIT("MinimumDeposit"),
    DEADLINE("Deadline")
}

@Immutable
data class SortState(
    val column: SortColumn,
    val ascending: Boolean
)

@Immutable
data class GiveawayItem(
    val id: String = "",
    val userId: String = "",
    val creator: String = "",
    val url: String = "",
    val status: String = "unknown",
    val ticket: String = "-",
    // How many people take part, for example "27"; null when the page does not say.
    val participants: String? = null,
    val promoCode: String = "-",
    val minimumDeposit: String = "-",
    val prizePool: String = "-",
    val deadline: String = "-",
    val lastChecked: String? = null,
    // When the page was last really read as a giveaway (ISO UTC). lastChecked also moves when a check
    // fails, so it must not decide which device has the newer numbers: sync compares readAt.
    val readAt: String? = null,
    val source: String? = null,
    val error: String? = null,
    val joined: Boolean = false,
    val joinedAt: String? = null,
    val joinedUpdatedAt: String? = null,
    val historySince: String? = null,
    val renderedAt: String? = null,
    val endsAt: String? = null,
    // Your prize(s) from this giveaway's winners list; "" = list read, not won; null = not read yet.
    val wonPrize: String? = null,
    // When the winners list was found on the page (ISO UTC); null while it is not published.
    val resultsCheckedAt: String? = null,
    // The Steam identity key the page was last checked for (see WinCheck.identityKey).
    val winIdentity: String? = null,
    // Wins found for other Steam profiles set earlier (see WinCheck.profileWin); shown again for that profile.
    val profileWins: String? = null,
    val unreachable: Boolean = false
)

@Immutable
data class AppData(
    val items: List<GiveawayItem> = emptyList(),
    val quizzes: List<GiveawayItem> = emptyList(),
    val lastScan: String? = null,
    val lastDeepScan: String? = null,
    // When a Deep Search last included YouTube and web search (see ScannerEngine.webSearchDue).
    val lastWebSearch: String? = null,
    // Creator sites Deep Search has already looked up two years back (see ScannerEngine.archiveSlugs).
    val archivedHosts: List<String> = emptyList()
)

@Immutable
data class AppSettings(
    // The time of the one automatic Refresh a day, "HH:mm" in the phone's time zone (see DailyRefresh).
    val dailyRefresh: String = DailyRefresh.DEFAULT,
    // Only while the app is open; 0 = off. Background checks never run a Deep Search.
    val autoDeepSearchMinutes: Int = 0,
    val historyLimit: Int = 100,
    val notifications: Boolean = true,
    val historyLatestOnly: Boolean = true,
    val httpTimeoutSeconds: Int = 20,
    val renderTimeoutSeconds: Int = 30,
    val metadataRetryHours: Int = 12,
    val probeConcurrency: Int = 24,
    val perHostConcurrency: Int = 4,
    val deadlineRecheckMinutes: Int = 30,
    val syncPort: Int = 47821,
    val customSyncUrl: String = "",
    val wirelessSyncEnabled: Boolean = true,
    // Your Steam profile link, SteamID64 or Steam name: ended giveaways' winners lists are checked for it.
    val steamIdentity: String = "",
    // The daily Refresh also runs while the app is closed (see BackgroundChecks).
    val backgroundChecks: Boolean = false
) {
    fun normalized(): AppSettings = copy(
        dailyRefresh = DailyRefresh.parse(dailyRefresh)?.toString() ?: DailyRefresh.DEFAULT,
        autoDeepSearchMinutes = if (autoDeepSearchMinutes <= 0) 0 else autoDeepSearchMinutes.coerceIn(15, 1440),
        historyLimit = historyLimit.coerceIn(5, 500),
        httpTimeoutSeconds = httpTimeoutSeconds.coerceIn(3, 60),
        renderTimeoutSeconds = renderTimeoutSeconds.coerceIn(10, 120),
        metadataRetryHours = metadataRetryHours.coerceIn(1, 168),
        probeConcurrency = probeConcurrency.coerceIn(4, 64),
        perHostConcurrency = perHostConcurrency.coerceIn(1, 16),
        deadlineRecheckMinutes = deadlineRecheckMinutes.coerceIn(5, 1440),
        syncPort = syncPort.coerceIn(1024, 65535),
        customSyncUrl = customSyncUrl.trim(),
        steamIdentity = steamIdentity.trim().take(200)
    )
}

data class Candidate(
    val creator: String?,
    val url: String,
    val source: String
)

data class ParseResult(
    val status: String,
    val ticket: String,
    val promoCode: String,
    val minimumDeposit: String,
    val prizePool: String,
    val deadline: String,
    val remaining: Int? = null,
    val total: Int? = null,
    val participants: String? = null,
    // The site's empty template (0/0 tickets, no end date), served while its data is unavailable.
    val emptyPage: Boolean = false
)

data class RenderedFields(
    val deadline: String = "-",
    val promoCode: String = "-",
    val minimumDeposit: String = "-"
)

@Immutable
data class JoinedEditRecord(
    val joined: Boolean,
    val updatedAt: String
)

@Immutable
data class UserProfile(
    val userId: String,
    val displayName: String,
    val createdAt: String
)

@Immutable
data class ProfilesState(
    val activeUserId: String,
    val deviceId: String,
    val profiles: List<UserProfile>
)

@Immutable
data class QrSyncPayload(
    val version: Int = 2,
    val userId: String,
    val userName: String,
    val deviceId: String,
    val token: String,
    val urls: List<String>,
    val port: Int = 47821
)

@Immutable
data class SyncMeta(
    val deviceId: String = "",
    val lastSyncAt: String? = null,
    val lastSyncStatus: String = "Not synced yet",
    val lastSyncDetails: String = "",
    val pairToken: String = "",
    val lastPairedQrJson: String = "",
    val joinedEdits: Map<String, JoinedEditRecord> = emptyMap()
)

@Immutable
data class SyncResponseInfo(
    val mergedData: AppData,
    val pcRunning: Boolean,
    val pendingQueuedOnPc: Boolean,
    val message: String,
    val addedFromPc: Int,
    val updatedItems: Int,
    val quizzesCount: Int,
    val pcHistoryLimit: Int? = null,
    val userId: String = "",
    val userName: String = ""
)
