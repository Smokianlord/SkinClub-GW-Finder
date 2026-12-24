package com.smokianlord.skinclubgwfinder.scanner

import com.smokianlord.skinclubgwfinder.model.GiveawayItem
import com.smokianlord.skinclubgwfinder.util.DateUtils
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

object ScannerQuizzes {
    const val QUIZZES_URL = "https://community.skin.club/en/quizzes"
    const val MAX_QUIZ_PAGES = 6

    private val quizCardRegex = Regex("""<article\b.*?</article>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val quizLinkRegex = Regex("""href\s*=\s*["'](https?://community\.skin\.club/[a-z-]+/quizzes/(?!page/)[^"'/?#]+)/?["']""", RegexOption.IGNORE_CASE)
    private val quizAnchorRegex = Regex("""<a\b([^>]*)>(.*?)</a>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val quizPeopleRegex = Regex("""club-giveaway-ticket-info__col[^>]*>\s*<div[^>]*>[^<]*</div>\s*<div[^>]*>\s*([0-9][0-9.,\s]*)<""", RegexOption.IGNORE_CASE)
    private val quizEndRegex = Regex("""data-countdown-ticket\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val quizClosedRegex = Regex("""club-giveaway-ticket-info--closed""", RegexOption.IGNORE_CASE)
    private val quizFirstPrizeRegex = Regex("""1st(?:\s*[-–]\s*\d+(?:st|nd|rd|th))?\s+places?\s+(.{3,90}?)\s+(?:\d+(?:st|nd|rd|th)\b|for\s+everyone|take\s+a?\s*part|step\s+1)""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    // The layout used since December 2026: "place 1 prize 1 $359 Nomad Knife Doppler Phase 1 place 1 prize 2 ...".
    private val quizPlaceOnePrizeRegex = Regex("""\bplace\s+1(?:\s*[-–]\s*\d+)?\s+prize\s+\d+\s+(.{3,120}?)\s+(?=place\s+\d+(?:\s*[-–]\s*\d+)?\s+prize\s+\d|for\s+everyone|take\s+a?\s*part|step\s+1)""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val quizPromoItemRegex = Regex("""^100\s*%\s*promo\s?code\s+""", RegexOption.IGNORE_CASE)
    private val quizEndsDateRegex = Regex("""\bends\s+(\d{4}-\d{2}-\d{2})\b""", RegexOption.IGNORE_CASE)
    private val endsDateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)

    private fun quizTitle(card: String, url: String): String {
        var title = ""
        for (a in quizAnchorRegex.findAll(card)) {
            val attrs = a.groupValues[1]
            if (!attrs.contains(url, ignoreCase = true)) continue
            if (attrs.contains("club-tag", ignoreCase = true)) continue
            val stripped = HtmlEntities.decode(Regex("""<[^>]+>""").replace(a.groupValues[2], " "))
            val clean = Regex("""\s+""").replace(stripped, " ").trim()
            if (clean.isNotEmpty()) title = clean
        }
        return title
    }

    fun parseQuizList(html: String?, nowUtc: Instant): List<GiveawayItem> {
        if (html.isNullOrEmpty()) return emptyList()
        val quizzes = ArrayList<GiveawayItem>()
        val seen = HashSet<String>()
        val nowIso = DateTimeFormatter.ISO_INSTANT.format(nowUtc)

        for (card in quizCardRegex.findAll(html)) {
            val block = card.value
            if (!block.contains("club-giveaway-ticket-info", ignoreCase = true)) continue
            val link = quizLinkRegex.find(block) ?: continue
            val url = link.groupValues[1]
            if (!seen.add(url.lowercase(Locale.ROOT))) continue

            var name = quizTitle(block, url)
            if (name.isEmpty()) {
                val slug = url.substringAfterLast('/').replace('-', ' ')
                name = slug.split(' ').filter { it.isNotEmpty() }
                    .joinToString(" ") { w -> w.replaceFirstChar { it.titlecase(Locale.US) } }
            }

            val people = quizPeopleRegex.find(block)
            val count = people?.groupValues?.get(1)?.replace(Regex("[^0-9]"), "").orEmpty()

            var live = !quizClosedRegex.containsMatchIn(block)
            var deadline = "Ended"
            var endsAt: String? = null
            val endMatch = quizEndRegex.find(block)
            val endUtc = endMatch?.let { DateUtils.parseInstantUtc(it.groupValues[1]) }
            if (endUtc != null) {
                endsAt = DateTimeFormatter.ISO_INSTANT.format(endUtc)
                if (!endUtc.isAfter(nowUtc)) {
                    live = false
                } else if (live) {
                    val localDate = endUtc.atZone(ZoneId.systemDefault()).toLocalDate()
                    deadline = DateUtils.formatDisplayDateUpper(localDate)
                }
            } else if (live) {
                deadline = "-"
            }

            quizzes.add(
                GiveawayItem(
                    creator = name.ifEmpty { "Quiz" },
                    url = url,
                    status = if (live) "active" else "ended",
                    ticket = count.ifEmpty { "-" },
                    promoCode = "-",
                    minimumDeposit = "-",
                    prizePool = "-",
                    deadline = deadline,
                    endsAt = endsAt,
                    source = "quiz",
                    lastChecked = nowIso
                )
            )
        }
        return quizzes
    }

    fun quizEndFromPage(html: String?): String? {
        if (html.isNullOrEmpty()) return null
        val exact = quizEndRegex.find(html)
        if (exact != null) {
            DateUtils.parseInstantUtc(exact.groupValues[1])?.let {
                return DateTimeFormatter.ISO_INSTANT.format(it)
            }
        }
        val flatText = ScannerParsing.htmlToText(html).replace('\n', ' ')
        val day = quizEndsDateRegex.find(flatText)
        if (day != null) {
            try {
                val ldt = LocalDateTime.parse(day.groupValues[1] + " 23:59", endsDateFmt)
                return DateTimeFormatter.ISO_INSTANT.format(ldt.toInstant(ZoneOffset.UTC))
            } catch (_: Exception) {
            }
        }
        return null
    }

    // A place can be shared ("1st - 2nd places ...") and, in the newer layout, have several prizes: all are joined.
    fun quizFirstPrize(html: String?): String {
        if (html.isNullOrEmpty()) return "-"
        val flatText = ScannerParsing.htmlToText(html).replace('\n', ' ')
        var raw = quizPlaceOnePrizeRegex.findAll(flatText).map { it.groupValues[1] }.toList()
        if (raw.isEmpty()) raw = listOfNotNull(quizFirstPrizeRegex.find(flatText)?.groupValues?.get(1))
        return raw.map { cleanQuizPrize(it) }.filter { it.isNotEmpty() }.joinToString(" + ").ifEmpty { "-" }
    }

    // Merchandise is given as "100% promocode <item>": only the item is of interest.
    private fun cleanQuizPrize(raw: String): String {
        val prize = Regex("""\s+""").replace(raw, " ").trim().trimStart('★', ' ')
        return quizPromoItemRegex.replace(prize, "")
    }

    fun tryQuizEnd(quiz: GiveawayItem?): Instant? =
        DateUtils.parseInstantUtc(quiz?.endsAt)

    fun quizTimelineOrder(a: GiveawayItem, b: GiveawayItem): Int {
        val aLive = a.status.equals("active", ignoreCase = true)
        val bLive = b.status.equals("active", ignoreCase = true)
        if (aLive != bLive) return if (aLive) -1 else 1
        val ae = tryQuizEnd(a)
        val be = tryQuizEnd(b)
        if ((ae != null) != (be != null)) return if (ae != null) -1 else 1
        var cmp = 0
        if (ae != null && be != null) {
            cmp = if (aLive) ae.compareTo(be) else be.compareTo(ae)
        }
        if (cmp == 0) cmp = a.url.compareTo(b.url, ignoreCase = true)
        return cmp
    }
}
