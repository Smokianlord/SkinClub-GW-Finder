package com.smokianlord.skinclubgwfinder

import com.smokianlord.skinclubgwfinder.data.DataStore
import com.smokianlord.skinclubgwfinder.data.JsonCodec
import com.smokianlord.skinclubgwfinder.model.AppData
import com.smokianlord.skinclubgwfinder.model.GiveawayItem
import com.smokianlord.skinclubgwfinder.model.JoinedEditRecord
import com.smokianlord.skinclubgwfinder.model.ProfilesState
import com.smokianlord.skinclubgwfinder.model.UserProfile
import com.smokianlord.skinclubgwfinder.scanner.GiveawayInfo
import com.smokianlord.skinclubgwfinder.scanner.ScannerParsing
import com.smokianlord.skinclubgwfinder.scanner.ScannerQuizzes
import com.smokianlord.skinclubgwfinder.sync.QrHelper
import com.smokianlord.skinclubgwfinder.sync.SyncMerger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class CoreParityTests {

    @Test
    fun giveawayInfo_handlesDatedEntryCodesAndRepairs() {
        assertTrue(GiveawayInfo.isEntryCodeFor("LP-JOISPOI24-011126", "https://joispoi.club/021126/"))
        assertFalse(GiveawayInfo.isEntryCodeFor("LP-XTVFAGX7QP9W", "https://kryoz.club/010926/"))
        assertEquals("kryoz.club/010926", GiveawayInfo.giveawayKey("https://www.kryoz.club/010926/?ref=1"))

        val damaged = AppData(
            items = listOf(
                GiveawayItem(
                    creator = "Kryoz",
                    url = "https://kryoz.club/010926/",
                    status = "active",
                    promoCode = "LP-KRYOZ-010926"
                ),
                GiveawayItem(
                    creator = "Kryoz",
                    url = "https://kryoz.club/010826/",
                    status = "ended",
                    promoCode = "LP-XTVFAGX7QP9W"
                )
            )
        )
        val (repaired, changed) = GiveawayInfo.repairEntryCodes(damaged)
        assertTrue(changed)
        assertEquals("LP-KRYOZ-010826", repaired.items[1].promoCode)
    }

    @Test
    fun scannerParsing_handlesMultilingualTicketsDatesAndDeposits() {
        val html = """
            <html><body>
            <p class="red-label red-label_small">total prize pool</p>
            <p class="red-label">$1,500</p>
            <div>Bilhetes restantes: 245 / 1000</div>
            <div>Deposit from US${'$'}5 with promo code LP-TEST-011226</div>
            <div>Discount promocode SKIN</div>
            <b class="giveaway-timecomplete" data-giveaway-complete-date="30.12.2026"></b>
            </body></html>
        """.trimIndent()

        val parsed = ScannerParsing.parsePage(html)
        assertEquals("active", parsed.status)
        assertEquals("245 / 1000", parsed.ticket)
        assertEquals("LP-TEST-011226", parsed.promoCode)
        assertEquals("5$", parsed.minimumDeposit)
        assertEquals("1,500$", parsed.prizePool)
        assertEquals("DEC 30, 2026", parsed.deadline)
    }

    @Test
    fun scannerParsing_recognizesEndedKeywordsAndValidatesLinks() {
        val endedHtml = """
            <html><body>
            <div>Tickets left: 0 / 500</div>
            <div>Time to completion: FIM</div>
            </body></html>
        """.trimIndent()
        val res = ScannerParsing.parsePage(endedHtml)
        assertEquals("ended", res.status)
        assertEquals("Ended", res.deadline)

        val (links, rejected) = ScannerParsing.parseLinkList(
            "https://jonsandman.club/010926/\nnot-a-link\nhttps://www.mcnasty.club/010826"
        )
        assertEquals(2, links.size)
        assertEquals("https://jonsandman.club/010926/", links[0])
        assertEquals("https://www.mcnasty.club/010826/", links[1])
        assertEquals(listOf("not-a-link"), rejected)
    }

    @Test
    fun quizFirstPrize_readsEveryLayout() {
        fun prize(label: String, worth: String?, name: String, finish: String) =
            "<li><span>$label</span>" + (if (worth == null) "" else "<span>$worth</span>") + "<p>$name</p><div><span>$finish</span></div></li>"
        val merch = "<html><body><h2>quiz prizes</h2><ul>" +
            prize("place 1 prize 1", "\$359", "Nomad Knife", "Doppler Phase 1") +
            prize("place 1 prize 2", null, "100% promocode", "Skin.Club Red Squad Hoodie - Black") +
            prize("place 2 prize 1", "\$228", "Stiletto Knife", "Tiger Tooth") + "</ul>take part</body></html>"
        assertEquals("\$359 Nomad Knife Doppler Phase 1 + Skin.Club Red Squad Hoodie - Black", ScannerQuizzes.quizFirstPrize(merch))
        assertEquals("AK-47 Neon Revolution Factory New", ScannerQuizzes.quizFirstPrize(
            "<html><body><p>1st - 2nd places</p><p>AK-47 Neon Revolution Factory New</p><p>3rd place</p><p>AK-47 Bloodsport</p></body></html>"))
        assertEquals("Huntsman Knife Tiger Tooth Factory New", ScannerQuizzes.quizFirstPrize(
            "<html><body><p>1st place</p><p>★ Huntsman Knife Tiger Tooth Factory New</p><p>2nd place</p><p>Driver Gloves</p></body></html>"))
        assertEquals("-", ScannerQuizzes.quizFirstPrize("<html><body>no prizes here</body></html>"))
    }

    @Test
    fun quizzesParser_parsesLiveAndClosedQuizzes() {
        val html = """
            <article>
                <div class="club-giveaway-ticket-info" data-countdown-ticket="2026-12-20T23:59:00Z">
                    <div class="club-giveaway-ticket-info__col"><div>People</div><div>412</div></div>
                </div>
                <a class="club-tag" href="https://community.skin.club/en/quizzes/winter-quiz">live</a>
                <a href="https://community.skin.club/en/quizzes/winter-quiz">Winter Skin Quiz</a>
            </article>
        """.trimIndent()
        val parsed = ScannerQuizzes.parseQuizList(html, Instant.parse("2026-11-27T00:00:00Z"))
        assertEquals(1, parsed.size)
        assertEquals("Winter Skin Quiz", parsed[0].creator)
        assertEquals("active", parsed[0].status)
        assertEquals("412", parsed[0].ticket)
    }

    @Test
    fun jsonCodecAndSyncMerger_preservePcDataAndResolveJoinedConflicts() {
        val pcJson = """
            {
              "Items": [
                {
                  "Creator": "Kryoz",
                  "Url": "https://kryoz.club/010926/",
                  "Status": "active",
                  "Ticket": "120 / 500",
                  "PromoCode": "LP-KRYOZ-010926",
                  "MinimumDeposit": "5$",
                  "PrizePool": "1,000$",
                  "Deadline": "DEC 10, 2026",
                  "LastChecked": "2026-11-27T01:00:00Z",
                  "Source": "saved",
                  "Error": null,
                  "Joined": false,
                  "JoinedAt": null,
                  "HistorySince": null,
                  "RenderedAt": null,
                  "EndsAt": null
                }
              ],
              "Quizzes": [],
              "LastScan": "2026-11-27T01:00:00Z",
              "LastDeepScan": "2026-11-27T00:30:00Z"
            }
        """.trimIndent()

        val pcData = JsonCodec.decodeAppData(pcJson)
        assertEquals(1, pcData.items.size)
        assertEquals("LP-KRYOZ-010926", pcData.items[0].promoCode)

        // Mobile joined the giveaway offline, and also has an older item that was unjoined later on PC
        val mobileData = AppData(
            items = listOf(
                pcData.items[0].copy(
                    joined = true,
                    joinedAt = "2026-11-27T02:00:00Z",
                    joinedUpdatedAt = "2026-11-27T02:00:00Z"
                ),
                GiveawayItem(
                    creator = "Blarg",
                    url = "https://blarg.club/010826/",
                    status = "active",
                    joined = false,
                    joinedUpdatedAt = "2026-11-27T03:00:00Z"
                )
            )
        )
        val merged = SyncMerger.merge(
            local = pcData,
            remote = mobileData,
            localEdits = emptyMap(),
            remoteEdits = mapOf(
                "kryoz.club/010926" to JoinedEditRecord(true, "2026-11-27T02:00:00Z")
            )
        )
        assertEquals(2, merged.mergedData.items.size)
        val kryoz = merged.mergedData.items.first { it.creator == "Kryoz" }
        assertTrue(kryoz.joined)
        assertEquals("1,000$", kryoz.prizePool)

        // Unjoining later beats earlier join
        val laterUnjoin = SyncMerger.merge(
            local = merged.mergedData,
            remote = pcData,
            localEdits = mapOf("kryoz.club/010926" to JoinedEditRecord(true, "2026-11-27T02:00:00Z")),
            remoteEdits = mapOf("kryoz.club/010926" to JoinedEditRecord(false, "2026-11-27T04:00:00Z"))
        )
        val unjoinedKryoz = laterUnjoin.mergedData.items.first { it.creator == "Kryoz" }
        assertFalse(unjoinedKryoz.joined)
        assertNull(unjoinedKryoz.joinedAt)
    }

    @Test
    fun qrHelper_buildsAndParsesV2PayloadAndLegacyUrls() {
        val raw = QrHelper.buildQrJson(
            userId = "SCU-AB12CD34",
            userName = "Showrav",
            deviceId = "dev-001",
            token = "tok-999",
            urls = listOf("http://192.168.110.19:47821/", "http://10.0.0.5:47821"),
            port = 47821
        )
        val parsed = QrHelper.parseQrPayload(raw)
        assertTrue(parsed != null)
        assertEquals("SCU-AB12CD34", parsed!!.userId)
        assertEquals("Showrav", parsed.userName)
        assertEquals("dev-001", parsed.deviceId)
        assertEquals("tok-999", parsed.token)
        assertEquals(listOf("http://192.168.110.19:47821", "http://10.0.0.5:47821"), parsed.urls)
        assertEquals(47821, parsed.port)

        val bareUrl = QrHelper.parseQrPayload("http://192.168.110.19:47821/")
        assertTrue(bareUrl != null)
        assertEquals(1, bareUrl!!.version)
        assertEquals(listOf("http://192.168.110.19:47821"), bareUrl.urls)
        assertNull(QrHelper.parseQrPayload("""{"kind":"wrong-app"}"""))
    }

    @Test
    fun multiUserTagging_andProfilesCodec_keepUsersIsolated() {
        val sample = AppData(
            items = listOf(
                GiveawayItem(creator = "Kryoz", url = "https://kryoz.club/010926/", status = "active")
            ),
            quizzes = listOf(
                GiveawayItem(creator = "Winter Quiz", url = "https://community.skin.club/en/quizzes/winter-quiz", status = "active")
            )
        )
        val taggedA = DataStore.tagWithUser(sample, "SCU-USER1111")
        val taggedB = DataStore.tagWithUser(sample, "SCU-USER2222")

        assertEquals("SCU-USER1111::kryoz.club/010926", taggedA.items[0].id)
        assertEquals("SCU-USER1111", taggedA.items[0].userId)
        assertEquals("SCU-USER2222::kryoz.club/010926", taggedB.items[0].id)
        assertEquals("SCU-USER2222", taggedB.items[0].userId)
        assertTrue(taggedA.items[0].id != taggedB.items[0].id)
        assertEquals("SCU-USER1111::quiz::community.skin.club/en/quizzes/winter-quiz", taggedA.quizzes[0].id)

        val profilesState = ProfilesState(
            activeUserId = "SCU-USER2222",
            deviceId = "phone-dev-9",
            profiles = listOf(
                UserProfile("SCU-USER1111", "Primary", "2026-11-28T00:00:00Z"),
                UserProfile("SCU-USER2222", "Guest", "2026-11-28T01:00:00Z")
            )
        )
        val decoded = JsonCodec.decodeProfilesState(JsonCodec.encodeProfilesState(profilesState))
        assertEquals("SCU-USER2222", decoded.activeUserId)
        assertEquals("phone-dev-9", decoded.deviceId)
        assertEquals(2, decoded.profiles.size)
        assertEquals("Guest", decoded.profiles[1].displayName)
        assertEquals(com.smokianlord.skinclubgwfinder.model.FilterField.ALL_FIELDS, com.smokianlord.skinclubgwfinder.ui.MainUiState().filterField)
    }
}
