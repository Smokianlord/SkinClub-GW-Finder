package com.smokianlord.skinclubgwfinder.scanner

import com.smokianlord.skinclubgwfinder.model.GiveawayItem
import java.time.Duration
import java.time.Instant

/**
 * Finds your prizes in the winners lists of ended giveaways (same rules as the desktop app).
 *
 * A creator page lists people in a table. While the giveaway runs the rows are participants and
 * their tickets; once it has been drawn each row is a winner, with a link to their Steam profile
 * and the prize they won. Rows that carry a prize are wins; nothing else is.
 * Since December 2026 the table is made of <div class="club-table__row"> rows and a prize has the
 * skin's picture (club-skin-in-table) or, for free coins, the coin icon; ended pages also list
 * everyone else, without a prize.
 */
object WinCheck {
    data class Winner(
        val steamId: String?,   // SteamID64 from a /profiles/<id> link
        val vanity: String?,    // custom name from an /id/<name> link
        val nickname: String,
        val prize: String
    )

    private val tableRowRegex = Regex("""<tr\b[^>]*>(.*?)</tr>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val profileRegex = Regex("""steamcommunity\.com/(profiles|id)/([^"'/?#\s<>]+)""", RegexOption.IGNORE_CASE)
    private val nickRegex = Regex("""nick-name-el__text["'][^>]*>(.*?)</div>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val prizeTitleRegex = Regex("""prize-t-area-el-(?:main|sub)-title["'][^>]*>(.*?)</div>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val divRowRegex = Regex("""<div\b[^>]*\bclub-table__row\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val cellTextRegex = Regex("""<div\b[^>]*\bclub-text-14[^>]*>(.*?)</div>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val tagRegex = Regex("""<[^>]+>""")
    // A skin in the page's prize list: type, name and, when given, its condition ("Minimal Wear").
    private val prizeCardRegex = Regex(
        """<p\b[^>]*\bclub-h4-title\b[^>]*>(.{0,400}?)</p>\s*<h3\b[^>]*\bclub-h4-title\b[^>]*>(.{0,400}?)</h3>\s*(?:<p\b[^>]*\bclub-text-16-caps[^>]*>(.{0,200}?)</p>)?""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val conditionRegex = Regex("factory new|minimal wear|field-tested|well-worn|battle-scarred", RegexOption.IGNORE_CASE)
    private val coinsRegex = Regex("""\d[\d.,\s]*""")
    private val spacesRegex = Regex("""\s+""")
    private val steamId64Regex = Regex("""^7656\d{13}$""")
    val steamXmlId64Regex = Regex("""<steamID64>\s*(7656\d{13})\s*</steamID64>""", RegexOption.IGNORE_CASE)

    fun parseWinners(html: String?): List<Winner> {
        val current = parseDivWinners(html.orEmpty())
        if (current.isNotEmpty()) return current
        if (html.isNullOrEmpty() || !html.contains("nick-name-el", ignoreCase = true)) return emptyList()
        val winners = ArrayList<Winner>()
        for (row in tableRowRegex.findAll(html)) {
            val cells = row.groupValues[1]
            if (!cells.contains("nick-name-el", ignoreCase = true)) continue
            val titles = prizeTitleRegex.findAll(cells).map { cleanText(it.groupValues[1]) }.filter { it.isNotEmpty() }.toList()
            if (titles.isEmpty()) continue // a participant, not a winner
            winners.add(winner(profileRegex.find(cells), nickRegex.find(cells)?.let { cleanText(it.groupValues[1]) }.orEmpty(), titles))
        }
        return winners
    }

    private fun winner(profile: MatchResult?, nickname: String, titles: List<String>): Winner {
        val value = profile?.let { HtmlEntities.urlDecode(it.groupValues[2]) }
        val isProfiles = profile?.groupValues?.get(1).equals("profiles", ignoreCase = true)
        return Winner(
            steamId = if (profile != null && isProfiles) value else null,
            vanity = if (profile != null && !isProfiles) value else null,
            nickname = nickname,
            prize = formatPrize(titles)
        )
    }

    private fun parseDivWinners(html: String): List<Winner> {
        if (prizeStart(html) < 0) return emptyList()
        val winners = ArrayList<Winner>()
        val conditions = prizeConditions(html)
        val rows = divRowRegex.findAll(html).toList()
        for ((n, start) in rows.withIndex()) {
            val row = html.substring(start.range.last + 1, rows.getOrNull(n + 1)?.range?.first ?: html.length)
            val skin = prizeStart(row)
            if (skin < 0) continue // took part, won nothing
            // The prize cell ends where the next cell starts (after the last row the page goes on).
            val next = row.indexOf("club-table__cell", skin, ignoreCase = true)
            val prizeCell = row.substring(skin, if (next < 0) minOf(row.length, skin + 4000) else next)
            val titles = cellTextRegex.findAll(prizeCell).map { cleanText(it.groupValues[1]) }.filter { it.isNotEmpty() }.toList()
            // Some names have it already: "Doppler (Factory New) Phase 3".
            val condition = if (titles.size == 2 && !conditionRegex.containsMatchIn(titles[1])) conditions[skinKey(titles[0], titles[1])].orEmpty() else ""
            val before = row.substring(0, skin)
            val profile = profileRegex.find(before) ?: continue
            if (titles.isEmpty()) continue
            val nick = cellTextRegex.find(before, profile.range.first)?.let { cleanText(it.groupValues[1]) }.orEmpty()
            winners.add(winner(profile, nick, if (condition.isEmpty()) titles else titles + condition))
        }
        return winners
    }

    private fun skinKey(type: String, name: String) = "$type\n$name".lowercase()

    // The condition of each skin in the page's prize list. The winners table leaves it out. Empty when the
    // list gives none, or shows the same skin in two conditions: never a guess.
    private fun prizeConditions(html: String): Map<String, String> {
        val conditions = HashMap<String, String>()
        for (card in prizeCardRegex.findAll(html)) {
            val skin = skinKey(cleanText(card.groupValues[1]), cleanText(card.groupValues[2]))
            val condition = cleanText(card.groupValues[3])
            val known = conditions[skin]
            conditions[skin] = if (known != null && !known.equals(condition, ignoreCase = true)) "" else condition
        }
        return conditions
    }

    /** A skin you won that was saved without its condition: its page is read again, at most once a day. */
    fun conditionMissing(item: GiveawayItem, now: Instant): Boolean {
        val prize = item.wonPrize
        if (prize.isNullOrEmpty()) return false
        val read = item.resultsCheckedAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
        if (read != null && Duration.between(read, now) < Duration.ofDays(1)) return false
        return prize.split(';').any { it.contains(" | ") && !conditionRegex.containsMatchIn(it) }
    }

    // Where a prize starts: the skin's picture, or the coin icon of a "500 free coins" prize.
    private fun prizeStart(html: String): Int =
        listOf(html.indexOf("club-skin-in-table", ignoreCase = true), html.indexOf("#image-club-coin\"", ignoreCase = true))
            .filter { it >= 0 }.minOrNull() ?: -1

    /** The Steam IDs of everyone on the page, winner or not, whose name is the one you typed. */
    fun steamIdsNamed(html: String, key: String): List<String> {
        if (!key.startsWith("name:")) return emptyList()
        val rows = divRowRegex.findAll(html).toList()
        return rows.mapIndexedNotNull { n, start ->
            val row = html.substring(start.range.last + 1, rows.getOrNull(n + 1)?.range?.first ?: html.length)
            val profile = profileRegex.find(row) ?: return@mapIndexedNotNull null
            val nick = cellTextRegex.find(row, profile.range.first)?.let { cleanText(it.groupValues[1]) }.orEmpty()
            val w = winner(profile, nick, listOf(""))
            w.steamId?.takeIf { steamId64Regex.matches(it) && isWinFor(w, key) }
        }
    }

    /** "★ Talon Knife", "Fade", "Minimal Wear" -> "★ Talon Knife | Fade (Minimal Wear)"; "500", "free coins" -> "500 free coins". */
    fun formatPrize(titles: List<String>): String {
        var prize = titles[0]
        if (titles.size == 2 && coinsRegex.matches(prize)) return prize + " " + titles[1]
        if (titles.size > 1) prize += " | " + titles[1]
        if (titles.size > 2) prize += " (" + titles.drop(2).joinToString(", ") + ")"
        return prize
    }

    private fun cleanText(html: String): String =
        spacesRegex.replace(HtmlEntities.decode(tagRegex.replace(html, " ")), " ").trim()

    private fun normalizeName(name: String?): String =
        spacesRegex.replace(HtmlEntities.decode(name.orEmpty()), " ").trim().lowercase()

    /**
     * What you typed in Settings as a comparable key: "id:<SteamID64>" for a profile link or ID,
     * "vanity:<name>" for a steamcommunity.com/id/<name> link, "name:<steam name>" otherwise.
     * Empty when nothing is set.
     */
    fun identityKey(input: String?): String {
        val s = input.orEmpty().trim()
        if (s.isEmpty()) return ""
        val profile = profileRegex.find(s)
        if (profile != null) {
            val value = HtmlEntities.urlDecode(profile.groupValues[2]).trim()
            return if (profile.groupValues[1].equals("profiles", ignoreCase = true)) "id:$value" else "vanity:${value.lowercase()}"
        }
        if (steamId64Regex.matches(s)) return "id:$s"
        return "name:${normalizeName(s)}"
    }

    /**
     * The redesigned winners lists often leave out the skin's condition ("Minimal Wear"); a re-check must
     * not shorten a prize saved earlier with it.
     */
    fun keepPrizeDetail(saved: String?, found: String): String =
        if (!saved.isNullOrEmpty() && found.isNotEmpty() && saved.length > found.length && saved.startsWith(found)) saved else found

    /** Your prize: matched by what you typed, or by the Steam ID learned from a name match. */
    fun isMine(w: Winner, key: String, learnedId: String?): Boolean =
        isWinFor(w, key) || (learnedId != null && w.steamId == learnedId)

    fun identityWithLearnedId(key: String, learnedId: String?): String =
        (if (learnedId == null) key else "$key#id:$learnedId") + WIN_RULES

    // Added to the identity saved with a checked page. Changing it re-reads every winners list once:
    // "#2" since coin prizes count as wins. Same as the desktop app.
    private const val WIN_RULES = "#2"
    private val profileIdRegex = Regex("""(?:^|#)(id:7656\d{13})$""")

    /** Whose results a page's winIdentity stands for: "id:<SteamID64>" when known, otherwise what was typed. */
    fun profileOf(winIdentity: String?): String {
        val s = winIdentity.orEmpty().removeSuffix(WIN_RULES)
        return profileIdRegex.find(s)?.groupValues?.get(1) ?: s
    }

    /**
     * profileWins holds one "<profile>\t<prize>" line per Steam profile, so wins found for one profile are
     * still there after another one was set in Settings.
     */
    fun profileWin(profileWins: String?, profile: String): String =
        profileWins.orEmpty().split('\n').firstOrNull { it.startsWith("$profile\t") }?.substring(profile.length + 1).orEmpty()

    fun withProfileWin(profileWins: String?, profile: String, prize: String?): String? {
        if (profile.isEmpty() || prize.isNullOrEmpty()) return profileWins
        val kept = keepPrizeDetail(profileWin(profileWins, profile), prize)
        return (profileWins.orEmpty().split('\n').filter { it.isNotEmpty() && !it.startsWith("$profile\t") } + "$profile\t$kept").joinToString("\n")
    }

    fun joinProfileWins(a: String?, b: String?): String? {
        var out = a
        for (line in b.orEmpty().split('\n')) {
            val tab = line.indexOf('\t')
            if (tab <= 0) continue
            val profile = line.substring(0, tab)
            val mine = profileWin(out, profile)
            val theirs = line.substring(tab + 1)
            if (mine.isEmpty() || keepPrizeDetail(theirs, mine) == theirs) out = withProfileWin(out, profile, theirs)
        }
        return out
    }

    /** Shows the wins of the profile in Settings and keeps the other profile's aside. */
    fun switchProfile(item: GiveawayItem, identity: String): GiveawayItem {
        val from = profileOf(item.winIdentity)
        val to = profileOf(identity)
        // The same person: nothing saved yet, or a name whose Steam ID is known now.
        if (from.isEmpty() || from == to || identity.startsWith("$from#id:")) return item
        val wins = withProfileWin(item.profileWins, from, item.wonPrize)
        // winIdentity is not the full identity, so the page is still due until it was read.
        return item.copy(profileWins = wins, wonPrize = profileWin(wins, to), resultsCheckedAt = null, winIdentity = to)
    }

    /** The Steam ID learned earlier for this name, kept with the pages checked for it. */
    fun storedLearnedId(key: String, items: List<GiveawayItem>): String? {
        if (!key.startsWith("name:")) return null
        val prefix = "$key#id:"
        return items.asSequence().mapNotNull { it.winIdentity }.filter { it.startsWith(prefix) }
            .map { it.removePrefix(prefix).substringBefore('#') }.firstOrNull { steamId64Regex.matches(it) }
    }

    /** The Steam ID of the winners with the name you typed, only when exactly one account has it. */
    fun learnSteamId(key: String, lists: List<List<Winner>?>): String? {
        if (!key.startsWith("name:")) return null
        val ids = lists.filterNotNull().flatten()
            .filter { isWinFor(it, key) && it.steamId != null && steamId64Regex.matches(it.steamId) }
            .mapNotNull { it.steamId }.toSet()
        return ids.singleOrNull()
    }

    fun isWinFor(w: Winner, key: String): Boolean = when {
        key.startsWith("id:") -> w.steamId == key.removePrefix("id:")
        key.startsWith("vanity:") -> w.vanity.equals(key.removePrefix("vanity:"), ignoreCase = true)
        key.startsWith("name:") -> normalizeName(w.nickname) == key.removePrefix("name:")
        else -> false
    }
}
