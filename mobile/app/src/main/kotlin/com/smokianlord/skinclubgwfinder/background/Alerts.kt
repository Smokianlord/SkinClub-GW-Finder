package com.smokianlord.skinclubgwfinder.background

import android.content.Context
import com.smokianlord.skinclubgwfinder.model.AppData
import com.smokianlord.skinclubgwfinder.model.AppSettings
import com.smokianlord.skinclubgwfinder.model.GiveawayItem
import com.smokianlord.skinclubgwfinder.scanner.GiveawayInfo
import com.smokianlord.skinclubgwfinder.util.DateUtils
import com.smokianlord.skinclubgwfinder.util.NotificationHelper
import java.time.LocalDate

/** The notifications about what a check found, from the open app and from background checks. */
object Alerts {
    data class Alert(val id: Int, val title: String, val text: String)

    private fun running(data: AppData) =
        data.items.filter { !it.joined && it.status.equals("active", ignoreCase = true) && it.url.isNotBlank() }

    fun activeKeys(data: AppData): Set<String> = running(data).map { it.url }.toHashSet()

    fun wonKeys(data: AppData): Set<String> =
        data.items.filter { !it.wonPrize.isNullOrEmpty() && it.url.isNotBlank() }.map { it.url }.toHashSet()

    fun newWins(data: AppData, before: Set<String>): Alert? {
        val wins = data.items.filter { !it.wonPrize.isNullOrEmpty() && it.url.isNotBlank() && it.url !in before }
        if (wins.isEmpty()) return null
        return Alert(1003, if (wins.size == 1) "You won a prize!" else "You won ${wins.size} prizes!", GiveawayInfo.latestPrize(wins))
    }

    fun newGiveaways(data: AppData, before: Set<String>): Alert? {
        val fresh = running(data).filter { it.url !in before }
        if (fresh.isEmpty()) return null
        return Alert(1001, if (fresh.size == 1) "New giveaway" else "${fresh.size} new giveaways", names(fresh) + if (fresh.size > 4) " and more" else "")
    }

    /** Running giveaways that end today and were not announced yet. */
    fun endingToday(data: AppData, today: LocalDate, told: Set<String>): List<GiveawayItem> =
        running(data).filter { DateUtils.parseLocalDate(it.deadline) == today && it.url !in told }

    fun ending(items: List<GiveawayItem>): Alert? =
        if (items.isEmpty()) null
        else Alert(1002, if (items.size == 1) "Giveaway ends today" else "${items.size} giveaways end today", names(items))

    private fun names(items: List<GiveawayItem>) = items.take(4).joinToString(", ") { it.creator }

    /** A new win is always announced, whoever started the check. */
    fun showWins(context: Context, settings: AppSettings, data: AppData, before: Set<String>) {
        if (settings.notifications) newWins(data, before)?.let { show(context, it) }
    }

    /** Only for automatic checks: after a tap on Refresh you are already looking at the result. */
    fun showChanges(context: Context, settings: AppSettings, data: AppData, before: Set<String>) {
        if (!settings.notifications) return
        newGiveaways(data, before)?.let { show(context, it); return }
        // Kept on the phone: background checks start fresh each time and would announce the same ones again.
        val prefs = context.getSharedPreferences("alerts", Context.MODE_PRIVATE)
        val today = LocalDate.now()
        val told = if (prefs.getString("endingDay", null) == today.toString()) prefs.getStringSet("ending", null).orEmpty() else emptySet()
        val ending = endingToday(data, today, told)
        ending(ending)?.let {
            prefs.edit().putString("endingDay", today.toString()).putStringSet("ending", told + ending.map { e -> e.url }).apply()
            show(context, it)
        }
    }

    private fun show(context: Context, alert: Alert) = NotificationHelper.showAlert(context, alert.id, alert.title, alert.text)
}
