package com.smokianlord.skinclubgwfinder.sync

import com.smokianlord.skinclubgwfinder.model.AppData
import com.smokianlord.skinclubgwfinder.model.GiveawayItem
import com.smokianlord.skinclubgwfinder.model.JoinedEditRecord
import com.smokianlord.skinclubgwfinder.scanner.GiveawayInfo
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
            if (k.isNotEmpty()) localByKey[k] = item
        }
        val remoteByKey = LinkedHashMap<String, GiveawayItem>()
        for (item in remote.items) {
            val k = GiveawayInfo.giveawayKey(item.url)
            if (k.isNotEmpty()) remoteByKey[k] = item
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
                lastDeepScan = lastDeepScan
            ),
            addedFromRemote = addedFromRemote,
            updatedCount = updatedCount
        )
    }

    private fun mergePair(
        key: String,
        l: GiveawayItem,
        r: GiveawayItem,
        lEdit: JoinedEditRecord?,
        rEdit: JoinedEditRecord?
    ): GiveawayItem {
        val lTime = DateUtils.parseInstantUtc(l.lastChecked) ?: Instant.MIN
        val rTime = DateUtils.parseInstantUtc(r.lastChecked) ?: Instant.MIN
        val preferRemote = rTime.isAfter(lTime) || (rTime == lTime && !r.status.equals("unknown", ignoreCase = true) && l.status.equals("unknown", ignoreCase = true))

        val primary = if (preferRemote) r else l
        val secondary = if (preferRemote) l else r

        val promo = when {
            GiveawayInfo.isEntryCodeFor(primary.promoCode, primary.url) -> primary.promoCode
            GiveawayInfo.isEntryCodeFor(secondary.promoCode, secondary.url) -> secondary.promoCode
            else -> "-"
        }
        val minDep = if (GiveawayInfo.hasValue(primary.minimumDeposit)) primary.minimumDeposit else secondary.minimumDeposit
        val prize = if (GiveawayInfo.hasValue(primary.prizePool)) primary.prizePool else secondary.prizePool
        val ticket = if (GiveawayInfo.hasValue(primary.ticket)) primary.ticket else secondary.ticket
        val deadline = if (GiveawayInfo.hasValue(primary.deadline)) primary.deadline else secondary.deadline
        val renderedAt = newerIso(primary.renderedAt, secondary.renderedAt)
        val historySince = primary.historySince ?: secondary.historySince

        val (joined, joinedAt, joinedUpdatedAt) = resolveJoined(l, r, lEdit, rEdit)

        return primary.copy(
            creator = primary.creator.ifBlank { secondary.creator },
            ticket = ticket,
            promoCode = promo,
            minimumDeposit = minDep,
            prizePool = prize,
            deadline = deadline,
            renderedAt = renderedAt,
            historySince = historySince,
            joined = joined,
            joinedAt = joinedAt,
            joinedUpdatedAt = joinedUpdatedAt
        )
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
