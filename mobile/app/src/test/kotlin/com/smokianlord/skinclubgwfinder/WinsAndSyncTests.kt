package com.smokianlord.skinclubgwfinder

import com.smokianlord.skinclubgwfinder.data.JsonCodec
import com.smokianlord.skinclubgwfinder.model.AppData
import com.smokianlord.skinclubgwfinder.model.AppSettings
import com.smokianlord.skinclubgwfinder.model.GiveawayItem
import com.smokianlord.skinclubgwfinder.model.Candidate
import com.smokianlord.skinclubgwfinder.scanner.GiveawayInfo
import com.smokianlord.skinclubgwfinder.scanner.ScannerEngine
import com.smokianlord.skinclubgwfinder.scanner.ScannerParsing
import com.smokianlord.skinclubgwfinder.scanner.ServerLimiter
import com.smokianlord.skinclubgwfinder.scanner.WinCheck
import com.smokianlord.skinclubgwfinder.sync.SyncMerger
import kotlinx.coroutines.launch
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
    fun newPageDesign_isReadInEveryLanguage() {
        val es = ScannerParsing.parsePage("<div class=\"club-tag club-tag--status-live\">Activos</div><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">tiempo restante</span> <strong class=\"club-metadata__value\" data-countdown-short=\"2099-01-07T23:58:00+00:00\" data-day=\"D\"></strong></li><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">boletos restantes</span> <strong class=\"club-metadata__value\">792/1000</strong></li><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">Participantes</span> <strong class=\"club-metadata__value\">27</strong></li><div class=\"club-label club-label-lg\"> <span class=\"club-label__text\">bolsa de premios del sorteo \$2,500</span></div>")
        assertEquals(listOf("active", "792 / 1000", "27", "JAN 7, 2099", "2,500$"), listOf(es.status, es.ticket, es.participants, es.deadline, es.prizePool))
        // No ticket limit: active, participants, and no invented tickets.
        val pt = ScannerParsing.parsePage("<div class=\"club-tag club-tag--status-live\">ao vivo</div><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">tempo restante</span> <strong class=\"club-metadata__value\" data-countdown-short=\"2099-01-07T23:58:00+00:00\" data-day=\"D\"></strong></li><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">Participantes</span> <strong class=\"club-metadata__value\">1,204</strong></li><div class=\"club-label club-label-lg\"> <span class=\"club-label__text\">prêmio total do sorteio \$2,000</span></div><p>Max 40 tickets: 5/40 per person</p>")
        assertEquals(listOf("active", "-", "1204", "2,000$"), listOf(pt.status, pt.ticket, pt.participants, pt.prizePool))
        // Closed with tickets left is ended; only rows with a prize are winners.
        val arPage = "<div class=\"club-tag club-tag--status-red\">مغلقة</div><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">التذاكر المتبقية</span> <strong class=\"club-metadata__value\">631/1000</strong></li><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">المشاركون</span> <strong class=\"club-metadata__value\">58</strong></li><div class=\"club-label club-label-lg\"> <span class=\"club-label__text\">مجموع جوائز السحب \$2,000</span></div><div class=\"club-table__row\" role=\"row\" data-search-row=\"Finding Dori\"><div class=\"club-table__cell\" role=\"cell\">1</div><div class=\"club-table__cell\" role=\"cell\"><a href=\"https://steamcommunity.com/profiles/76561190000000042\"><div class=\"club-text-14-medium club-dotted-1\">Finding Dori</div></a></div><div class=\"club-table__cell\" role=\"cell\"><div class=\"club-skin-in-table\"><img src=\"a.png\"></div><div class=\"club-text-14-medium club-color-white\">★ Skeleton Knife</div><div class=\"club-text-14-600 club-color-primary\">Doppler (Factory New) Phase 2</div></div><div class=\"club-table__cell\" role=\"cell\"></div></div><div class=\"club-table__row\" role=\"row\" data-search-row=\"Just Joined\"><div class=\"club-table__cell\" role=\"cell\">2</div><div class=\"club-table__cell\" role=\"cell\"><a href=\"https://steamcommunity.com/profiles/76561190000000001\"><div class=\"club-text-14-medium club-dotted-1\">Just Joined</div></a></div><div class=\"club-table__cell\" role=\"cell\"></div><div class=\"club-table__cell\" role=\"cell\"></div></div><div class=\"club-table__row\" role=\"row\" data-search-row=\"Five Tickets\"><div class=\"club-table__cell\" role=\"cell\">3</div><div class=\"club-table__cell\" role=\"cell\"><a href=\"https://steamcommunity.com/profiles/76561190000000002\"><div class=\"club-text-14-medium club-dotted-1\">Five Tickets</div></a></div><div class=\"club-table__cell\" role=\"cell\"><div class=\"club-text-14-medium\">5</div></div><div class=\"club-table__cell\" role=\"cell\"></div></div>"
        val ar = ScannerParsing.parsePage(arPage)
        assertEquals(listOf("ended", "Ended", "631 / 1000", "58"), listOf(ar.status, ar.deadline, ar.ticket, ar.participants))
        val won = WinCheck.parseWinners(arPage).single()
        assertEquals(WinCheck.Winner("76561190000000042", null, "Finding Dori", "★ Skeleton Knife | Doppler (Factory New) Phase 2"), won)
        assertEquals("unknown", ScannerParsing.parsePage("<div class=\"club-tag club-tag--status-comming\">soon</div><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">tickets left</span> <strong class=\"club-metadata__value\">500/500</strong></li><div class=\"club-label club-label-lg\"> <span class=\"club-label__text\">giveaway prize pool \$500</span></div>").status)
    }

    @Test
    fun newCreators_codeWithoutLeadingZero_andThaiPage() {
        val n = ScannerParsing.parsePage("<div class=\"club-tag club-tag--status-live\">ao vivo</div><span class=\"club-metadata__label\">tempo restante</span> <strong class=\"club-metadata__value\" data-countdown-short=\"2099-12-20T23:59:00+00:00\"></strong><span class=\"club-label__text\">prêmio total do sorteio \$1,500</span><div>usar código promocional</div><p>Recarregue seu saldo a partir de US\$10 usando o código promocional</p><div>LP-NERDZITO-21126</div><a href=\"/link?utm_promo=LP-MBY4LRXCN4UE\">x</a>")
        assertEquals(listOf("LP-NERDZITO-21126", "10\$", "DEC 20, 2099"), listOf(n.promoCode, n.minimumDeposit, n.deadline))
        assertTrue(GiveawayInfo.isEntryCodeFor(n.promoCode, "https://nerdzito.club/021126/"))
        val t = ScannerParsing.parsePage("<div class=\"club-tag club-tag--status-live\">live</div><span class=\"club-metadata__label\">เวลาที่เหลือ</span> <strong class=\"club-metadata__value\" data-countdown-short=\"2099-01-20T23:59:00+00:00\"></strong><span class=\"club-metadata__label\">ตั๋วที่เหลือ</span> <strong class=\"club-metadata__value\">350/350</strong><span class=\"club-label__text\">เงินรางวัลรวมกิจกรรม \$700</span><p>เติมเงินเข้าบัญชีตั้งแต่ \$5 ขึ้นไป ด้วยโค้ดโปรโมชัน</p><div>LP-LOVEBUP-011226</div>")
        assertEquals(listOf("active", "350 / 350", "LP-LOVEBUP-011226", "5\$", "700\$"), listOf(t.status, t.ticket, t.promoCode, t.minimumDeposit, t.prizePool))
    }

    @Test
    fun sync_newestRealReadWins_notTheNewestAttempt() {
        val early = "2026-12-14T03:06:00Z"; val mid = "2026-12-14T12:00:00Z"; val late = "2026-12-14T15:09:00Z"
        fun side(ticket: String, people: String?, read: String?, tried: String) = AppData(items = listOf(GiveawayItem(creator = "T",
            url = "https://tarifa.club/011226/", status = "active", ticket = ticket, participants = people, deadline = "DEC 31, 2099", readAt = read, lastChecked = tried)))
        fun sync(a: AppData, b: AppData) = SyncMerger.merge(a, b).mergedData.items.single()
        val fresh = side("383 / 1000", "46", mid, mid)
        val stale = side("585 / 1000", "30", early, late)
        for (m in listOf(sync(fresh, stale), sync(stale, fresh))) {
            assertEquals(listOf("383 / 1000", "46", mid), listOf(m.ticket, m.participants, m.readAt))
        }
        assertEquals("383 / 1000", sync(side("585 / 1000", null, null, late), fresh).ticket) // older app version
        assertEquals("-", sync(side("-", "46", mid, mid), stale).ticket)                     // page has no tickets any more
        // A scan that finishes after a sync does not undo the sync's newer number.
        assertEquals("383 / 1000", ScannerEngine.applyScanResults(fresh, side("585 / 1000", "30", early, early)).items.single().ticket)
        val back = JsonCodec.decodeAppData(JsonCodec.encodeAppData(fresh)).items.single()
        assertEquals(listOf("46", mid), listOf(back.participants, back.readAt))
    }

    @Test
    fun emptySitePage_isNotAReading_andDamagedEntriesComeBack() {
        for (html in listOf("<div class=\"club-tag club-tag--status-live\">live</div><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">tickets left</span> <strong class=\"club-metadata__value\">0/0</strong></li><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">Participants</span> <strong class=\"club-metadata__value\">0</strong></li><p>Minimum deposit 0\$</p>", "<div class=\"club-tag club-tag--status-red\">live</div><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">tickets left</span> <strong class=\"club-metadata__value\">0/0</strong></li><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">Participants</span> <strong class=\"club-metadata__value\">0</strong></li>")) {
            val e = ScannerParsing.parsePage(html)
            assertTrue(e.emptyPage && ScannerParsing.isEmptyPage(html))
            assertEquals(listOf("unknown", "-", "-", null), listOf(e.status, e.ticket, e.minimumDeposit, e.participants))
        }
        val z = ScannerParsing.parsePage("<div class=\"club-tag club-tag--status-live\">live</div><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">time left</span> <strong class=\"club-metadata__value\" data-countdown-short=\"2099-01-07T23:58:00+00:00\"></strong></li><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">tickets left</span> <strong class=\"club-metadata__value\">0/0</strong></li><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">Participants</span> <strong class=\"club-metadata__value\">0</strong></li>")
        assertEquals(listOf("active", "-", false), listOf(z.status, z.ticket, z.emptyPage))
        assertEquals("ended", ScannerParsing.parsePage("<div class=\"club-tag club-tag--status-live\">live</div><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">time left</span> <strong class=\"club-metadata__value\" data-countdown-short=\"2099-01-07T23:58:00+00:00\"></strong></li><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">tickets left</span> <strong class=\"club-metadata__value\">0/500</strong></li><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">Participants</span> <strong class=\"club-metadata__value\">0</strong></li>").status)

        val good = GiveawayItem(creator = "T", url = "https://tarifa.club/021226/", status = "active", ticket = "672 / 1000", participants = "41",
            minimumDeposit = "10\$", deadline = "JAN 7, 2099", readAt = "2026-12-16T19:23:40Z", lastChecked = "2026-12-16T19:23:40Z", joined = true)
        val bad = good.copy(status = "ended", ticket = "0 / 0", participants = "0", minimumDeposit = "0\$", deadline = "-",
            readAt = "2026-12-19T17:49:45Z", lastChecked = "2026-12-19T17:49:45Z", historySince = "2026-12-19T17:49:54Z")
        val back = GiveawayInfo.repairEmptyRead(bad)
        assertEquals(listOf("active", "-", "-", null, null, true), listOf(back.status, back.ticket, back.minimumDeposit, back.readAt, back.historySince, back.joined))
        for (finished in listOf(bad.copy(ticket = "0 / 500"), bad.copy(deadline = "Ended"))) assertEquals(finished, GiveawayInfo.repairEmptyRead(finished))
        for ((a, b) in listOf(good to bad, bad to good)) {
            val m = SyncMerger.merge(AppData(items = listOf(a)), AppData(items = listOf(b))).mergedData.items.single()
            assertEquals(listOf("active", "672 / 1000", "41", "10\$", "JAN 7, 2099", null), listOf(m.status, m.ticket, m.participants, m.minimumDeposit, m.deadline, m.historySince))
        }
    }

    @Test
    fun serverLimit_isShared_slowsDown_andRecovers() = kotlinx.coroutines.runBlocking {
        val limiter = ServerLimiter()
        val now = java.util.concurrent.atomic.AtomicInteger(); val peak = java.util.concurrent.atomic.AtomicInteger()
        kotlinx.coroutines.withTimeout(20_000) {
            kotlinx.coroutines.coroutineScope {
                repeat(60) {
                    launch(kotlinx.coroutines.Dispatchers.IO) {
                        limiter.enter()
                        val n = now.incrementAndGet(); peak.updateAndGet { maxOf(it, n) }
                        kotlinx.coroutines.delay(5)
                        now.decrementAndGet(); limiter.exit(false)
                    }
                }
            }
        }
        assertTrue(peak.get() in 2..ServerLimiter.MAX_AT_ONCE)
        assertEquals(0, limiter.active)

        val slow = ServerLimiter()
        repeat(8) { slow.enter() }
        assertTrue(slow.exit(true, 0))
        assertFalse(slow.exit(true, 1000)) // failed together: one sign of trouble
        assertEquals(4, slow.limit)
        slow.exit(true, 10_000); slow.exit(true, 20_000)
        assertEquals(ServerLimiter.MIN_AT_ONCE, slow.limit)
        // A cancelled wait leaves no place taken.
        val waiter = launch { slow.enter() }
        kotlinx.coroutines.yield(); waiter.cancel(); waiter.join()
        repeat(4) { slow.exit(false, 30_000) }
        assertEquals(0, slow.active)
        kotlinx.coroutines.withTimeout(10_000) { repeat(100) { slow.enter(); slow.exit(false, 40_000) } }
        assertEquals(ServerLimiter.MAX_AT_ONCE, slow.limit)
        assertTrue(ServerLimiter.forServer("192.0.2.1") === ServerLimiter.forServer("192.0.2.1"))
        assertFalse(ServerLimiter.forServer("192.0.2.1") === ServerLimiter.forServer("192.0.2.2"))
        assertEquals(null, ServerLimiter.forUrl("https://www.youtube.com/watch?v=1"))
    }

    // The winners table names the skin only; its condition is in the page's prize list.
    @Test
    fun skinCondition_isReadFromThePrizeList() {
        val me = "76561190000000042"; val other = "76561190000000077"
        fun row(id: String, type: String, name: String) =
            "<div class=\"club-table__row\" role=\"row\"><div class=\"club-table__cell\">4</div><div class=\"club-table__cell\"><a href=\"https://steamcommunity.com/profiles/$id\"><div class=\"club-text-14-medium club-dotted-1\">Someone</div></a></div>" +
                "<div class=\"club-table__cell\"><div class=\"club-skin-in-table\"><img src=\"/a.webp\"></div><div class=\"club-text-14-medium club-dotted-1\">$type</div><div class=\"club-text-14-600 club-dotted-1\">$name</div></div><div class=\"club-table__cell\"></div></div>"
        fun card(type: String, name: String, condition: String?) =
            "<li><p class=\"club-h4-title\">$type</p> <h3 class=\"club-h4-title\"><span class=\"club-dotted-2\">$name</span></h3> " +
                (if (condition == null) "" else "<p class=\"club-text-16-caps-xbold club-hidden-sm\">$condition</p>") + "</li>"
        val page = row(me, "M4A1-S", "Glitched Paint") + row(other, "AK-47", "Redline") + row(other, "★ Talon Knife", "Doppler (Factory New) Phase 2") + row(other, "Glock-18", "Neo-Noir") +
            card("M4A1-S", "Glitched Paint", "Minimal Wear") + card("AK-47", "Redline", "Field-Tested") + card("AK-47", "Redline", "Well-Worn") + card("★ Talon Knife", "Doppler (Factory New) Phase 2", "Factory New")
        assertEquals(
            listOf("M4A1-S | Glitched Paint (Minimal Wear)", "AK-47 | Redline", "★ Talon Knife | Doppler (Factory New) Phase 2", "Glock-18 | Neo-Noir"),
            WinCheck.parseWinners(page).map { it.prize }
        )
        val now = java.time.Instant.parse("2026-12-29T12:00:00Z")
        fun missing(prize: String?, read: String?) = WinCheck.conditionMissing(GiveawayItem(url = "https://a.club/010926/", wonPrize = prize, resultsCheckedAt = read), now)
        assertTrue(missing("AK-47 | Redline", "2026-12-24T15:06:07.4888242Z"))
        assertTrue(missing("AK-47 | Redline (Field-Tested); AWP | Fade", "2026-12-24T00:00:00Z"))
        assertFalse(missing("AK-47 | Redline", "2026-12-29T02:00:00Z"))
        assertFalse(missing("AK-47 | Redline (Field-Tested)", "2026-12-24T00:00:00Z"))
        assertFalse(missing("500 free coins", "2026-12-24T00:00:00Z"))
        assertFalse(missing(null, "2026-12-24T00:00:00Z"))
        assertEquals("AK-47 | Redline (Field-Tested)", WinCheck.keepPrizeDetail("AK-47 | Redline", "AK-47 | Redline (Field-Tested)"))
    }

    @Test
    fun winNotification_showsTheLatestPrize() {
        fun win(url: String, prize: String, ended: String) =
            GiveawayItem(creator = "Someone", url = "https://$url/", status = "ended", wonPrize = prize, historySince = ended)
        val october = win("a.club/011026", "AWP | Fade (Factory New)", "2026-10-31T00:00:00Z")
        val december = win("b.club/011126", "M4A1-S | Glitched Paint (Minimal Wear); AK-47 | Redline (Field-Tested)", "2026-12-01T00:00:00Z")
        val sameDay = win("c.club/011226", "Glock-18 | Neo-Noir (Well-Worn)", "2026-12-01T00:00:00Z")
        assertEquals("AWP | Fade (Factory New)", GiveawayInfo.latestPrize(listOf(october)))
        assertEquals("M4A1-S | Glitched Paint (Minimal Wear)", GiveawayInfo.latestPrize(listOf(october, december)))
        assertEquals("M4A1-S | Glitched Paint (Minimal Wear)", GiveawayInfo.latestPrize(listOf(december, october)))
        assertEquals("Glock-18 | Neo-Noir (Well-Worn)", GiveawayInfo.latestPrize(listOf(december, sameDay, october)))
    }

    @Test
    fun coinPrizes_participantNames_andProfileSwitch() {
        val coinPage = "<div class=\"club-table__row\" role=\"row\"><div class=\"club-table__cell\">8</div><div class=\"club-table__cell\"><a href=\"https://steamcommunity.com/profiles/76561190000000042\"><svg><use xlink:href=\"main.stack.svg#image-club-steam\"></use></svg><div class=\"club-text-14-medium club-dotted-1\">Finding Dori (music)</div></a></div><div class=\"club-table__cell\"><svg><use xlink:href=\"main.stack.svg#image-club-coin\"></use></svg><div class=\"club-text-14-medium\">500</div><div class=\"club-text-14-600\">free coins</div></div><div class=\"club-table__cell\"></div></div><div class=\"club-table__row\" role=\"row\"><div class=\"club-table__cell\">8</div><div class=\"club-table__cell\"><a href=\"https://steamcommunity.com/profiles/76561190000000077\"><svg><use xlink:href=\"main.stack.svg#image-club-steam\"></use></svg><div class=\"club-text-14-medium club-dotted-1\">Someone</div></a></div><div class=\"club-table__cell\"></div><div class=\"club-table__cell\"></div></div>"
        val tookPart = "<div class=\"club-table__row\" role=\"row\"><div class=\"club-table__cell\">8</div><div class=\"club-table__cell\"><a href=\"https://steamcommunity.com/profiles/76561190000000042\"><svg><use xlink:href=\"main.stack.svg#image-club-steam\"></use></svg><div class=\"club-text-14-medium club-dotted-1\">Finding Dori</div></a></div><div class=\"club-table__cell\"></div><div class=\"club-table__cell\"></div></div><div class=\"club-table__row\" role=\"row\"><div class=\"club-table__cell\">8</div><div class=\"club-table__cell\"><a href=\"https://steamcommunity.com/profiles/76561190000000077\"><svg><use xlink:href=\"main.stack.svg#image-club-steam\"></use></svg><div class=\"club-text-14-medium club-dotted-1\">Someone</div></a></div><div class=\"club-table__cell\"><div class=\"club-text-14-medium\">5</div></div><div class=\"club-table__cell\"></div></div>"
        val me = "76561190000000042"; val other = "76561190000000077"; val key = WinCheck.identityKey("Finding Dori")
        val coin = WinCheck.parseWinners(coinPage).single()
        assertEquals("500 free coins", coin.prize)
        assertTrue(WinCheck.parseWinners(tookPart).isEmpty())
        assertEquals(listOf(me), WinCheck.steamIdsNamed(tookPart, key))
        assertTrue(WinCheck.steamIdsNamed(coinPage, key).isEmpty())
        assertTrue(WinCheck.isMine(coin, key, me))
        assertFalse(WinCheck.isMine(coin, key, null))
        assertEquals(me, WinCheck.storedLearnedId(key, listOf(GiveawayItem(url = "https://b.club/010926/", winIdentity = "$key#id:$me"))))

        val mine = WinCheck.identityWithLearnedId(key, me)
        val start = GiveawayItem(url = "https://a.club/010926/", status = "ended", wonPrize = "AK-47 | Redline (Minimal Wear)",
            resultsCheckedAt = "2026-12-01T00:00:00Z", winIdentity = "id:$other")
        val switched = WinCheck.switchProfile(start, mine)
        assertEquals("", switched.wonPrize)
        assertFalse(switched.winIdentity == mine)
        assertEquals(switched, WinCheck.switchProfile(switched, mine))
        val back = WinCheck.switchProfile(switched.copy(wonPrize = "500 free coins", winIdentity = mine), "id:$other#2")
        assertEquals("AK-47 | Redline (Minimal Wear)", back.wonPrize)
        assertEquals("500 free coins", WinCheck.switchProfile(back, "id:$me#2").wonPrize)
        val named = GiveawayItem(url = "https://a.club/010926/", wonPrize = "AK-47 | Redline", winIdentity = key)
        assertEquals(named, WinCheck.switchProfile(named, mine))
        assertEquals(back.profileWins, JsonCodec.decodeAppData(JsonCodec.encodeAppData(AppData(items = listOf(back)))).items.single().profileWins)

        val pc = start.copy(wonPrize = "500 free coins", resultsCheckedAt = "2026-12-20T00:00:00Z", winIdentity = "id:$me")
        for ((a, b) in listOf(pc to start, start to pc)) {
            val m = SyncMerger.merge(AppData(items = listOf(a)), AppData(items = listOf(b))).mergedData.items.single()
            assertEquals("500 free coins", m.wonPrize)
            assertEquals("AK-47 | Redline (Minimal Wear)", WinCheck.profileWin(m.profileWins, "id:$other"))
        }
    }

    @Test
    fun steamName_learnsTheSteamId_soOlderNamesStillCount() {
        val me = "76561190000000042"; val other = "76561190000000077"
        fun win(id: String, nick: String) = WinCheck.Winner(id, null, nick, "AK-47 | Redline")
        val newName = listOf(win(me, "Finding Dori"), win(other, "Someone"))
        val oldName = listOf(win(me, "Old Name 2025"))
        val key = WinCheck.identityKey("finding dori")
        val learned = WinCheck.learnSteamId(key, listOf(newName, oldName, null))
        assertEquals(me, learned)
        assertTrue(WinCheck.isMine(oldName[0], key, learned))
        assertFalse(WinCheck.isMine(newName[1], key, learned))
        assertFalse(WinCheck.isWinFor(oldName[0], key))
        // Two accounts with the same name: no guess.
        assertEquals(null, WinCheck.learnSteamId(key, listOf(newName, listOf(win(other, "Finding Dori")))))
        val checked = GiveawayItem(url = "https://a.club/010926/", winIdentity = WinCheck.identityWithLearnedId(key, me))
        assertEquals(me, WinCheck.storedLearnedId(key, listOf(GiveawayItem(url = "https://b.club/010926/", winIdentity = key), checked)))
        assertEquals(null, WinCheck.storedLearnedId(WinCheck.identityKey("someone else"), listOf(checked)))
        assertEquals("M4A1-S | Glitched Paint (Minimal Wear)", WinCheck.keepPrizeDetail("M4A1-S | Glitched Paint (Minimal Wear)", "M4A1-S | Glitched Paint"))
        assertEquals("M4A1-S | Glitched Paint", WinCheck.keepPrizeDetail("AK-47 | Redline", "M4A1-S | Glitched Paint"))
        // Through sync too: a newer re-check without the condition does not shorten the other device's prize.
        val pc = GiveawayItem(url = "https://vitokng.club/011026/", status = "ended", wonPrize = "M4A1-S | Glitched Paint (Minimal Wear)", resultsCheckedAt = "2026-11-20T00:00:00Z")
        val phone = pc.copy(wonPrize = "M4A1-S | Glitched Paint", resultsCheckedAt = "2026-12-17T00:00:00Z")
        for (m in listOf(SyncMerger.merge(AppData(items = listOf(pc)), AppData(items = listOf(phone))), SyncMerger.merge(AppData(items = listOf(phone)), AppData(items = listOf(pc)))))
            assertEquals("M4A1-S | Glitched Paint (Minimal Wear)", m.mergedData.items.single().wonPrize)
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
        assertTrue("mcnasty.club" !in pending && "brandnewsite.club" in pending && "thewindoh.club" in pending && "nerdzito.club" in pending)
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
