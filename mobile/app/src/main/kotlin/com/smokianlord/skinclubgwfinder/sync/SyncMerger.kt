package com.smokianlord.skinclubgwfinder.sync

import com.smokianlord.skinclubgwfinder.model.AppData
import com.smokianlord.skinclubgwfinder.model.GiveawayItem
import com.smokianlord.skinclubgwfinder.model.JoinedEditRecord
import com.smokianlord.skinclubgwfinder.scanner.GiveawayInfo
import com.smokianlord.skinclubgwfinder.scanner.WinCheck
import com.smokianlord.skinclubgwfinder.util.DateUtils
import java.time.Instant

data class MergeStats(
    val mergedData: AppData,
    val addedFromRemote: Int,
    val updatedCount: Int
)

object SyncMerger {
    fun merge(
        local: AppData,
        remote: AppData,
        localEdits: Map<String, JoinedEditRecord> = emptyMap(),
        remoteEdits: Map<String, JoinedEditRecord> = emptyMap()
    ): MergeStats {
        val localByKey = LinkedHashMap<String, GiveawayItem>()
        for (item in local.items) {
            val k = GiveawayInfo.giveawayKey(item.url)
            if (k.isNotEmpty()) localByKey[k] = GiveawayInfo.repairEmptyRead(item)
        }
        val remoteByKey = LinkedHashMap<String, GiveawayItem>()
        for (item in remote.items) {
            val k = GiveawayInfo.giveawayKey(item.url)
            if (k.isNotEmpty()) remoteByKey[k] = GiveawayInfo.repairEmptyRead(item)
        }

        val allKeys = LinkedHashSet<String>().apply {
            addAll(localByKey.keys)
            addAll(remoteByKey.keys)
        }

        var addedFromRemote = 0
        var updatedCount = 0
        val mergedItems = ArrayList<GiveawayItem>(allKeys.size)

        for (key in allKeys) {
            val l = localByKey[key]
            val r = remoteByKey[key]
            when {
                l == null && r != null -> {
                    mergedItems.add(r)
                    addedFromRemote++
                }
                l != null && r == null -> {
                    mergedItems.add(l)
                }
                l != null && r != null -> {
                    val combined = mergePair(key, l, r, localEdits[key], remoteEdits[key])
                    if (combined != l) updatedCount++
                    mergedItems.add(combined)
                }
            }
        }

        val mergedQuizzes = mergeQuizzes(local, remote)
        val lastScan = newerIso(local.lastScan, remote.lastScan)
        val lastDeepScan = newerIso(local.lastDeepScan, remote.lastDeepScan)

        return MergeStats(
            mergedData = AppData(
                items = mergedItems,
                quizzes = mergedQuizzes,
                lastScan = lastScan,
                lastDeepScan = lastDeepScan,
                // The once-a-day web search counts for both devices: sync brings over what it found.
                lastWebSearch = newerIso(local.lastWebSearch, remote.lastWebSearch),
                // Sites already searched for old giveaways: done on either device means done; never dropped.
                archivedHosts = (local.archivedHosts + remote.archivedHosts).distinctBy { it.lowercase(java.util.Locale.ROOT) }
            ),
            addedFromRemote = addedFromRemote,
            updatedCount = updatedCount
        )
    }

    /**
     * Which side has the newer page read. Only a real read counts (readAt): lastChecked also moves when a
     * check fails or cannot read the numbers, and then old numbers looked newer than fresh ones and
     * overwrote them. Items without readAt come from versions before 2.5.1. Same rule on the desktop.
     */
    internal fun preferRemote(l: GiveawayItem, r: GiveawayItem): Boolean {
        val lRead = DateUtils.parseInstantUtc(l.readAt)
        val rRead = DateUtils.parseInstantUtc(r.readAt)
        if ((lRead != null) != (rRead != null)) return rRead != null
        if (lRead != null && rRead != null && lRead != rRead) return rRead.isAfter(lRead)
        val lTime = DateUtils.parseInstantUtc(l.lastChecked) ?: Instant.MIN
        val rTime = DateUtils.parseInstantUtc(r.lastChecked) ?: Instant.MIN
        return rTime.isAfter(lTime) || (rTime == lTime && !r.status.equals("unknown", ignoreCase = true) && l.status.equals("unknown", ignoreCase = true))
    }

    private fun mergePair(
        key: String,
        l: GiveawayItem,
        r: GiveawayItem,
        lEdit: JoinedEditRecord?,
        rEdit: JoinedEditRecord?
    ): GiveawayItem {
        val preferRemote = preferRemote(l, r)

        val primary = if (preferRemote) r else l
        val secondary = if (preferRemote) l else r

        val promo = when {
            GiveawayInfo.isEntryCodeFor(primary.promoCode, primary.url) -> primary.promoCode
            GiveawayInfo.isEntryCodeFor(secondary.promoCode, secondary.url) -> secondary.promoCode
            else -> "-"
        }
        val minDep = if (GiveawayInfo.hasValue(primary.minimumDeposit)) primary.minimumDeposit else secondary.minimumDeposit
        val prize = if (GiveawayInfo.hasValue(primary.prizePool)) primary.prizePool else secondary.prizePool
        // A running giveaway that was read and has no ticket count really has none: an older count from
        // the other side must not come back.
        val noTickets = DateUtils.parseInstantUtc(primary.readAt) != null && primary.status.equals("active", ignoreCase = true)
        val ticket = if (GiveawayInfo.hasValue(primary.ticket) || noTickets) primary.ticket else secondary.ticket
        val deadline = if (GiveawayInfo.hasValue(primary.deadline)) primary.deadline else secondary.deadline
        val renderedAt = newerIso(primary.renderedAt, secondary.renderedAt)
        val historySince = primary.historySince ?: secondary.historySince

        val (joined, joinedAt, joinedUpdatedAt) = resolveJoined(l, r, lEdit, rEdit)

        // The newer check normally wins, but with the same rules as a scan: a check that could not
        // classify the page ("unknown") never hides a known status, and an ended giveaway is only
        // reopened by a real future deadline. The desktop's merge applies the same rules.
        var status = primary.status
        var finalDeadline = deadline
        var finalHistorySince = historySince
        val otherStatus = secondary.status.lowercase()
        val otherKnown = otherStatus == "active" || otherStatus == "ended"
        if ((status.equals("unknown", ignoreCase = true) && otherKnown) ||
            (status.equals("active", ignoreCase = true) && otherStatus == "ended" && !hasFutureDeadline(finalDeadline))
        ) {
            status = secondary.status
            if (GiveawayInfo.hasValue(secondary.deadline)) finalDeadline = secondary.deadline
            finalHistorySince = secondary.historySince ?: finalHistorySince
        }
        val win = pickWin(primary, secondary)
        val otherWin = if (win === primary) secondary else primary
        // The devices may be set to different Steam profiles: the prize that is not shown is kept aside.
        val otherProfile = WinCheck.profileOf(otherWin.winIdentity)
        val twoProfiles = otherProfile.isNotEmpty() && win.winIdentity != null && otherProfile != WinCheck.profileOf(win.winIdentity)
        val profileWins = WinCheck.joinProfileWins(primary.profileWins, secondary.profileWins)

        return primary.copy(
            creator = primary.creator.ifBlank { secondary.creator },
            status = status,
            ticket = ticket,
            participants = primary.participants ?: secondary.participants,
            promoCode = promo,
            minimumDeposit = minDep,
            prizePool = prize,
            deadline = finalDeadline,
            renderedAt = renderedAt,
            historySince = finalHistorySince,
            joined = joined,
            joinedAt = joinedAt,
            joinedUpdatedAt = joinedUpdatedAt,
            // The other device may have saved the same prize with its skin condition.
            wonPrize = win.wonPrize?.let { w -> if (twoProfiles) w else WinCheck.keepPrizeDetail(otherWin.wonPrize, w) },
            resultsCheckedAt = win.resultsCheckedAt,
            winIdentity = win.winIdentity,
            profileWins = if (twoProfiles) WinCheck.withProfileWin(profileWins, otherProfile, otherWin.wonPrize) else profileWins
        )
    }

    private fun hasFutureDeadline(deadline: String?): Boolean =
        DateUtils.parseLocalDate(deadline)?.let { !it.isBefore(java.time.LocalDate.now()) } ?: false

    // Win results: the side that read the winners list most recently wins; on a tie, the one with a prize.
    private fun pickWin(a: GiveawayItem, b: GiveawayItem): GiveawayItem {
        val ta = DateUtils.parseInstantUtc(a.resultsCheckedAt)
        val tb = DateUtils.parseInstantUtc(b.resultsCheckedAt)
        val bHasWin = !b.wonPrize.isNullOrEmpty()
        val takeB = when {
            tb != null && (ta == null || tb.isAfter(ta)) -> true
            tb != null && tb == ta && bHasWin && a.wonPrize.isNullOrEmpty() -> true
            ta == null && tb == null && bHasWin -> true
            else -> false
        }
        return if (takeB) b else a
    }

    private fun resolveJoined(
        l: GiveawayItem,
        r: GiveawayItem,
        lEdit: JoinedEditRecord?,
        rEdit: JoinedEditRecord?
    ): Triple<Boolean, String?, String?> {
        val lTime = DateUtils.parseInstantUtc(lEdit?.updatedAt ?: l.joinedUpdatedAt ?: l.joinedAt)
        val rTime = DateUtils.parseInstantUtc(rEdit?.updatedAt ?: r.joinedUpdatedAt ?: r.joinedAt)
        val lState = lEdit?.joined ?: l.joined
        val rState = rEdit?.joined ?: r.joined

        return when {
            lTime != null && rTime != null -> {
                if (rTime.isAfter(lTime)) {
                    Triple(rState, if (rState) r.joinedAt ?: rEdit?.updatedAt else null, rEdit?.updatedAt ?: r.joinedUpdatedAt ?: r.joinedAt)
                } else if (lTime.isAfter(rTime)) {
                    Triple(lState, if (lState) l.joinedAt ?: lEdit?.updatedAt else null, lEdit?.updatedAt ?: l.joinedUpdatedAt ?: l.joinedAt)
                } else {
                    val j = lState || rState
                    Triple(j, if (j) (r.joinedAt ?: l.joinedAt) else null, r.joinedUpdatedAt ?: l.joinedUpdatedAt)
                }
            }
            rTime != null -> Triple(rState, if (rState) r.joinedAt ?: rEdit?.updatedAt else null, rEdit?.updatedAt ?: r.joinedUpdatedAt ?: r.joinedAt)
            lTime != null -> Triple(lState, if (lState) l.joinedAt ?: lEdit?.updatedAt else null, lEdit?.updatedAt ?: l.joinedUpdatedAt ?: l.joinedAt)
            else -> {
                val j = l.joined || r.joined
                Triple(j, if (j) (r.joinedAt ?: l.joinedAt) else null, null)
            }
        }
    }

    private fun mergeQuizzes(local: AppData, remote: AppData): List<GiveawayItem> {
        if (remote.quizzes.isEmpty()) return local.quizzes
        if (local.quizzes.isEmpty()) return remote.quizzes
        val lScan = DateUtils.parseInstantUtc(local.lastScan) ?: Instant.MIN
        val rScan = DateUtils.parseInstantUtc(remote.lastScan) ?: Instant.MIN
        val base = if (!rScan.isBefore(lScan)) remote.quizzes else local.quizzes
        val otherMap = (if (!rScan.isBefore(lScan)) local.quizzes else remote.quizzes)
            .associateBy { it.url.lowercase() }
        return base.map { q ->
            val o = otherMap[q.url.lowercase()] ?: return@map q
            q.copy(
                prizePool = if (GiveawayInfo.hasValue(q.prizePool)) q.prizePool else o.prizePool,
                endsAt = q.endsAt ?: o.endsAt
            )
        }
    }

    private fun newerIso(a: String?, b: String?): String? {
        val ia = DateUtils.parseInstantUtc(a)
        val ib = DateUtils.parseInstantUtc(b)
        return when {
            ia != null && ib != null -> if (ia.isAfter(ib)) a else b
            ia != null -> a
            ib != null -> b
            else -> a ?: b
        }
    }
}
