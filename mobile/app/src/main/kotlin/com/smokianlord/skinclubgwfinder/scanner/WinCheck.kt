package com.smokianlord.skinclubgwfinder.scanner

/**
 * Finds your prizes in the winners lists of ended giveaways (same rules as the desktop app).
 *
 * A creator page lists people in a table. While the giveaway runs the rows are participants and
 * their tickets; once it has been drawn each row is a winner, with a link to their Steam profile
 * and the prize they won. Rows that carry a prize are wins; nothing else is.
 * Since December 2026 the table is made of <div class="club-table__row"> rows and a prize has the
 * skin's picture (club-skin-in-table); ended pages also list everyone else, without a prize.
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
        if (!html.contains("club-skin-in-table", ignoreCase = true)) return emptyList()
        val winners = ArrayList<Winner>()
        val rows = divRowRegex.findAll(html).toList()
        for ((n, start) in rows.withIndex()) {
            val row = html.substring(start.range.last + 1, rows.getOrNull(n + 1)?.range?.first ?: html.length)
            val skin = row.indexOf("club-skin-in-table", ignoreCase = true)
            if (skin < 0) continue // took part, won nothing
            // The prize cell ends where the next cell starts (after the last row the page goes on).
            val next = row.indexOf("club-table__cell", skin, ignoreCase = true)
            val prizeCell = row.substring(skin, if (next < 0) minOf(row.length, skin + 4000) else next)
            val titles = cellTextRegex.findAll(prizeCell).map { cleanText(it.groupValues[1]) }.filter { it.isNotEmpty() }.toList()
            val before = row.substring(0, skin)
            val profile = profileRegex.find(before) ?: continue
            if (titles.isEmpty()) continue
            val nick = cellTextRegex.find(before, profile.range.first)?.let { cleanText(it.groupValues[1]) }.orEmpty()
            winners.add(winner(profile, nick, titles))
        }
        return winners
    }

    /** "★ Talon Knife", "Fade", "Minimal Wear" -> "★ Talon Knife | Fade (Minimal Wear)". */
    fun formatPrize(titles: List<String>): String {
        var prize = titles[0]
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

    fun isWinFor(w: Winner, key: String): Boolean = when {
        key.startsWith("id:") -> w.steamId == key.removePrefix("id:")
        key.startsWith("vanity:") -> w.vanity.equals(key.removePrefix("vanity:"), ignoreCase = true)
        key.startsWith("name:") -> normalizeName(w.nickname) == key.removePrefix("name:")
        else -> false
    }
}
