package com.smokianlord.skinclubgwfinder.data

import com.smokianlord.skinclubgwfinder.model.AppData
import com.smokianlord.skinclubgwfinder.model.AppSettings
import com.smokianlord.skinclubgwfinder.model.GiveawayItem
import com.smokianlord.skinclubgwfinder.model.JoinedEditRecord
import com.smokianlord.skinclubgwfinder.model.ProfilesState
import com.smokianlord.skinclubgwfinder.model.SyncMeta
import com.smokianlord.skinclubgwfinder.model.UserProfile

object SimpleJson {
    private class Parser(private val src: String) {
        private var pos = 0

        fun parseValue(): Any? {
            skipWs()
            if (pos >= src.length) throw IllegalArgumentException("Unexpected end of JSON")
            return when (val ch = src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected char '$ch' at $pos")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            pos++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWs()
                if (pos >= src.length || src[pos] != '"') {
                    throw IllegalArgumentException("Expected string key at $pos")
                }
                val key = parseString()
                skipWs()
                if (pos >= src.length || src[pos] != ':') {
                    throw IllegalArgumentException("Expected ':' at $pos")
                }
                pos++
                val value = parseValue()
                map[key] = value
                skipWs()
                if (pos >= src.length) throw IllegalArgumentException("Unterminated object")
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> { pos++; return map }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            pos++ // '['
            val list = ArrayList<Any?>()
            skipWs()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWs()
                if (pos >= src.length) throw IllegalArgumentException("Unterminated array")
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> { pos++; return list }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at $pos")
                }
            }
        }

        private fun parseString(): String {
            pos++ // opening '"'
            val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) throw IllegalArgumentException("Unterminated escape")
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) throw IllegalArgumentException("Invalid unicode escape")
                                val hex = src.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (src[pos] == '-') pos++
            while (pos < src.length && src[pos] in '0'..'9') pos++
            var isFloat = false
            if (pos < src.length && src[pos] == '.') {
                isFloat = true
                pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val raw = src.substring(start, pos)
            return if (isFloat) raw.toDouble() else raw.toLongOrNull() ?: raw.toDouble()
        }

        private fun expect(literal: String) {
            if (!src.startsWith(literal, pos)) {
                throw IllegalArgumentException("Expected '$literal' at $pos")
            }
            pos += literal.length
        }

        fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }
    }

    fun parseObject(json: String): Map<String, Any?> {
        val cleaned = json.removePrefix("\uFEFF")
        val p = Parser(cleaned)
        val root = p.parseValue()
        @Suppress("UNCHECKED_CAST")
        return root as? Map<String, Any?> ?: throw IllegalArgumentException("Root JSON is not an object")
    }

    fun stringify(value: Any?): String {
        val sb = StringBuilder()
        writeValue(sb, value)
        return sb.toString()
    }

    private fun writeValue(sb: StringBuilder, value: Any?) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (value) "true" else "false")
            is Number -> sb.append(value.toString())
            is String -> writeString(sb, value)
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) sb.append(',')
                    first = false
                    writeString(sb, k?.toString() ?: "")
                    sb.append(':')
                    writeValue(sb, v)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (item in value) {
                    if (!first) sb.append(',')
                    first = false
                    writeValue(sb, item)
                }
                sb.append(']')
            }
            else -> writeString(sb, value.toString())
        }
    }

    private fun writeString(sb: StringBuilder, s: String) {
        sb.append('"')
        for (ch in s) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }
}

object JsonCodec {
    private fun Map<String, Any?>.str(key: String): String? =
        (this[key] as? String)

    private fun Map<String, Any?>.strOr(key: String, default: String): String =
        (this[key] as? String) ?: default

    private fun Map<String, Any?>.boolOr(key: String, default: Boolean): Boolean =
        (this[key] as? Boolean) ?: default

    private fun Map<String, Any?>.intOr(key: String, default: Int): Int =
        (this[key] as? Number)?.toInt() ?: default

    fun decodeGiveawayItem(map: Map<String, Any?>): GiveawayItem = GiveawayItem(
        id = map.strOr("Id", ""),
        userId = map.strOr("UserId", ""),
        creator = map.strOr("Creator", ""),
        url = map.strOr("Url", ""),
        status = map.strOr("Status", "unknown"),
        ticket = map.strOr("Ticket", "-"),
        participants = map.str("Participants"),
        promoCode = map.strOr("PromoCode", "-"),
        minimumDeposit = map.strOr("MinimumDeposit", "-"),
        prizePool = map.strOr("PrizePool", "-"),
        deadline = map.strOr("Deadline", "-"),
        lastChecked = map.str("LastChecked"),
        readAt = map.str("ReadAt"),
        source = map.str("Source"),
        error = map.str("Error"),
        joined = map.boolOr("Joined", false),
        joinedAt = map.str("JoinedAt"),
        joinedUpdatedAt = map.str("JoinedUpdatedAt"),
        historySince = map.str("HistorySince"),
        renderedAt = map.str("RenderedAt"),
        endsAt = map.str("EndsAt"),
        wonPrize = map.str("WonPrize"),
        resultsCheckedAt = map.str("ResultsCheckedAt"),
        winIdentity = map.str("WinIdentity"),
        profileWins = map.str("ProfileWins")
    )

    fun encodeGiveawayItem(item: GiveawayItem, includeSyncExtras: Boolean = true): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        if (includeSyncExtras && item.id.isNotBlank()) m["Id"] = item.id
        if (includeSyncExtras && item.userId.isNotBlank()) m["UserId"] = item.userId
        m["Creator"] = item.creator
        m["Url"] = item.url
        m["Status"] = item.status
        m["Ticket"] = item.ticket
        m["Participants"] = item.participants
        m["PromoCode"] = item.promoCode
        m["MinimumDeposit"] = item.minimumDeposit
        m["PrizePool"] = item.prizePool
        m["Deadline"] = item.deadline
        m["LastChecked"] = item.lastChecked
        m["ReadAt"] = item.readAt
        m["Source"] = item.source
        m["Error"] = item.error
        m["Joined"] = item.joined
        m["JoinedAt"] = item.joinedAt
        if (includeSyncExtras && item.joinedUpdatedAt != null) {
            m["JoinedUpdatedAt"] = item.joinedUpdatedAt
        }
        m["HistorySince"] = item.historySince
        m["RenderedAt"] = item.renderedAt
        m["EndsAt"] = item.endsAt
        m["WonPrize"] = item.wonPrize
        m["ResultsCheckedAt"] = item.resultsCheckedAt
        m["WinIdentity"] = item.winIdentity
        m["ProfileWins"] = item.profileWins
        return m
    }

    fun decodeAppData(json: String): AppData {
        val root = SimpleJson.parseObject(json)
        @Suppress("UNCHECKED_CAST")
        val rawItems = (root["Items"] as? List<Any?>).orEmpty()
            .mapNotNull { it as? Map<String, Any?> }
            .map(::decodeGiveawayItem)
        @Suppress("UNCHECKED_CAST")
        val rawQuizzes = (root["Quizzes"] as? List<Any?>).orEmpty()
            .mapNotNull { it as? Map<String, Any?> }
            .map(::decodeGiveawayItem)
        return AppData(
            items = rawItems,
            quizzes = rawQuizzes,
            lastScan = root.str("LastScan"),
            lastDeepScan = root.str("LastDeepScan"),
            lastWebSearch = root.str("LastWebSearch"),
            archivedHosts = (root["ArchivedHosts"] as? List<Any?>).orEmpty().mapNotNull { (it as? String)?.trim()?.ifEmpty { null } }
        )
    }

    fun encodeAppData(data: AppData, includeSyncExtras: Boolean = true): String {
        val root = LinkedHashMap<String, Any?>()
        root["Items"] = data.items.map { encodeGiveawayItem(it, includeSyncExtras) }
        root["Quizzes"] = data.quizzes.map { encodeGiveawayItem(it, includeSyncExtras) }
        root["LastScan"] = data.lastScan
        root["LastDeepScan"] = data.lastDeepScan
        root["LastWebSearch"] = data.lastWebSearch
        root["ArchivedHosts"] = data.archivedHosts
        return SimpleJson.stringify(root)
    }

    fun decodeSettings(json: String): AppSettings {
        val root = SimpleJson.parseObject(json)
        val defaults = AppSettings()
        return AppSettings(
            dailyRefresh = root.strOr("DailyRefresh", defaults.dailyRefresh),
            autoDeepSearchMinutes = root.intOr("AutoDeepSearchMinutes", defaults.autoDeepSearchMinutes),
            historyLimit = root.intOr("HistoryLimit", defaults.historyLimit),
            notifications = root.boolOr("Notifications", defaults.notifications),
            historyLatestOnly = root.boolOr("HistoryLatestOnly", defaults.historyLatestOnly),
            httpTimeoutSeconds = root.intOr("HttpTimeoutSeconds", defaults.httpTimeoutSeconds),
            renderTimeoutSeconds = root.intOr("RenderTimeoutSeconds", defaults.renderTimeoutSeconds),
            metadataRetryHours = root.intOr("MetadataRetryHours", defaults.metadataRetryHours),
            probeConcurrency = root.intOr("ProbeConcurrency", defaults.probeConcurrency),
            perHostConcurrency = root.intOr("PerHostConcurrency", defaults.perHostConcurrency),
            deadlineRecheckMinutes = root.intOr("DeadlineRecheckMinutes", defaults.deadlineRecheckMinutes),
            syncPort = root.intOr("SyncPort", defaults.syncPort),
            customSyncUrl = root.strOr("CustomSyncUrl", defaults.customSyncUrl),
            wirelessSyncEnabled = root.boolOr("WirelessSyncEnabled", defaults.wirelessSyncEnabled),
            steamIdentity = root.strOr("SteamIdentity", defaults.steamIdentity),
            backgroundChecks = root.boolOr("BackgroundChecks", defaults.backgroundChecks)
        ).normalized()
    }

    fun encodeSettings(s: AppSettings): String {
        val n = s.normalized()
        val m = LinkedHashMap<String, Any?>()
        m["DailyRefresh"] = n.dailyRefresh
        m["AutoDeepSearchMinutes"] = n.autoDeepSearchMinutes
        m["HistoryLimit"] = n.historyLimit
        m["Notifications"] = n.notifications
        m["HistoryLatestOnly"] = n.historyLatestOnly
        m["HttpTimeoutSeconds"] = n.httpTimeoutSeconds
        m["RenderTimeoutSeconds"] = n.renderTimeoutSeconds
        m["MetadataRetryHours"] = n.metadataRetryHours
        m["ProbeConcurrency"] = n.probeConcurrency
        m["PerHostConcurrency"] = n.perHostConcurrency
        m["DeadlineRecheckMinutes"] = n.deadlineRecheckMinutes
        m["SyncPort"] = n.syncPort
        m["CustomSyncUrl"] = n.customSyncUrl
        m["WirelessSyncEnabled"] = n.wirelessSyncEnabled
        m["SteamIdentity"] = n.steamIdentity
        m["BackgroundChecks"] = n.backgroundChecks
        return SimpleJson.stringify(m)
    }

    fun decodeSyncMeta(json: String): SyncMeta {
        val root = SimpleJson.parseObject(json)
        @Suppress("UNCHECKED_CAST")
        val rawEdits = (root["JoinedEdits"] as? Map<String, Any?>).orEmpty()
        val edits = LinkedHashMap<String, JoinedEditRecord>()
        for ((k, v) in rawEdits) {
            @Suppress("UNCHECKED_CAST")
            val obj = v as? Map<String, Any?> ?: continue
            val updatedAt = obj.str("UpdatedAt") ?: continue
            edits[k] = JoinedEditRecord(
                joined = obj.boolOr("Joined", false),
                updatedAt = updatedAt
            )
        }
        return SyncMeta(
            deviceId = root.strOr("DeviceId", ""),
            lastSyncAt = root.str("LastSyncAt"),
            lastSyncStatus = root.strOr("LastSyncStatus", "Not synced yet"),
            lastSyncDetails = root.strOr("LastSyncDetails", ""),
            pairToken = root.strOr("PairToken", ""),
            lastPairedQrJson = root.strOr("LastPairedQrJson", ""),
            joinedEdits = edits
        )
    }

    fun encodeSyncMeta(meta: SyncMeta): String {
        val m = LinkedHashMap<String, Any?>()
        m["DeviceId"] = meta.deviceId
        m["LastSyncAt"] = meta.lastSyncAt
        m["LastSyncStatus"] = meta.lastSyncStatus
        m["LastSyncDetails"] = meta.lastSyncDetails
        m["PairToken"] = meta.pairToken
        m["LastPairedQrJson"] = meta.lastPairedQrJson
        val edits = LinkedHashMap<String, Any?>()
        for ((k, v) in meta.joinedEdits) {
            val em = LinkedHashMap<String, Any?>()
            em["Joined"] = v.joined
            em["UpdatedAt"] = v.updatedAt
            edits[k] = em
        }
        m["JoinedEdits"] = edits
        return SimpleJson.stringify(m)
    }

    fun decodeProfilesState(json: String): ProfilesState {
        val root = SimpleJson.parseObject(json)
        @Suppress("UNCHECKED_CAST")
        val rawProfiles = (root["Profiles"] as? List<Any?>).orEmpty().mapNotNull { it as? Map<String, Any?> }.map {
            UserProfile(
                userId = it.strOr("UserId", ""),
                displayName = it.strOr("DisplayName", "User"),
                createdAt = it.strOr("CreatedAt", "")
            )
        }.filter { it.userId.isNotBlank() }
        return ProfilesState(
            activeUserId = root.strOr("ActiveUserId", ""),
            deviceId = root.strOr("DeviceId", ""),
            profiles = rawProfiles
        )
    }

    fun encodeProfilesState(state: ProfilesState): String {
        val m = LinkedHashMap<String, Any?>()
        m["ActiveUserId"] = state.activeUserId
        m["DeviceId"] = state.deviceId
        m["Profiles"] = state.profiles.map {
            linkedMapOf<String, Any?>(
                "UserId" to it.userId,
                "DisplayName" to it.displayName,
                "CreatedAt" to it.createdAt
            )
        }
        return SimpleJson.stringify(m)
    }

    fun encodeSyncRequest(
        deviceId: String,
        data: AppData,
        joinedEdits: Map<String, JoinedEditRecord>,
        userId: String = "",
        userName: String = "",
        token: String = ""
    ): String {
        val root = LinkedHashMap<String, Any?>()
        root["DeviceId"] = deviceId
        if (userId.isNotBlank()) root["UserId"] = userId
        if (userName.isNotBlank()) root["UserName"] = userName
        if (token.isNotBlank()) root["Token"] = token
        root["AppData"] = SimpleJson.parseObject(encodeAppData(data, includeSyncExtras = true))
        val edits = LinkedHashMap<String, Any?>()
        for ((k, v) in joinedEdits) {
            val em = LinkedHashMap<String, Any?>()
            em["Joined"] = v.joined
            em["UpdatedAt"] = v.updatedAt
            edits[k] = em
        }
        root["JoinedEdits"] = edits
        return SimpleJson.stringify(root)
    }
}
