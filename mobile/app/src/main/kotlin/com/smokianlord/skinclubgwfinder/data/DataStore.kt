package com.smokianlord.skinclubgwfinder.data

import android.content.Context
import com.smokianlord.skinclubgwfinder.model.AppData
import com.smokianlord.skinclubgwfinder.model.AppSettings
import com.smokianlord.skinclubgwfinder.model.GiveawayItem
import com.smokianlord.skinclubgwfinder.model.JoinedEditRecord
import com.smokianlord.skinclubgwfinder.model.ProfilesState
import com.smokianlord.skinclubgwfinder.model.SyncMeta
import com.smokianlord.skinclubgwfinder.model.UserProfile
import com.smokianlord.skinclubgwfinder.scanner.GiveawayInfo
import com.smokianlord.skinclubgwfinder.scanner.ScannerParsing
import com.smokianlord.skinclubgwfinder.sync.SyncMerger
import com.smokianlord.skinclubgwfinder.util.DateUtils
import java.io.File
import java.security.SecureRandom
import java.util.UUID

class DataStore(context: Context) {
    private val dataDir = File(context.filesDir, "skinclub_data").apply { mkdirs() }
    private val usersDir = File(dataDir, "users").apply { mkdirs() }
    private val profilesFile = File(dataDir, "profiles.json")
    private val settingsFile = File(dataDir, "settings.json")
    private val legacyDataFile = File(dataDir, "data.json")
    private val legacySyncMetaFile = File(dataDir, "sync_meta.json")
    private val fileLock = Any()

    init {
        ensureProfilesInitialized()
    }

    private fun newShortId(prefix: String, chars: Int = 8): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val rng = SecureRandom()
        return buildString {
            append(prefix).append('-')
            repeat(chars) { append(alphabet[rng.nextInt(alphabet.length)]) }
        }
    }

    private fun sanitizeId(id: String): String =
        id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifBlank { "default" }

    private fun userDir(userId: String): File =
        File(usersDir, sanitizeId(userId)).apply { mkdirs() }

    private fun dataFileFor(userId: String): File = File(userDir(userId), "data.json")
    private fun syncMetaFileFor(userId: String): File = File(userDir(userId), "sync_meta.json")

    private fun ensureProfilesInitialized() {
        synchronized(fileLock) {
            if (profilesFile.exists()) return
            val defaultId = newShortId("SCU", 8)
            var deviceId = UUID.randomUUID().toString()
            if (legacySyncMetaFile.exists()) {
                runCatching {
                    val oldMeta = JsonCodec.decodeSyncMeta(legacySyncMetaFile.readText(Charsets.UTF_8))
                    if (oldMeta.deviceId.isNotBlank()) deviceId = oldMeta.deviceId
                }
            }
            val initialState = ProfilesState(
                activeUserId = defaultId,
                deviceId = deviceId,
                profiles = listOf(
                    UserProfile(
                        userId = defaultId,
                        displayName = "My Profile",
                        createdAt = DateUtils.nowUtcIso()
                    )
                )
            )
            // Safely migrate legacy single-user data.json without ever deleting or losing it
            if (legacyDataFile.exists()) {
                runCatching {
                    val backup = File(dataDir, "data.json.pre-multiuser.bak")
                    if (!backup.exists()) legacyDataFile.copyTo(backup, overwrite = false)
                    legacyDataFile.copyTo(dataFileFor(defaultId), overwrite = true)
                }
            }
            if (legacySyncMetaFile.exists()) {
                runCatching {
                    legacySyncMetaFile.copyTo(syncMetaFileFor(defaultId), overwrite = true)
                }
            }
            saveProfilesStateLocked(initialState)
        }
    }

    fun loadProfilesState(): ProfilesState {
        synchronized(fileLock) {
            ensureProfilesInitialized()
            return try {
                val loaded = JsonCodec.decodeProfilesState(profilesFile.readText(Charsets.UTF_8))
                val profiles = loaded.profiles.ifEmpty {
                    listOf(UserProfile(newShortId("SCU", 8), "My Profile", DateUtils.nowUtcIso()))
                }
                val activeId = if (profiles.any { it.userId == loaded.activeUserId }) {
                    loaded.activeUserId
                } else {
                    profiles.first().userId
                }
                val devId = loaded.deviceId.ifBlank { UUID.randomUUID().toString() }
                val normalized = ProfilesState(activeId, devId, profiles)
                if (normalized != loaded) saveProfilesStateLocked(normalized)
                normalized
            } catch (_: Exception) {
                val fallback = ProfilesState(
                    activeUserId = newShortId("SCU", 8),
                    deviceId = UUID.randomUUID().toString(),
                    profiles = listOf(UserProfile(newShortId("SCU", 8), "My Profile", DateUtils.nowUtcIso()))
                )
                saveProfilesStateLocked(fallback)
                fallback
            }
        }
    }

    private fun saveProfilesStateLocked(state: ProfilesState) {
        val json = JsonCodec.encodeProfilesState(state)
        val tmp = File(dataDir, "profiles.json.tmp")
        tmp.writeText(json, Charsets.UTF_8)
        if (!tmp.renameTo(profilesFile)) {
            profilesFile.writeText(json, Charsets.UTF_8)
            tmp.delete()
        }
    }

    fun activeProfile(): UserProfile {
        val state = loadProfilesState()
        return state.profiles.firstOrNull { it.userId == state.activeUserId } ?: state.profiles.first()
    }

    fun createProfile(displayName: String, explicitUserId: String? = null): UserProfile {
        synchronized(fileLock) {
            val state = loadProfilesState()
            val targetId = explicitUserId?.trim().takeIf { !it.isNullOrBlank() } ?: newShortId("SCU", 8)
            val existing = state.profiles.firstOrNull { it.userId.equals(targetId, ignoreCase = true) }
            if (existing != null) {
                saveProfilesStateLocked(state.copy(activeUserId = existing.userId))
                return existing
            }
            val cleanName = displayName.trim().ifBlank { "User ${state.profiles.size + 1}" }
            val created = UserProfile(
                userId = targetId,
                displayName = cleanName,
                createdAt = DateUtils.nowUtcIso()
            )
            saveProfilesStateLocked(
                state.copy(
                    activeUserId = created.userId,
                    profiles = state.profiles + created
                )
            )
            return created
        }
    }

    fun switchProfile(userId: String): UserProfile {
        synchronized(fileLock) {
            val state = loadProfilesState()
            val match = state.profiles.firstOrNull { it.userId.equals(userId, ignoreCase = true) }
                ?: return activeProfile()
            saveProfilesStateLocked(state.copy(activeUserId = match.userId))
            return match
        }
    }

    fun renameProfile(userId: String, newName: String): UserProfile {
        synchronized(fileLock) {
            val clean = newName.trim()
            if (clean.isEmpty()) return activeProfile()
            val state = loadProfilesState()
            val updated = state.profiles.map {
                if (it.userId == userId) it.copy(displayName = clean) else it
            }
            saveProfilesStateLocked(state.copy(profiles = updated))
            return updated.firstOrNull { it.userId == userId } ?: activeProfile()
        }
    }

    fun mergeProfileInto(sourceUserId: String, targetUserId: String, targetName: String, settings: AppSettings): UserProfile {
        synchronized(fileLock) {
            val sourceData = loadForUser(sourceUserId, settings)
            val sourceMeta = loadSyncMetaForUser(sourceUserId)
            val targetProfile = createProfile(targetName, targetUserId)
            val targetData = loadForUser(targetProfile.userId, settings)
            val targetMeta = loadSyncMetaForUser(targetProfile.userId)
            val merged = SyncMerger.merge(targetData, sourceData, targetMeta.joinedEdits, sourceMeta.joinedEdits)
            saveForUser(targetProfile.userId, tagWithUser(merged.mergedData, targetProfile.userId), settings)
            val combinedEdits = targetMeta.joinedEdits.toMutableMap().apply {
                for ((k, v) in sourceMeta.joinedEdits) {
                    val cur = this[k]
                    val vt = DateUtils.parseInstantUtc(v.updatedAt)
                    val ct = DateUtils.parseInstantUtc(cur?.updatedAt)
                    if (cur == null || (vt != null && (ct == null || vt.isAfter(ct)))) this[k] = v
                }
            }
            saveSyncMetaForUser(targetProfile.userId, targetMeta.copy(joinedEdits = combinedEdits))
            return switchProfile(targetProfile.userId)
        }
    }

    fun load(settings: AppSettings = loadSettings()): AppData =
        loadForUser(activeProfile().userId, settings)

    fun loadForUser(userId: String, settings: AppSettings = loadSettings()): AppData {
        synchronized(fileLock) {
            val file = dataFileFor(userId)
            if (!file.exists()) {
                val initial = tagWithUser(defaultData(), userId)
                saveForUser(userId, initial, settings)
                return initial
            }
            return try {
                val json = file.readText(Charsets.UTF_8)
                var data = JsonCodec.decodeAppData(json)
                val cleanItems = data.items.filter { it.url.isNotBlank() }.map { item ->
                    val promoUpper = item.promoCode.trim().uppercase()
                    val cleanPromo = if (ScannerParsing.isClearlyInvalidPromoCode(promoUpper)) "-" else item.promoCode
                    val cleanDeposit = ScannerParsing.usdAmount(item.minimumDeposit)
                    item.copy(promoCode = cleanPromo, minimumDeposit = cleanDeposit)
                }
                val cleanQuizzes = data.quizzes.filter { it.url.isNotBlank() }
                data = tagWithUser(data.copy(items = cleanItems, quizzes = cleanQuizzes), userId)
                val (repaired, wasRepaired) = GiveawayInfo.repairEntryCodes(data)
                val pruned = pruneOldHistory(repaired, settings.historyLimit)
                if (wasRepaired || pruned.items.size != data.items.size) {
                    saveForUser(userId, pruned, settings)
                }
                pruned
            } catch (e: Exception) {
                ActivityLog.write("WARN", "Failed reading data.json for $userId, backing up: ${e.message}")
                val corruptCopy = File(userDir(userId), "data.json.corrupt-${System.currentTimeMillis()}")
                runCatching { file.copyTo(corruptCopy, overwrite = true) }
                val fallback = tagWithUser(defaultData(), userId)
                saveForUser(userId, fallback, settings)
                fallback
            }
        }
    }

    fun save(data: AppData, settings: AppSettings = loadSettings()): AppData =
        saveForUser(activeProfile().userId, data, settings)

    fun saveForUser(userId: String, data: AppData, settings: AppSettings = loadSettings()): AppData {
        val tagged = tagWithUser(data, userId)
        val pruned = pruneOldHistory(tagged, settings.historyLimit)
        synchronized(fileLock) {
            val dir = userDir(userId)
            val file = dataFileFor(userId)
            val json = JsonCodec.encodeAppData(pruned, includeSyncExtras = true)
            val tmp = File(dir, "data.json.tmp")
            val bak = File(dir, "data.json.bak")
            tmp.writeText(json, Charsets.UTF_8)
            if (file.exists()) {
                runCatching { file.copyTo(bak, overwrite = true) }
            }
            if (!tmp.renameTo(file)) {
                file.writeText(json, Charsets.UTF_8)
                tmp.delete()
            }
        }
        return pruned
    }

    fun exportJson(data: AppData): String =
        JsonCodec.encodeAppData(tagWithUser(data, activeProfile().userId), includeSyncExtras = true)

    fun loadSettings(): AppSettings {
        synchronized(fileLock) {
            if (!settingsFile.exists()) return AppSettings().normalized()
            return try {
                JsonCodec.decodeSettings(settingsFile.readText(Charsets.UTF_8))
            } catch (e: Exception) {
                ActivityLog.write("WARN", "Reading settings.json failed (defaults used): ${e.message}")
                AppSettings().normalized()
            }
        }
    }

    fun saveSettings(settings: AppSettings): AppSettings {
        val norm = settings.normalized()
        synchronized(fileLock) {
            dataDir.mkdirs()
            val tmp = File(dataDir, "settings.json.tmp")
            val json = JsonCodec.encodeSettings(norm)
            tmp.writeText(json, Charsets.UTF_8)
            if (!tmp.renameTo(settingsFile)) {
                settingsFile.writeText(json, Charsets.UTF_8)
                tmp.delete()
            }
        }
        return norm
    }

    fun loadSyncMeta(): SyncMeta = loadSyncMetaForUser(activeProfile().userId)

    fun loadSyncMetaForUser(userId: String): SyncMeta {
        synchronized(fileLock) {
            val profiles = loadProfilesState()
            val file = syncMetaFileFor(userId)
            if (!file.exists()) {
                val initial = SyncMeta(
                    deviceId = profiles.deviceId,
                    pairToken = newShortId("TK", 12).replace("-", "")
                )
                saveSyncMetaForUser(userId, initial)
                return initial
            }
            return try {
                val loaded = JsonCodec.decodeSyncMeta(file.readText(Charsets.UTF_8))
                val fixed = loaded.copy(
                    deviceId = loaded.deviceId.ifBlank { profiles.deviceId },
                    pairToken = loaded.pairToken.ifBlank { newShortId("TK", 12).replace("-", "") }
                )
                if (fixed != loaded) saveSyncMetaForUser(userId, fixed)
                fixed
            } catch (_: Exception) {
                val fallback = SyncMeta(
                    deviceId = profiles.deviceId,
                    pairToken = newShortId("TK", 12).replace("-", "")
                )
                saveSyncMetaForUser(userId, fallback)
                fallback
            }
        }
    }

    fun saveSyncMeta(meta: SyncMeta): SyncMeta = saveSyncMetaForUser(activeProfile().userId, meta)

    fun saveSyncMetaForUser(userId: String, meta: SyncMeta): SyncMeta {
        synchronized(fileLock) {
            val dir = userDir(userId)
            val file = syncMetaFileFor(userId)
            val tmp = File(dir, "sync_meta.json.tmp")
            val json = JsonCodec.encodeSyncMeta(meta)
            tmp.writeText(json, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(json, Charsets.UTF_8)
                tmp.delete()
            }
        }
        return meta
    }

    fun recordJoinedEdit(key: String, joined: Boolean, updatedAt: String = DateUtils.nowUtcIso()): SyncMeta {
        val current = loadSyncMeta()
        val updatedEdits = current.joinedEdits.toMutableMap()
        updatedEdits[key] = JoinedEditRecord(joined = joined, updatedAt = updatedAt)
        return saveSyncMeta(current.copy(joinedEdits = updatedEdits))
    }

    companion object {
        fun tagWithUser(data: AppData, userId: String): AppData {
            val taggedItems = data.items.map { item ->
                val key = GiveawayInfo.giveawayKey(item.url)
                item.copy(
                    id = "$userId::$key",
                    userId = userId
                )
            }
            val taggedQuizzes = data.quizzes.map { quiz ->
                val key = GiveawayInfo.giveawayKey(quiz.url)
                quiz.copy(
                    id = "$userId::quiz::$key",
                    userId = userId
                )
            }
            return data.copy(items = taggedItems, quizzes = taggedQuizzes)
        }

        fun pruneOldHistory(data: AppData, historyLimit: Int): AppData {
            val ended = data.items.filter {
                !it.joined && it.status.equals("ended", ignoreCase = true)
            }
            val keep = HashSet<String>()
            for (latest in GiveawayInfo.latestPerCreator(ended)) {
                keep.add(GiveawayInfo.giveawayKey(latest.url))
            }
            val slots = maxOf(0, historyLimit - keep.size)
            ended.filter { !keep.contains(GiveawayInfo.giveawayKey(it.url)) }
                .sortedWith(
                    compareByDescending<GiveawayItem> { GiveawayInfo.recency(it) }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.url }
                )
                .take(slots)
                .forEach { keep.add(GiveawayInfo.giveawayKey(it.url)) }

            val endedSet = ended.map { GiveawayInfo.giveawayKey(it.url) }.toHashSet()
            val filtered = data.items.filter { item ->
                val k = GiveawayInfo.giveawayKey(item.url)
                !(endedSet.contains(k) && !keep.contains(k))
            }
            return data.copy(items = filtered)
        }

        fun defaultData(): AppData {
            val seeds = listOf(
                seed("Jon Sandman", "https://jonsandman.club/010926/"),
                seed("McNasty", "https://mcnasty.club/010826/"),
                seed("Blarg", "https://blarg.club/010826/"),
                seed("ErycTriceps", "https://eryctriceps.club/010826/"),
                seed("Joaco", "https://joaco.club/010826/")
            )
            return AppData(items = seeds)
        }

        private fun seed(creator: String, url: String) = GiveawayItem(
            creator = creator,
            url = url,
            status = "unknown",
            ticket = "-",
            promoCode = "-",
            minimumDeposit = "-",
            prizePool = "-",
            deadline = "-",
            source = "seed"
        )
    }
}
