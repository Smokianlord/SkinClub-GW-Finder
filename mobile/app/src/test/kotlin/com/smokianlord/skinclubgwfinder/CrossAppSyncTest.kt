package com.smokianlord.skinclubgwfinder

import com.smokianlord.skinclubgwfinder.model.AppData
import com.smokianlord.skinclubgwfinder.model.GiveawayItem
import com.smokianlord.skinclubgwfinder.model.JoinedEditRecord
import com.smokianlord.skinclubgwfinder.sync.SyncClient
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * End to end: this phone's real sync client against the desktop app's real sync server.
 * Opt-in: start the desktop's sync server on a test data folder and set SCGW_SYNC_PAIRING to the
 * pairing.txt it writes (TOKEN=, USERID=, URL=). Skipped otherwise.
 */
class CrossAppSyncTest {

    @Test
    fun phoneAndDesktop_agreeAfterSync() = runBlocking {
        val pairingPath = System.getenv("SCGW_SYNC_PAIRING").orEmpty()
        assumeTrue("Set SCGW_SYNC_PAIRING to run the cross-app sync test", pairingPath.isNotBlank() && File(pairingPath).exists())
        val pairing = File(pairingPath).readLines().filter { "=" in it }.associate { it.substringBefore('=') to it.substringAfter('=').trim() }
        val url = pairing.getValue("URL")
        val token = pairing.getValue("TOKEN")
        val userId = pairing.getValue("USERID")

        val phone = AppData(
            items = listOf(
                // A: joined on the phone after the PC last saw it.
                GiveawayItem(creator = "Alpha", url = "https://alpha.club/011226/", status = "active", ticket = "9 / 100",
                    deadline = "DEC 30, 2099", lastChecked = "2026-12-05T00:00:00Z", joined = true,
                    joinedAt = "2026-12-05T00:00:00Z", joinedUpdatedAt = "2026-12-05T00:00:00Z"),
                // B: the phone checked later but could not see the page's "ended" word.
                GiveawayItem(creator = "Bravo", url = "https://bravo.club/011126/", status = "active", ticket = "5 / 100",
                    deadline = "-", lastChecked = "2026-12-06T00:00:00Z"),
                // C: the phone has not read Charlie's winners list.
                GiveawayItem(creator = "Charlie", url = "https://charlie.club/011126/", status = "ended", deadline = "Ended",
                    lastChecked = "2026-12-06T00:00:00Z", historySince = "2026-12-01T00:00:00Z"),
                // D: only on the phone, a win the phone found.
                GiveawayItem(creator = "Delta", url = "https://delta.club/011126/", status = "ended", deadline = "Ended",
                    lastChecked = "2026-12-06T00:00:00Z", historySince = "2026-12-04T00:00:00Z",
                    wonPrize = "★ Bayonet | Doppler (Factory New)", resultsCheckedAt = "2026-12-06T00:00:00Z", winIdentity = "id:76561198000000001")
            ),
            lastScan = "2026-12-06T00:00:00Z"
        )
        val edits = mapOf("alpha.club/011226" to JoinedEditRecord(joined = true, updatedAt = "2026-12-05T00:00:00Z"))

        // Without the QR token, a sync over Wi-Fi is refused.
        try {
            SyncClient.syncWithEndpoint(url, "PHONE-TEST", phone, edits, userId = userId, userName = "Test phone")
            fail("A Wi-Fi sync without the pairing token was accepted")
        } catch (e: Exception) {
            assertTrue(e.message.orEmpty(), e.message.orEmpty().contains("403"))
        }

        val res = SyncClient.syncWithEndpoint(url, "PHONE-TEST", phone, edits, userId = userId, userName = "Test phone", token = token)
        val byUrl = res.mergedData.items.associateBy { it.url }
        assertEquals(5, byUrl.size)                                                   // A, B, C, D + the PC's Echo
        assertTrue("Join made on the phone reaches the PC", byUrl.getValue("https://alpha.club/011226/").joined)
        assertEquals("ended", byUrl.getValue("https://bravo.club/011126/").status)    // not reopened
        assertEquals("AK-47 | Redline (Field-Tested)", byUrl.getValue("https://charlie.club/011126/").wonPrize)
        assertEquals("★ Bayonet | Doppler (Factory New)", byUrl.getValue("https://delta.club/011126/").wonPrize)
        assertEquals("active", byUrl.getValue("https://echo.club/011226/").status)
    }
}
