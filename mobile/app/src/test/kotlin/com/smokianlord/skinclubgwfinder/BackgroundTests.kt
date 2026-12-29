package com.smokianlord.skinclubgwfinder

import com.smokianlord.skinclubgwfinder.background.Alerts
import com.smokianlord.skinclubgwfinder.background.DailyRefresh
import com.smokianlord.skinclubgwfinder.background.ListGuard
import com.smokianlord.skinclubgwfinder.data.JsonCodec
import com.smokianlord.skinclubgwfinder.model.AppData
import com.smokianlord.skinclubgwfinder.model.AppSettings
import com.smokianlord.skinclubgwfinder.model.GiveawayItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class BackgroundTests {
    @Test
    fun aBackgroundCheckNeverOverwritesTheOpenApp() = runTest {
        val guard = ListGuard()
        var list = "saved"

        val quiet = guard.startCheck()!!
        guard.background(quiet) { list = "found in the background" }
        assertEquals("found in the background", list)

        // Opened while a check runs: the check saves nothing.
        val late = guard.startCheck()!!
        guard.appOpened()
        assertNull(guard.startCheck())
        assertNull(guard.background(late) { list = "old results" })
        list = "joined in the app"
        // Also when the app was closed again before the check ended.
        guard.appClosed()
        assertNull(guard.background(late) { list = "old results" })
        assertEquals("joined in the app", list)
        assertEquals("ok", guard.background(guard.startCheck()!!) { "ok" })
    }

    @Test
    fun theAppWaitsForASaveInProgress() = runTest {
        val guard = ListGuard()
        val finishSave = CompletableDeferred<Unit>()
        var list = "old"
        val check = guard.startCheck()!!
        val save = launch { guard.background(check) { finishSave.await(); list = "new" } }
        yield()
        guard.appOpened()
        val read = async { guard.appLoads { list } }
        yield()
        assertFalse(read.isCompleted)
        finishSave.complete(Unit)
        assertEquals("new", read.await())
        save.join()
    }

    @Test
    fun alertsSayWhatIsNew() {
        fun item(n: Int, status: String = "active", deadline: String = "-", won: String? = null, joined: Boolean = false) =
            GiveawayItem(creator = "C$n", url = "https://c$n.club/011226/", status = status, deadline = deadline, wonPrize = won, joined = joined)
        val before = AppData(items = listOf(item(1), item(2, "ended", won = "AWP | Fade (Factory New)")))
        val after = AppData(items = before.items + item(3) + item(4, joined = true) + item(5, "ended", won = "AK-47 | Redline (Minimal Wear)"))
        assertEquals(Alerts.Alert(1001, "New giveaway", "C3"), Alerts.newGiveaways(after, Alerts.activeKeys(before)))
        assertEquals(Alerts.Alert(1003, "You won a prize!", "AK-47 | Redline (Minimal Wear)"), Alerts.newWins(after, Alerts.wonKeys(before)))
        assertNull(Alerts.newGiveaways(after, Alerts.activeKeys(after)))
        assertNull(Alerts.newWins(after, Alerts.wonKeys(after)))
        val many = AppData(items = (1..6).map { item(it) })
        assertEquals(Alerts.Alert(1001, "6 new giveaways", "C1, C2, C3, C4 and more"), Alerts.newGiveaways(many, emptySet()))

        val today = LocalDate.of(2026, 12, 29)
        val ends = AppData(items = listOf(item(1, deadline = "2026-12-29"), item(2, deadline = "2026-12-30"), item(3, deadline = "2026-12-29", joined = true)))
        val ending = Alerts.endingToday(ends, today, emptySet())
        assertEquals(Alerts.Alert(1002, "Giveaway ends today", "C1"), Alerts.ending(ending))
        assertNull(Alerts.ending(Alerts.endingToday(ends, today, ending.map { it.url }.toSet())))
    }

    @Test
    fun theDailyRefresh_isDueOnceADay_atSixInThePhonesTimeZone() {
        val dhaka = ZoneId.of("Asia/Dhaka")
        fun at(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, dhaka)
        fun due(last: ZonedDateTime?, now: ZonedDateTime) = DailyRefresh.due(last?.toInstant()?.toString(), "06:00", now)

        assertTrue(due(at(28, 20), at(29, 6)))
        assertFalse(due(at(28, 20), at(29, 5, 59)))
        assertFalse("done for today", due(at(29, 6, 1), at(29, 23)))
        assertTrue("again the next day", due(at(29, 6, 1), at(30, 6)))
        assertTrue("the phone was off at six", due(at(28, 6, 1), at(29, 11)))
        assertTrue("never refreshed", due(null, at(29, 3)))
        assertTrue("the clock was changed", due(at(31, 9), at(29, 9)))

        assertEquals(at(29, 6), DailyRefresh.next("06:00", at(29, 5, 59)))
        assertEquals(at(30, 6), DailyRefresh.next("06:00", at(29, 6)))
        assertEquals("06:00", at(30, 6).toInstant().atZone(dhaka).toLocalTime().toString())
        assertEquals("00:00Z", DailyRefresh.next("06:00", at(29, 5)).withZoneSameInstant(ZoneId.of("Z")).toOffsetDateTime().toOffsetTime().toString())
    }

    @Test
    fun theRefreshTime_isReadForgivingly() {
        assertEquals(listOf("06:00", "06:30", "21:05", "06:00"), listOf("6", "6.30", "21:05", " 06:00 ").map { DailyRefresh.parse(it).toString() })
        assertTrue(listOf("", "24:00", "6:75", "six", "6:5").all { DailyRefresh.parse(it) == null })
        assertEquals("06:00", AppSettings(dailyRefresh = "nonsense").normalized().dailyRefresh)
        assertEquals("the hourly Deep Search is not on by itself", 0, AppSettings().autoDeepSearchMinutes)
    }

    @Test
    fun backgroundChecksAreOffUntilTurnedOn_andTheSettingIsKept() {
        assertFalse(AppSettings().backgroundChecks)
        assertFalse(JsonCodec.decodeSettings("{\"RefreshMinutes\":10}").backgroundChecks)
        assertTrue(JsonCodec.decodeSettings(JsonCodec.encodeSettings(AppSettings(backgroundChecks = true))).backgroundChecks)
    }
}
