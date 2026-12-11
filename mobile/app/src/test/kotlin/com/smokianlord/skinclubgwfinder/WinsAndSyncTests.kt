package com.smokianlord.skinclubgwfinder

import com.smokianlord.skinclubgwfinder.data.JsonCodec
import com.smokianlord.skinclubgwfinder.model.AppData
import com.smokianlord.skinclubgwfinder.model.AppSettings
import com.smokianlord.skinclubgwfinder.model.GiveawayItem
import com.smokianlord.skinclubgwfinder.model.Candidate
import com.smokianlord.skinclubgwfinder.scanner.GiveawayInfo
import com.smokianlord.skinclubgwfinder.scanner.ScannerEngine
import com.smokianlord.skinclubgwfinder.scanner.ScannerParsing
import com.smokianlord.skinclubgwfinder.scanner.WinCheck
import com.smokianlord.skinclubgwfinder.sync.SyncMerger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

/** The same behaviour the desktop's RegressionTests check, so both apps agree after a sync. */
class WinsAndSyncTests {

    private val winnersHtml =
        "<table><tr class=\"card-more\"><td><div class=\"nick-name\"><div class=\"nick-name-count\">1</div><div class=\"nick-name-item\">" +
            "<a class=\"nick-name-el with-icons btn-main\" href=\"https://steamcommunity.com/profiles/76561190000000042\" target=\"_blank\">" +
            "<div class=\"nick-name-el__text\">Finding Dori</div></a></div></div></td><td><div class=\"prize-t-area\"><div class=\"prize-t-area-el\">" +
            "<div class=\"prize-t-area-el-main-title\">&#9733; Talon Knife</div><div class=\"prize-t-area-el-sub-title\">Fade</div>" +
            "<div class=\"prize-t-area-el-main-title\">Minimal Wear</div></div></div></td></tr>" +
            "<tr class=\"card-more hidden\"><td><a class=\"nick-name-el\" href=\"https://steamcommunity.com/id/CoolVanity\"><div class=\"nick-name-el__text\">Cool  Guy</div></a></td>" +
            "<td><div class=\"prize-t-area-el-main-title\">AK-47</div><div class=\"prize-t-area-el-sub-title\">Neon Rider</div></td></tr>" +
            "<tr class=\"card-more hidden\"><td><a class=\"nick-name-el\" href=\"https://steamcommunity.com/profiles/76561190000000001\"><div class=\"nick-name-el__text\">Participant</div></a></td><td>5</td></tr></table>"

    @Test
    fun winnersList_isReadAndParticipantsSkipped() {
        val winners = WinCheck.parseWinners(winnersHtml)
        assertEquals(2, winners.size)
        assertEquals("76561190000000042", winners[0].steamId)
        assertEquals("★ Talon Knife | Fade (Minimal Wear)", winners[0].prize)
        assertEquals("CoolVanity", winners[1].vanity)
        assertTrue(WinCheck.parseWinners("<tr><td><a class=\"nick-name-el\" href=\"https://steamcommunity.com/profiles/1\"></a></td><td>5</td></tr>").isEmpty())
    }

    @Test
    fun steamIdentity_matchesProfileIdOrName() {
        val w = WinCheck.parseWinners(winnersHtml)
        assertTrue(WinCheck.isWinFor(w[0], WinCheck.identityKey("https://steamcommunity.com/profiles/76561190000000042/")))
        assertTrue(WinCheck.isWinFor(w[0], WinCheck.identityKey("76561190000000042")))
        assertTrue(WinCheck.isWinFor(w[0], WinCheck.identityKey("  finding   DORI ")))
        assertTrue(WinCheck.isWinFor(w[1], WinCheck.identityKey("steamcommunity.com/id/coolvanity")))
        assertFalse(WinCheck.isWinFor(w[0], WinCheck.identityKey("Finding")))
        assertEquals("", WinCheck.identityKey("   "))
    }

    @Test
    fun arabicCountdownThatSaysTheEnd_isEnded() {
        val p = ScannerParsing.parsePage(
            "<html><body><div>التذاكر المتبقية:</div><div>631 / 1000</div>" +
                "<div>الوقت المتبقي حتى النهاية:</div>" +
                "<div>النهاية</div></body></html>"
        )
        assertEquals("ended", p.status)
        assertEquals("Ended", p.deadline)
    }

    @Test
    fun syncMerge_keepsScanProtectionsAndWins() {
        val url = "https://tck10.club/010926/"
        val local = GiveawayItem(creator = "TCK10", url = url, status = "ended", deadline = "Ended",
            lastChecked = "2026-11-01T00:00:00Z", historySince = "2026-10-05T00:00:00Z",
            wonPrize = "AK-47 | Redline", resultsCheckedAt = "2026-10-06T00:00:00Z", winIdentity = "id:1")
        // The other device checked later, could not see the "ended" word and has no win result.
        val remote = local.copy(status = "active", deadline = "-", lastChecked = "2026-12-01T00:00:00Z",
            historySince = null, wonPrize = null, resultsCheckedAt = null, winIdentity = null)
        val merged = SyncMerger.merge(AppData(items = listOf(local)), AppData(items = listOf(remote))).mergedData.items.single()
        assertEquals("ended", merged.status)
        assertEquals("2026-10-05T00:00:00Z", merged.historySince)
        assertEquals("AK-47 | Redline", merged.wonPrize)

        val unknown = local.copy(status = "unknown", lastChecked = "2026-12-02T00:00:00Z")
        val merged2 = SyncMerger.merge(AppData(items = listOf(unknown)), AppData(items = listOf(local))).mergedData.items.single()
        assertEquals("ended", merged2.status)

        val extended = remote.copy(deadline = "DEC 31, 2099")
        val merged3 = SyncMerger.merge(AppData(items = listOf(local)), AppData(items = listOf(extended))).mergedData.items.single()
        assertEquals("active", merged3.status)

        // Sites already searched for old giveaways survive a sync from a device that has none (joined, never dropped).
        val pcDone = AppData(items = listOf(local), archivedHosts = listOf("mcnasty.club", "joaco.club"))
        val phoneDone = AppData(items = listOf(local), archivedHosts = listOf("Joaco.club", "vitokng.club"))
        assertEquals(listOf("mcnasty.club", "joaco.club"), SyncMerger.merge(AppData(items = listOf(local)), pcDone).mergedData.archivedHosts)
        assertEquals(listOf("mcnasty.club", "joaco.club", "vitokng.club"), SyncMerger.merge(pcDone, phoneDone).mergedData.archivedHosts)
    }

    @Test
    fun winFieldsAndSteamSetting_surviveSaveAndSync() {
        val item = GiveawayItem(url = "https://kryoz.club/010926/", status = "ended", wonPrize = "★ Talon Knife | Fade",
            resultsCheckedAt = "2026-12-01T00:00:00Z", winIdentity = "id:76561190000000042")
        val back = JsonCodec.decodeAppData(JsonCodec.encodeAppData(AppData(items = listOf(item)))).items.single()
        assertEquals(item.wonPrize, back.wonPrize)
        assertEquals(item.resultsCheckedAt, back.resultsCheckedAt)
        assertEquals(item.winIdentity, back.winIdentity)
        val settings = JsonCodec.decodeSettings(JsonCodec.encodeSettings(AppSettings(steamIdentity = " https://steamcommunity.com/profiles/76561190000000042 ")))
        assertEquals("https://steamcommunity.com/profiles/76561190000000042", settings.steamIdentity)
    }

    @Test
    fun oldGiveawaySearch_goesBackToDecember2024_onceForEachSite() {
        val slugs = ScannerEngine.archiveSlugs(LocalDate.of(2026, 12, 11))
        assertEquals(25 * 3, slugs.size)
        assertEquals("011226", slugs.first())
        assertTrue(slugs.containsAll(listOf("010726", "020726", "030726", "011224", "031224")))
        assertTrue("011124" !in slugs)
        // A fixed start: a year later it still stops at December 2024.
        assertEquals(37 * 3, ScannerEngine.archiveSlugs(LocalDate.of(2027, 12, 11)).size)
        val started = LinkedHashMap<String, String>()
        val probes = ScannerEngine.archiveCandidates(
            listOf(Candidate("Mc", "https://mcnasty.club/011126/", "saved"), Candidate("Mc", "https://www.mcnasty.club/011226/", "saved"),
                Candidate("Done", "https://done.club/011126/", "saved"), Candidate("Tg", "https://t.me/skinclubcs2", "telegram")),
            setOf("done.club"), started)
        assertEquals(listOf("mcnasty.club"), started.keys.toList())
        assertEquals(ScannerEngine.archiveSlugs().size, probes.size)
        // Sites still to search: new and built-in ones, not those already done.
        val pending = ScannerEngine.pendingArchiveSites(AppData(
            items = listOf(GiveawayItem(creator = "Mc", url = "https://mcnasty.club/011126/", status = "active"),
                GiveawayItem(creator = "New", url = "https://brandnewsite.club/011126/", status = "active")),
            archivedHosts = listOf("mcnasty.club")))
        assertTrue("mcnasty.club" !in pending && "brandnewsite.club" in pending && "thewindoh.club" in pending)
    }

    @Test
    fun oldGiveawayFoundEnded_isPlacedInHistoryByItsDate_andHistoryIsKept() {
        val now = Instant.parse("2026-12-11T00:00:00Z")
        assertEquals(Instant.parse("2026-08-01T00:00:00Z"), GiveawayInfo.firstSeenEnded("https://mcnasty.club/010726/", now))
        assertEquals(now, GiveawayInfo.firstSeenEnded("https://x.club/011226/", now))
        val many = AppData(items = (1..120).map { GiveawayItem(creator = "C", url = "https://c$it.club/010826/", status = "ended") }, archivedHosts = listOf("c1.club"))
        val back = JsonCodec.decodeAppData(JsonCodec.encodeAppData(many))
        assertEquals(120, back.items.size)
        assertEquals(listOf("c1.club"), back.archivedHosts)
    }
}
