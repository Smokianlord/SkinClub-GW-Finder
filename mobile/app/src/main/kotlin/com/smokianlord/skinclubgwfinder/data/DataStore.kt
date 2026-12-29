package com.smokianlord.skinclubgwfinder.data

import android.content.Context
import com.smokianlord.skinclubgwfinder.model.AppData
import com.smokianlord.skinclubgwfinder.model.AppSettings
import com.smokianlord.skinclubgwfinder.model.GiveawayItem
import com.smokianlord.skinclubgwfinder.model.ProfilesState
import com.smokianlord.skinclubgwfinder.model.SyncMeta
import com.smokianlord.skinclubgwfinder.model.UserProfile
import com.smokianlord.skinclubgwfinder.scanner.GiveawayInfo
import com.smokianlord.skinclubgwfinder.scanner.ScannerParsing
import com.smokianlord.skinclubgwfinder.sync.SyncMerger
import com.smokianlord.skinclubgwfinder.util.DateUtils
import java.io.File
import java.security.SecureRandom
import java.time.Instant
import java.util.UUID

class DataStore internal constructor(filesDir: File) {
    constructor(context: Context) : this(context.filesDir)

    private val dataDir = File(filesDir, "skinclub_data").apply { mkdirs() }
    private val usersDir = File(dataDir, "users").apply { mkdirs() }
    private val profilesFile = File(dataDir, "profiles.json")
    private val settingsFile = File(dataDir, "settings.json")
    private val legacyDataFile = File(dataDir, "data.json")
    private val legacySyncMetaFile = File(dataDir, "sync_meta.json")
    private val fileLock = Any()

    /** Set when a damaged or missing list had to be restored; the app shows it once. */
    @Volatile var restoreNote: String? = null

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
            if (profilesFile.exists() || SafeFile.backupOf(profilesFile).exists()) return
            // Lists are there but the file naming their profiles is gone: never start an empty profile next to them.
            recoverProfiles()?.let { saveProfilesStateLocked(it); return }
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
            val read = SafeFile.read(profilesFile) { json ->
                JsonCodec.decodeProfilesState(json).also { require(it.profiles.isNotEmpty()) { "no profiles in it" } }
            }
            val loaded = read?.value ?: recoverProfiles() ?: newShortId("SCU", 8).let { id ->
                ProfilesState(id, UUID.randomUUID().toString(), listOf(UserProfile(id, "My Profile", DateUtils.nowUtcIso())))
            }
            val activeId = if (loaded.profiles.any { it.userId == loaded.activeUserId }) loaded.activeUserId else loaded.profiles.first().userId
            val normalized = ProfilesState(activeId, loaded.deviceId.ifBlank { UUID.randomUUID().toString() }, loaded.profiles)
            if (read == null || read.fromBackup || normalized != loaded) saveProfilesStateLocked(normalized)
            return normalized
        }
    }

    /** The profiles as the lists saved on this phone show them, when profiles.json and its backup are both lost. */
    private fun recoverProfiles(): ProfilesState? {
        val dirs = usersDir.listFiles { f -> f.isDirectory && (File(f, "data.json").exists() || File(f, "data.json.bak").exists()) }
            .orEmpty().sortedByDescending { File(it, "data.json").lastModified() }
        if (dirs.isEmpty()) return null
        val profiles = dirs.mapIndexed { i, dir -> UserProfile(dir.name, if (i == 0) "My Profile" else "User ${i + 1}", DateUtils.nowUtcIso()) }
        val deviceId = SafeFile.read(File(dirs.first(), "sync_meta.json")) { JsonCodec.decodeSyncMeta(it) }?.value?.deviceId.orEmpty()
        ActivityLog.write("WARN", "The profile list was damaged; ${dirs.size} profile(s) were found again by their saved lists")
        return ProfilesState(profiles.first().userId, deviceId.ifBlank { UUID.randomUUID().toString() }, profiles)
    }

    private fun saveProfilesStateLocked(state: ProfilesState) {
        SafeFile.write(profilesFile, JsonCodec.encodeProfilesState(state))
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
            if (!file.exists() && !SafeFile.backupOf(file).exists()) {
                val initial = tagWithUser(defaultData(), userId)
                saveForUser(userId, initial, settings)
                return initial
            }
            val read = SafeFile.read(file) { JsonCodec.decodeAppData(it) }
            if (read == null || read.fromBackup) {
                // Damaged or missing: keep a copy of the file, then go back to the previous save. It is removed
                // before saving so that it does not take the backup's place.
                if (file.exists()) {
                    SafeFile.keepDamagedCopy(file)
                    file.delete()
                }
                restoreNote = if (read != null) "Your saved list was damaged or missing. It was restored from the backup of ${DateUtils.formatLastChecked(Instant.ofEpochMilli(read.savedAt).toString())}."
                              else "Your saved list could not be read and no backup was found. A copy of the file was kept."
                ActivityLog.write("WARN", "$userId: $restoreNote")
                saveForUser(userId, read?.value ?: defaultData(), settings)
            }
            return try {
                var data = read?.value ?: defaultData()
                var emptyReads = false
                val cleanItems = data.items.filter { it.url.isNotBlank() }.map { item ->
                    val promoUpper = item.promoCode.trim().uppercase()
                    val cleanPromo = if (ScannerParsing.isClearlyInvalidPromoCode(promoUpper)) "-" else item.promoCode
                    val cleanDeposit = ScannerParsing.usdAmount(item.minimumDeposit)
                    val clean = item.copy(promoCode = cleanPromo, minimumDeposit = cleanDeposit)
                    GiveawayInfo.repairEmptyRead(clean).also { if (it != clean) emptyReads = true }
                }
                val cleanQuizzes = data.quizzes.filter { it.url.isNotBlank() }
                data = tagWithUser(data.copy(items = cleanItems, quizzes = cleanQuizzes), userId)
                val (repaired, wasRepaired) = GiveawayInfo.repairEntryCodes(data)
                // Entries damaged by the site's empty pages: keep one copy of the file from before the repair.
                val beforeRepair = File(userDir(userId), "data.json.before-empty-page-repair")
                if (emptyReads && !beforeRepair.exists()) file.copyTo(beforeRepair)
                // History is never trimmed: every giveaway found is kept.
                if (wasRepaired || emptyReads) saveForUser(userId, repaired, settings)
                repaired
            } catch (e: Exception) {
                // Repairing old entries failed: the list itself was read, so show it as it was saved.
                ActivityLog.write("WARN", "Repairing saved entries for $userId failed (the list is kept as it was): ${e.message}")
                tagWithUser(read?.value ?: defaultData(), userId)
            }
        }
    }

    fun save(data: AppData, settings: AppSettings = loadSettings()): AppData =
        saveForUser(activeProfile().userId, data, settings)

    fun saveForUser(userId: String, data: AppData, settings: AppSettings = loadSettings()): AppData {
        val tagged = tagWithUser(data, userId)
        val pruned = tagged
        synchronized(fileLock) {
            SafeFile.write(dataFileFor(userId), JsonCodec.encodeAppData(pruned, includeSyncExtras = true))
        }
        return pruned
    }

    fun exportJson(data: AppData): String =
        JsonCodec.encodeAppData(tagWithUser(data, activeProfile().userId), includeSyncExtras = true)

    fun loadSettings(): AppSettings {
        synchronized(fileLock) {
            return SafeFile.read(settingsFile) { JsonCodec.decodeSettings(it) }?.value ?: AppSettings().normalized()
        }
    }

    fun saveSettings(settings: AppSettings): AppSettings {
        val norm = settings.normalized()
        synchronized(fileLock) {
            SafeFile.write(settingsFile, JsonCodec.encodeSettings(norm))
        }
        return norm
    }

    fun loadSyncMeta(): SyncMeta = loadSyncMetaForUser(activeProfile().userId)

    fun loadSyncMetaForUser(userId: String): SyncMeta {
        synchronized(fileLock) {
            val profiles = loadProfilesState()
            val file = syncMetaFileFor(userId)
            val loaded = SafeFile.read(file) { JsonCodec.decodeSyncMeta(it) }?.value
            val fixed = (loaded ?: SyncMeta()).let {
                it.copy(
                    deviceId = it.deviceId.ifBlank { profiles.deviceId },
                    pairToken = it.pairToken.ifBlank { newShortId("TK", 12).replace("-", "") }
                )
            }
            if (fixed != loaded) saveSyncMetaForUser(userId, fixed)
            return fixed
        }
    }

    fun saveSyncMeta(meta: SyncMeta): SyncMeta = saveSyncMetaForUser(activeProfile().userId, meta)

    fun saveSyncMetaForUser(userId: String, meta: SyncMeta): SyncMeta {
        synchronized(fileLock) {
            SafeFile.write(syncMetaFileFor(userId), JsonCodec.encodeSyncMeta(meta))
        }
        return meta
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
