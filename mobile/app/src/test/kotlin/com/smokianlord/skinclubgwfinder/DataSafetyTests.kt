package com.smokianlord.skinclubgwfinder

import com.smokianlord.skinclubgwfinder.data.ActivityLog
import com.smokianlord.skinclubgwfinder.data.DataStore
import com.smokianlord.skinclubgwfinder.data.JsonCodec
import com.smokianlord.skinclubgwfinder.model.AppData
import com.smokianlord.skinclubgwfinder.model.AppSettings
import com.smokianlord.skinclubgwfinder.model.GiveawayItem
import com.smokianlord.skinclubgwfinder.model.JoinedEditRecord
import com.smokianlord.skinclubgwfinder.scanner.ScannerEngine
import com.smokianlord.skinclubgwfinder.sync.SyncMerger
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.time.LocalDate

/** A crash or an empty battery can leave a file cut short or full of zeros. Nothing saved may be lost by it. */
class DataSafetyTests {
    @get:Rule val folder = TemporaryFolder()

    private val mine = AppData(items = (1..6).map { n ->
        GiveawayItem(
            creator = "Mine$n", url = "https://mine$n.club/010926/", status = "ended", minimumDeposit = "10$",
            joined = n == 1, wonPrize = if (n == 2) "AK-47" else null
        )
    })

    private fun dataFile(): File = File(folder.root, "skinclub_data/users").listFiles()!!.single().resolve("data.json")
    private fun bak(file: File) = File(file.path + ".bak")

    private fun damage(file: File, how: String) {
        val good = file.readBytes()
        when (how) {
            "zeros" -> file.writeBytes(ByteArray(good.size))
            "half" -> file.writeBytes(good.copyOf(good.size / 2))
            else -> file.delete()
        }
    }

    @Test
    fun damagedList_isRestoredFromBackup_andBackupStaysGood() {
        val store = DataStore(folder.root)
        store.load()
        val file = dataFile()
        for (how in listOf("zeros", "half", "missing")) {
            store.save(mine)
            store.save(mine)
            val good = file.readBytes()
            damage(file, how)
            store.restoreNote = null
            val back = store.load()
            assertEquals(how, 6, back.items.size)
            assertTrue(how, back.items[0].joined)
            assertEquals(how, "AK-47", back.items[1].wonPrize)
            assertNotNull(how, store.restoreNote)
            assertArrayEquals("$how: list file", good, file.readBytes())
            assertArrayEquals("$how: backup", good, bak(file).readBytes())
            store.restoreNote = null
            assertEquals(6, store.load().items.size)
            assertNull("$how: the next start is a normal one", store.restoreNote)
        }
        assertEquals("damaged files are kept", 2, file.parentFile!!.listFiles()!!.count { it.name.contains(".corrupt-") })
    }

    @Test
    fun savingOverDamagedList_keepsGoodBackup() {
        val store = DataStore(folder.root)
        store.save(mine)
        store.save(mine)
        val file = dataFile()
        val good = file.readBytes()
        damage(file, "zeros")
        store.save(mine)
        assertArrayEquals(good, bak(file).readBytes())
        assertArrayEquals(good, file.readBytes())
        assertTrue("no half-written files are left", file.parentFile!!.listFiles()!!.none { it.name.endsWith(".tmp") })
    }

    @Test
    fun damagedSettingsAndSyncState_areRestored() {
        val store = DataStore(folder.root)
        val chosen = AppSettings(steamIdentity = "https://steamcommunity.com/profiles/76561190000000042", dailyRefresh = "7:25")
        store.saveSettings(chosen)
        store.saveSettings(chosen)
        damage(File(folder.root, "skinclub_data/settings.json"), "zeros")
        assertEquals("07:25", store.loadSettings().dailyRefresh)
        assertTrue(store.loadSettings().steamIdentity.endsWith("0042"))

        store.save(mine)
        val meta = store.loadSyncMeta().copy(joinedEdits = mapOf("mine1.club/010926" to JoinedEditRecord(true, "2026-12-01T00:00:00Z")))
        store.saveSyncMeta(meta)
        store.saveSyncMeta(meta)
        damage(dataFile().resolveSibling("sync_meta.json"), "half")
        assertEquals("pairing and joined marks are kept", meta, store.loadSyncMeta())
    }

    @Test
    fun damagedProfileList_neverStartsAnEmptyProfile() {
        val store = DataStore(folder.root)
        store.save(mine)
        store.renameProfile(store.activeProfile().userId, "Tester")
        val id = store.activeProfile().userId
        val profiles = File(folder.root, "skinclub_data/profiles.json")
        damage(profiles, "zeros")
        val fromBackup = DataStore(folder.root)
        assertEquals(id, fromBackup.activeProfile().userId)
        assertEquals(6, fromBackup.load().items.size)
        // The backup is lost as well: the profile is found again by its saved list.
        damage(profiles, "zeros")
        damage(bak(profiles), "missing")
        val rebuilt = DataStore(folder.root)
        assertEquals(id, rebuilt.activeProfile().userId)
        assertEquals(6, rebuilt.load().items.size)
        profiles.delete()
        bak(profiles).delete()
        assertEquals(id, DataStore(folder.root).activeProfile().userId)
    }

    @Test
    fun joinMadeDuringScan_isKept() {
        val scanned = mine.copy(items = mine.items.map { it.copy(ticket = "5 / 10", lastChecked = "2026-12-29T10:00:00Z") }, lastWebSearch = null)
        val live = mine.copy(items = mine.items.map { if (it.creator == "Mine4") it.copy(joined = true, joinedAt = "2026-12-29T09:59:00Z") else it }, lastWebSearch = "2026-12-29T01:00:00Z")
        val after = ScannerEngine.applyScanResults(live, scanned)
        val joined = after.items.first { it.creator == "Mine4" }
        assertTrue(joined.joined)
        assertEquals("2026-12-29T09:59:00Z", joined.joinedAt)
        assertEquals("5 / 10", joined.ticket)
        assertEquals("2026-12-29T01:00:00Z", after.lastWebSearch)
    }

    @Test
    fun deepSearch_probesFirstThreeGiveawaysOfAMonth() {
        assertEquals(
            listOf("010127", "020127", "030127", "011226", "021226", "031226", "011126", "021126", "031126", "011026", "021026", "031026"),
            ScannerEngine.fastProbeSlugs(LocalDate.of(2026, 12, 31))
        )
    }

    @Test
    fun automaticWebSearch_runsOnceADay_onEitherDevice() {
        val now = Instant.parse("2026-12-29T12:00:00Z")
        assertTrue(ScannerEngine.webSearchDue(null, now))
        assertTrue(ScannerEngine.webSearchDue("2026-12-28T11:00:00Z", now))
        assertFalse(ScannerEngine.webSearchDue("2026-12-28T13:00:00Z", now))
        assertTrue("clock was changed", ScannerEngine.webSearchDue("2027-02-01T00:00:00Z", now))
        val phone = AppData(lastWebSearch = "2026-12-28T13:00:00Z")
        val pc = AppData(lastWebSearch = "2026-12-29T09:00:00.1234567Z")
        assertEquals(pc.lastWebSearch, SyncMerger.merge(phone, pc, emptyMap(), emptyMap()).mergedData.lastWebSearch)
        assertEquals(pc.lastWebSearch, JsonCodec.decodeAppData(JsonCodec.encodeAppData(pc, includeSyncExtras = true)).lastWebSearch)
    }

    @Test
    fun refusingSearchSite_isLeftAlone() {
        ScannerEngine.resetSources()
        val host = "search.example"
        repeat(ScannerEngine.GIVE_UP_AFTER - 1) { ScannerEngine.noteSourceAnswer(host, false) }
        assertFalse(ScannerEngine.sourceGivenUp(host))
        ScannerEngine.noteSourceAnswer(host, true)
        repeat(ScannerEngine.GIVE_UP_AFTER) { ScannerEngine.noteSourceAnswer(host, false) }
        assertTrue(ScannerEngine.sourceGivenUp(host))
        assertFalse(ScannerEngine.sourceGivenUp("t.me"))
        ScannerEngine.resetSources()
        assertFalse(ScannerEngine.sourceGivenUp(host))
    }

    @Test
    fun activityLog_keepsNewestLines_andOnlyReportsChanges() {
        ActivityLog.clear()
        repeat(2100) { ActivityLog.write("CHECK", "line $it") }
        val (version, lines) = ActivityLog.linesSince(-1)!!
        assertEquals(2000, lines.size)
        assertTrue(lines.last().endsWith("line 2099"))
        assertNull(ActivityLog.linesSince(version))
        ActivityLog.write("CHECK", "one more")
        assertTrue(ActivityLog.linesSince(version)!!.second.last().endsWith("one more"))
        assertTrue(ActivityLog.snapshot().endsWith("one more"))
        ActivityLog.clear()
    }
}
