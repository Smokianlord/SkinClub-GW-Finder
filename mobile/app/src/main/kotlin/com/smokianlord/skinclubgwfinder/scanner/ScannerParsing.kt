package com.smokianlord.skinclubgwfinder.scanner

import com.smokianlord.skinclubgwfinder.model.GiveawayItem
import com.smokianlord.skinclubgwfinder.model.ParseResult
import com.smokianlord.skinclubgwfinder.util.DateUtils
import java.math.BigDecimal
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

object ScannerParsing {
    val directUrlRegex = Regex(
        """https?://(?:www\.)?([a-z0-9-]+\.club)/(\d{6})/?(?:\?[^\s"'<>\\]*)?""",
        RegexOption.IGNORE_CASE
    )

    private val blockBreakRegex = Regex("""<(?:br|/p|/div|/li|/tr|/h[1-6])\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val scriptTagRegex = Regex("""<script\b[^>]*>.*?</script>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val styleTagRegex = Regex("""<style\b[^>]*>.*?</style>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val anyTagRegex = Regex("""<[^>]+>""")
    private val spacesRegex = Regex("""[ \t]+""")
    private val blankLinesRegex = Regex("""\n\s*\n+""")

    private const val TICKET_LABELS =
        """tickets?\s*(?:left|remaining|restantes)?|(?:boletos|entradas|ingressos|participaciones)\s+(?:restantes|disponibles)|tickets?\s+disponibles|bilhetes?\s+(?:restantes|dispon[ií]veis)|""" +
        """v[eé]\s*(?:c[oò]n\s+l[aạ]i|con\s+lai)|التذاكر\s+المتبقية|kalan\s+bilet(?:ler)?|bilet(?:ler)?\s+kalan|""" +
        """billets?\s+restants|verbleibende\s+tickets|biglietti\s+rimanenti|pozosta[łl]e\s+bilety|осталось\s+билетов|билет(?:ов|ы)?\s+осталось"""

    private val ticketLineRegex = Regex(
        """^[ \t]*(?:${TICKET_LABELS.replace("\\s", "[ \\t]")})[ \t]*[:\-]?[ \t]*([\d.,]+)[ \t]*/[ \t]*([\d.,]+)[ \t]*$""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)
    )
    private val ticketFallbackRegex = Regex(
        """(?:$TICKET_LABELS)\s*[:\-]?\s*([\d.,]+)\s*/\s*([\d.,]+)""",
        RegexOption.IGNORE_CASE
    )
    private val ticketGenericRegex = Regex(
        """^[ \t]*[^\d\r\n:/${'$'}€£]{3,40}:[ \t]*([\d.,]+)[ \t]*/[ \t]*([\d.,]+)[ \t]*$""",
        RegexOption.MULTILINE
    )

    // The page design used since December 2026 (the desktop app reads it the same way). Its values sit in
    // labelled boxes, so they are read by their place and not by the label's wording, which differs per language:
    // <span class="club-metadata__label">boletos restantes</span> <strong class="club-metadata__value">792/1000</strong>
    private val metadataRegex = Regex(
        """club-metadata__label["'][^>]*>([^<]*)</span>\s*<\w+\b([^>]*\bclub-metadata__value\b[^>]*)>([^<]*)<""",
        RegexOption.IGNORE_CASE
    )
    private val metadataTicketRegex = Regex("""^([\d.,]+)\s*/\s*([\d.,]+)$""")
    private val metadataCountRegex = Regex("""^\d{1,3}(?:[.,\s]?\d{3})*$""")
    // data-countdown-short="2027-01-07T23:58:00+00:00": the exact end.
    private val metadataCountdownRegex = Regex("""data-countdown-short\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    // The status tag: "live", "red" (closed) or "comming" (the site's spelling: not started yet).
    private val statusTagRegex = Regex("""club-tag--status-([a-z]+)""", RegexOption.IGNORE_CASE)
    private val prizeLabelRegex = Regex(
        """club-label__text["'][^>]*>[^<]*?((?:US)?[$]\s*[0-9][0-9,.]*|[0-9][0-9,.]*\s*(?:[$]|USD))[^<]*<""",
        RegexOption.IGNORE_CASE
    )

    private val completeDateRegex = Regex(
        """data-giveaway-complete-date\s*=\s*["']\s*(\d{1,2})[./-](\d{1,2})[./-](\d{4})\s*["']""",
        RegexOption.IGNORE_CASE
    )
    // Countdown labels in the languages creator pages use (the desktop app has the same list).
    // A page whose label was missing here (Arabic, on maherco.club) could never be read as ended.
    private const val DEADLINE_LABELS =
        """time\s+to\s+completion|time\s+remaining|remaining\s+time|tiempo\s+restante|tempo\s+restante|""" +
        """th(?:ờ|o)i\s+gian\s+c(?:ò|o)n\s+l(?:ạ|a)i|deadline|ends?\s+in|ending\s+in|""" +
        """الوقت\s+المتبقي(?:\s+حتى\s+النهاية)?|(?:bitişe\s+|bitime\s+)?kalan\s+s[üu]re|temps\s+restant|""" +
        """verbleibende\s+zeit|restzeit|tempo\s+rimanente|pozosta[łl]y\s+czas|осталось\s+времени|оставшееся\s+время"""

    private val deadlineLineRegex = Regex(
        """^[ \t]*(?:${DEADLINE_LABELS.replace("\\s", "[ \\t]")})[ \t]*[:\-]?[ \t]*([^|\r\n]{0,80})[ \t]*$""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)
    )

    // The label on its own line and the value ("46", "END", "النهاية", ...) on the next one.
    private val deadlineNextLineRegex = Regex(
        """^[ \t]*(?:${DEADLINE_LABELS.replace("\\s", "[ \\t]")})[ \t]*[:\-]?[ \t]*\r?\n(?:[ \t]*\r?\n)?[ \t]*([^|\r\n]{1,80})""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)
    )
    private val exactEndedValueRegex = Regex(
        """^\s*(?:end|ended|fin|fim|finished|k[eế]t\s*th[uú]c|ket\s*thuc|cerrado|cerrada|terminado|terminada|finalizado|finalizada|encerrado|encerrada|acabou|conclu[ií]do|conclu[ií]da|termin[eé]e?|beendet|ende|bitti|[bB][iİıI][tT][iİıI][sşSŞ]|sona\s+erdi|zako[nń]czon[ey]|завершен[оа]?|завершён|окончен[оа]?|конец|النهاية|انتهى|انتهت|منتهي)\s*[.!]*\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val countdownUnitRegex = Regex(
        """(\d+(?:[.,]\d+)?)\s*(days?|d[ií]as?|dias?|d|hours?|hrs?|horas?|h|minutes?|mins?|minutos?|m|seconds?|secs?|segundos?|s)\b""",
        RegexOption.IGNORE_CASE
    )
    private val countdownClockRegex = Regex(
        """^\s*(?:(\d+)\s*[: ]\s*)?(\d{1,2}):(\d{2}):(\d{2})\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val hiddenAbsoluteDeadlineRegex = Regex(
        """(?:end(?:[-_ ]?(?:date|time|at))?|endsAt|endDate|deadline|expires?(?:[-_ ]?(?:date|time|at))?|finish(?:[-_ ]?(?:date|time|at))?|data-end(?:[-_](?:date|time|at))?)\s*[^0-9]{0,18}([0-9]{4}-[0-9]{2}-[0-9]{2}(?:[T ][0-9]{2}:[0-9]{2}(?::[0-9]{2})?(?:\.[0-9]+)?(?:Z|[+\-][0-9]{2}:?[0-9]{2})?)?)""",
        RegexOption.IGNORE_CASE
    )
    private val hiddenUnixDeadlineRegex = Regex(
        """(?:end(?:[-_ ]?(?:time|at))?|deadline|expires?(?:[-_ ]?(?:time|at))?|finish(?:[-_ ]?(?:time|at))?|data-end(?:[-_](?:time|at))?)\s*[^0-9]{0,18}([0-9]{10,13})""",
        RegexOption.IGNORE_CASE
    )
    private val remainingSecondsRegex = Regex(
        """(?:timeRemaining|remainingTime|secondsLeft|seconds_left|time_left|timeLeft)\s*[^0-9]{0,18}([0-9]{1,8})""",
        RegexOption.IGNORE_CASE
    )
    private val remainingHoursRegex = Regex(
        """(?:hoursRemaining|remainingHours|hoursLeft|hours_left|remaining_hours|timeToCompletionHours|time_to_completion_hours|hoursToCompletion|completionHours|completion_hours|timeToCompletion|time_to_completion|remainingTimeHours|timeRemainingHours|hoursUntilEnd|hours_until_end|hoursToEnd|hours_to_end|endInHours|end_in_hours)\s*["']?\s*[:=]\s*["']?\s*([0-9]+(?:[.,][0-9]+)?)""",
        RegexOption.IGNORE_CASE
    )
    private val remainingHoursNearLabelRegex = Regex(
        """(?:time\s*to\s*completion|time\s*remaining|remaining\s*time|ends?\s*in|deadline|completion)[^0-9]{0,120}([0-9]+(?:[.,][0-9]+)?)\s*(?:hours?|hrs?|hr|h)\b""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val remainingBareHoursNearLabelRegex = Regex(
        """(?:time\s*to\s*completion|timeToCompletion|time_to_completion|remainingHours|hoursRemaining|hoursLeft|hours_left|hoursToCompletion|completionHours|hoursUntilEnd|hoursToEnd|endInHours)[^0-9]{0,80}([0-9]+(?:[.,][0-9]+)?)""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val deadlineNextValueRegex = Regex(
        """(?:time[ \t]+to[ \t]+completion|time[ \t]+remaining|deadline|ends?[ \t]+in|ending[ \t]+in)[ \t]*[:\-]?[ \t]*(?:\r?\n[ \t]*){0,2}(END|ENDED|[0-9]+(?:[.,][0-9]+)?(?:[ \t]*(?:days?|d|hours?|hrs?|h|minutes?|mins?|m|seconds?|secs?|s))?(?:[ \t]+[0-9]+(?:[.,][0-9]+)?[ \t]*(?:days?|d|hours?|hrs?|h|minutes?|mins?|m|seconds?|secs?|s))*|[0-9]{1,3}:[0-9]{2}(?::[0-9]{2})?)""",
        RegexOption.IGNORE_CASE
    )
    private val visibleCompletionTimerRegex = Regex(
        """time\s*to\s*completion\s*:?\s*([0-9]+(?:[.,][0-9]+)?)\s*(?:hours?|hrs?|hr|h)\s*(?:([0-9]+(?:[.,][0-9]+)?)\s*(?:minutes?|mins?|min|m)\s*)?(?:([0-9]+(?:[.,][0-9]+)?)\s*(?:seconds?|secs?|sec|s))?""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    private val datedEntryCodeRegex = Regex(
        """(?<![A-Za-z0-9_-])LP-[A-Za-z0-9]+(?:[-_][A-Za-z0-9]+)*-\d{5,6}(?![A-Za-z0-9_-])""",
        RegexOption.IGNORE_CASE
    )
    private val promoQueryRegex = Regex(
        """(?:utm_promo|promo_code|promocode)\s*=\s*([A-Za-z0-9][A-Za-z0-9_\-]{2,63})""",
        RegexOption.IGNORE_CASE
    )
    private val participationStepRegex = Regex(
        """(?:replenish|top[ \t-]*up|deposit|recharge)[\s\S]{0,120}?(?:balance|account)?[\s\S]{0,60}?(?:from|minimum(?:\s+deposit)?(?:\s+of)?|at\s+least)\s*((?:[${'$'}€£]\s*)?[0-9]+(?:[.,][0-9]{1,2})?\s*(?:USD|EUR|GBP|USDT|RUB|PLN|BRL|ARS|UAH|BDT)?|[0-9]+(?:[.,][0-9]{1,2})?\s*[${'$'}€£])[\s\S]{0,100}?(?:promo(?:tional)?[\s_\-]*code|promocode|c[oó]digo\s*(?:promocional|promo)?)[ \t:=-]*([A-Za-z0-9][A-Za-z0-9_\-]{2,63})""",
        RegexOption.IGNORE_CASE
    )
    private val promoCodeRegex = Regex(
        """(?:promo(?:tional)?[\s_\-]*code|promocode|special[\s_\-]*code|code[\s_\-]*promo|c[oó]digo\s*(?:promocional|promo)?|use\s+(?:promo[\s_\-]*)?code|enter\s+(?:promo[\s_\-]*)?code)\s*(?:(?:for\s+participation|to\s+participate|for\s+the\s+giveaway)\s*)?(?:[:#=\-]|\bis\b)?\s*["']?([A-Za-z0-9][A-Za-z0-9_\-]{1,63})""",
        RegexOption.IGNORE_CASE
    )
    private val minimumDepositRegex = Regex(
        """(?:(?:minimum|min\.?)[\s_\-]*(?:deposit(?:[\s_\-]+amount)?|top[\s_\-]*up(?:[\s_\-]+amount)?|recharge(?:[\s_\-]+amount)?|amount)|deposit[\s_\-]+(?:minimum|min\.?))\s*[:=\-]?\s*((?:[${'$'}€£]\s*)?[0-9]+(?:[.,][0-9]{1,2})?\s*(?:USD|EUR|GBP|USDT|RUB|PLN|BRL|ARS|UAH|BDT)?|[0-9]+(?:[.,][0-9]{1,2})?\s*[${'$'}€£])""",
        RegexOption.IGNORE_CASE
    )
    private val participationDepositRegex = Regex(
        """(?:from|starting\s+from)\s*((?:[${'$'}€£]\s*)?[0-9]+(?:[.,][0-9]{1,2})?\s*(?:USD|EUR|GBP|USDT|RUB|PLN|BRL|ARS|UAH|BDT)?|[0-9]+(?:[.,][0-9]{1,2})?\s*[${'$'}€£])\s*(?:with|using)\s+(?:a\s+)?promo\s*code""",
        RegexOption.IGNORE_CASE
    )
    private val jsonMinimumDepositRegex = Regex(
        """["']?(?:minimumDeposit|minimum_deposit|minDeposit|min_deposit|depositMinimum|deposit_minimum|minimumTopup|minimum_topup|minTopup|min_topup|minRecharge|minimumRecharge)["']?\s*[:=]\s*["']?\s*((?:[${'$'}€£]\s*)?[0-9]+(?:[.,][0-9]{1,2})?\s*(?:USD|EUR|GBP|USDT|RUB|PLN|BRL|ARS|UAH|BDT)?|[0-9]+(?:[.,][0-9]{1,2})?\s*[${'$'}€£])""",
        RegexOption.IGNORE_CASE
    )
    private val flexibleDepositBeforePromoRegex = Regex(
        """(?:replenish|top[ \t-]*up|deposit|recharge|add\s+funds|fund\s+(?:your\s+)?balance)[\s\S]{0,180}?(?:from|starting\s+from|at\s+least|minimum(?:\s+of)?|more\s+than|over)?\s*((?:[${'$'}€£]\s*)?[0-9]+(?:[.,][0-9]{1,2})?\s*(?:USD|EUR|GBP|USDT|RUB|PLN|BRL|ARS|UAH|BDT)?|[0-9]+(?:[.,][0-9]{1,2})?\s*[${'$'}€£])[\s\S]{0,180}?(?:promo(?:tional)?[\s_\-]*code|promocode|c[oó]digo)""",
        RegexOption.IGNORE_CASE
    )
    private val flexiblePromoBeforeDepositRegex = Regex(
        """(?:promo(?:tional)?[\s_\-]*code|promocode|c[oó]digo)[\s\S]{0,180}?(?:replenish|top[ \t-]*up|deposit|recharge|add\s+funds|fund\s+(?:your\s+)?balance)[\s\S]{0,120}?(?:from|starting\s+from|at\s+least|minimum(?:\s+of)?|more\s+than|over)?\s*((?:[${'$'}€£]\s*)?[0-9]+(?:[.,][0-9]{1,2})?\s*(?:USD|EUR|GBP|USDT|RUB|PLN|BRL|ARS|UAH|BDT)?|[0-9]+(?:[.,][0-9]{1,2})?\s*[${'$'}€£])""",
        RegexOption.IGNORE_CASE
    )
    private val depositContextRegex = Regex(
        """replenish|refill|top[ \t-]*up|deposit|recharge|balance|add\s+(?:funds|money)|fund\s+(?:your\s+)?balance|load\s+(?:your\s+)?balance|recarg(?:a|ar|ue)|saldo|dep[oó]sito|depositar|ingres(?:a|ar)|recarregar|carregar\s+saldo|recharg(?:e|er)|solde|einzahl(?:en|ung)|guthaben|bakiye|y[üu]kle|yat[ıi]r|رصيد|إيداع|ايداع|شحن|اشحن|пополн|депозит|баланс|เติมเงิน|ฝากเงิน""",
        RegexOption.IGNORE_CASE
    )
    private val moneyAmountRegex = Regex(
        """(?:(?:US|CA|AU)?[${'$'}€£]\s*[0-9]+(?:[.,][0-9]{1,2})?|[0-9]+(?:[.,][0-9]{1,2})?\s*(?:US[${'$'}]|CA[${'$'}]|AU[${'$'}]|[${'$'}€£]|USD|EUR|GBP|USDT|RUB|PLN|BRL|ARS|UAH|BDT|دولار|долл))""",
        RegexOption.IGNORE_CASE
    )

    private val prizePoolMarkupRegex = Regex(
        """class\s*=\s*["'][^"']*\bred-label_small\b[^"']*["'][^>]*>[^<]{1,80}</p>\s*<p\b[^>]*class\s*=\s*["'][^"']*\bred-label\b[^"']*["'][^>]*>\s*([^<]{1,40}?)\s*</""",
        RegexOption.IGNORE_CASE
    )
    private val prizePoolTextRegex = Regex(
        """(?:total\s+)?prize\s+pool\s*[:\-]?\s*((?:US)?\${'$'}?\s*[0-9][0-9,.]*|[0-9][0-9,.]*\s*(?:\${'$'}|USD))""".replace("\${'$'}", "\\$"),
        RegexOption.IGNORE_CASE
    )
    private val amountNumberRegex = Regex("""[0-9]+(?:[.,][0-9]+)?""")
    private val otherCurrencyRegex = Regex("""€|£|₺|R\${'$'}|\b(?:EUR|GBP|RUB|PLN|BRL|ARS|UAH|BDT|TRY)\b""".replace("\${'$'}", "\\$"), RegexOption.IGNORE_CASE)
    private val ticketPairRegex = Regex("""^\s*([0-9,.]+)\s*/\s*([0-9,.]+)\s*$""")
    private val depositNumberRegex = Regex("""[0-9]+(?:[.,][0-9]+)?""")
    private val discountBeforeRegex = Regex("""discount\s+promo|special\s+(?:bonus|prize)""", RegexOption.IGNORE_CASE)
    private val structuredCodeRegex = Regex("""[0-9_\-]""")
    private val validPromoRegex = Regex("""^[A-Za-z0-9][A-Za-z0-9_\-]{2,63}$""")
    private val amountNearPromoRegex = Regex(
        """(?:from|starting\s+from|at\s+least|minimum(?:\s+deposit)?(?:\s+of)?|more\s+than|over|for|by)\s*((?:US[${'$'}]|CA[${'$'}]|AU[${'$'}]|[${'$'}€£])?\s*[0-9]+(?:[.,][0-9]{1,2})?\s*(?:USD|EUR|GBP|USDT|RUB|PLN|BRL|ARS|UAH|BDT|[${'$'}€£])?)""",
        RegexOption.IGNORE_CASE
    )
    private val timeToCompletionLabelRegex = Regex("""time\s*to\s*completion""", RegexOption.IGNORE_CASE)
    val staticGiveawaySignalRegex = Regex(
        """tickets?\s*(?:left|remaining)[^0-9]{0,40}[0-9]+\s*/\s*[0-9]+|time\s*to\s*completion""",
        RegexOption.IGNORE_CASE
    )

    private val invalidPromoWords = setOf(
        "GET", "CODE", "PROMO", "PROMOCODE", "SPECIAL", "COPY", "HERE", "USE", "ENTER",
        "FOR", "WITH", "USING", "THE", "EVERY", "SKIN", "CLUB", "BONUS", "PRIZE", "POOL", "DISCOUNT"
    )

    fun htmlToText(html: String?): String {
        if (html.isNullOrEmpty()) return ""
        var s = blockBreakRegex.replace(html, "\n")
        s = scriptTagRegex.replace(s, " ")
        s = styleTagRegex.replace(s, " ")
        s = anyTagRegex.replace(s, " ")
        s = HtmlEntities.decode(s)
        s = s.replace("\r", "")
        s = spacesRegex.replace(s, " ")
        s = blankLinesRegex.replace(s, "\n")
        return s.trim()
    }

    private fun parseIntDigits(s: String?): Int? {
        if (s == null) return null
        val digits = s.replace(Regex("[^0-9]"), "")
        return digits.toIntOrNull()
    }

    private fun tryParseCountdownSeconds(raw: String?): Double? {
        if (raw.isNullOrBlank()) return null
        val s = raw.trim().lowercase(Locale.ROOT)
        var totalSeconds = 0.0
        var found = false

        for (m in countdownUnitRegex.findAll(s)) {
            val value = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: continue
            val unit = m.groupValues[2].lowercase(Locale.ROOT)
            when {
                unit.startsWith("day") || unit == "dia" || unit == "dias" || unit == "día" || unit == "días" || unit == "d" ->
                    totalSeconds += value * 86400.0
                unit.startsWith("h") || unit.startsWith("hora") ->
                    totalSeconds += value * 3600.0
                unit.startsWith("m") || unit.startsWith("min") ->
                    totalSeconds += value * 60.0
                unit.startsWith("s") || unit.startsWith("seg") ->
                    totalSeconds += value
            }
            found = true
        }

        val withoutUnits = countdownUnitRegex.replace(s, " ").trim()
        val clock = countdownClockRegex.matchEntire(withoutUnits)
        if (clock != null) {
            val a = clock.groupValues[1].toIntOrNull() ?: 0
            val b = clock.groupValues[2].toIntOrNull() ?: 0
            val c = clock.groupValues[3].toIntOrNull() ?: 0
            val d = clock.groupValues[4].toIntOrNull() ?: 0
            totalSeconds += if (clock.groupValues[1].isNotEmpty()) {
                a * 86400.0 + b * 3600.0 + c * 60.0 + d
            } else {
                b * 3600.0 + c * 60.0 + d
            }
            found = true
        }

        return if (found && totalSeconds >= 0) totalSeconds else null
    }

    private fun tryParseHoursNumber(raw: String?): Double? {
        if (raw.isNullOrBlank()) return null
        val parsed = raw.trim().replace(',', '.').toDoubleOrNull() ?: return null
        if (parsed < 0.0 || parsed > 17568.0) return null
        return parsed
    }

    private fun deadlineFromHours(hours: Double): String {
        val end = LocalDateTime.now().plusSeconds((hours * 3600.0).toLong())
        return DateUtils.formatDisplayDateUpper(end.toLocalDate())
    }

    fun deadlineFromRenderedCompletionText(text: String?): String {
        if (text.isNullOrBlank()) return "-"
        val decoded = HtmlEntities.decode(text).replace('\u00A0', ' ')
        val match = visibleCompletionTimerRegex.find(decoded) ?: return "-"
        val hours = match.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return "-"
        val minutes = match.groupValues[2].ifEmpty { "0" }.replace(',', '.').toDoubleOrNull() ?: 0.0
        val seconds = match.groupValues[3].ifEmpty { "0" }.replace(',', '.').toDoubleOrNull() ?: 0.0
        if (hours < 0 || hours > 17568 || minutes < 0 || minutes >= 60 || seconds < 0 || seconds >= 60) return "-"
        val totalSec = (hours * 3600.0 + minutes * 60.0 + seconds).toLong()
        val end = LocalDateTime.now().plusSeconds(totalSec)
        return DateUtils.formatDisplayDateUpper(end.toLocalDate())
    }

    private fun deadlineFromRawHtml(html: String?): String {
        if (html.isNullOrBlank()) return "-"
        val decoded = HtmlEntities.decode(html)
        val hoursMatch = remainingHoursRegex.find(decoded)
            ?: remainingHoursNearLabelRegex.find(decoded)
            ?: remainingBareHoursNearLabelRegex.find(decoded)
        if (hoursMatch != null) {
            val hours = tryParseHoursNumber(hoursMatch.groupValues[1])
            if (hours != null) return deadlineFromHours(hours)
        }
        return "-"
    }

    fun deadlineFromVisibleText(text: String?): String {
        if (text.isNullOrBlank()) return "-"
        for (match in deadlineLineRegex.findAll(text)) {
            val raw = Regex("""\s+""").replace(match.groupValues[1], " ").trim().trim(' ', ':', '|')
            if (raw.isEmpty() || raw == "-") continue
            if (exactEndedValueRegex.matches(raw)) return "Ended"
            val converted = deadlineAsDate(raw)
            if (converted != "-") return converted
        }
        val next = deadlineNextValueRegex.find(text)
        if (next != null) {
            val raw = Regex("""\s+""").replace(next.groupValues[1], " ").trim()
            if (exactEndedValueRegex.matches(raw)) return "Ended"
            val converted = deadlineAsDate(raw)
            if (converted != "-") return converted
        }
        // Any language: a known countdown label alone on a line, its value on the next.
        for (label in deadlineNextLineRegex.findAll(text)) {
            val raw = Regex("""\s+""").replace(label.groupValues[1], " ").trim().trim(' ', ':', '|')
            if (raw.isEmpty() || raw == "-") continue
            if (exactEndedValueRegex.matches(raw)) return "Ended"
            val converted = deadlineAsDate(raw)
            if (converted != "-") return converted
        }
        return "-"
    }

    private fun absoluteDeadlineFromHtml(html: String?): String {
        if (html.isNullOrBlank()) return "-"
        val today = LocalDate.now()

        val iso = hiddenAbsoluteDeadlineRegex.find(html)
        if (iso != null) {
            val raw = HtmlEntities.decode(iso.groupValues[1])
            val dt = DateUtils.parseLocalDate(raw)
            if (dt != null && !dt.isBefore(today.minusDays(1))) {
                return DateUtils.formatDisplayDateUpper(dt)
            }
        }

        val unix = hiddenUnixDeadlineRegex.find(html)
        if (unix != null) {
            var stamp = unix.groupValues[1].toLongOrNull()
            if (stamp != null) {
                if (stamp > 9999999999L) stamp /= 1000L
                val dt = Instant.ofEpochSecond(stamp).atZone(ZoneId.systemDefault()).toLocalDate()
                if (dt.year in (today.year - 1)..(today.year + 5) && !dt.isBefore(today.minusDays(1))) {
                    return DateUtils.formatDisplayDateUpper(dt)
                }
            }
        }

        val seconds = remainingSecondsRegex.find(html)
        if (seconds != null) {
            val sec = seconds.groupValues[1].toLongOrNull()
            if (sec != null && sec > 0) {
                val end = LocalDateTime.now().plusSeconds(sec)
                return DateUtils.formatDisplayDateUpper(end.toLocalDate())
            }
        }

        val hoursDeadline = deadlineFromRawHtml(html)
        if (hoursDeadline != "-") return hoursDeadline
        return "-"
    }

    private fun deadlineAsDate(raw: String?): String {
        if (raw.isNullOrBlank()) return "-"
        val value = Regex("""\s+""").replace(raw, " ").trim().trim(' ', ':', '|')
        if (value.isEmpty() || value == "-") return "-"

        if (Regex("""^\d+(?:\.\d+)?$""").matches(value.replace(',', '.'))) {
            val bareHours = tryParseHoursNumber(value)
            if (bareHours != null) return deadlineFromHours(bareHours)
        }

        val countdownSeconds = tryParseCountdownSeconds(value)
        if (countdownSeconds != null) {
            val end = LocalDateTime.now().plusSeconds(countdownSeconds.toLong())
            return DateUtils.formatDisplayDateUpper(end.toLocalDate())
        }

        val abs = DateUtils.parseLocalDate(value)
        if (abs != null) return DateUtils.formatDisplayDateUpper(abs)
        return "-"
    }

    fun isClearlyInvalidPromoCode(code: String?): Boolean {
        if (code.isNullOrBlank()) return true
        return code.trim().uppercase(Locale.ROOT) in invalidPromoWords
    }

    private fun normalizePromoCode(raw: String?): String {
        if (raw.isNullOrBlank()) return "-"
        val code = HtmlEntities.urlDecode(HtmlEntities.decode(raw))
            .trim().trim('"', '\'', ' ', '\t', '\r', '\n')
        if (code.length < 3 || code.length > 64 || isClearlyInvalidPromoCode(code)) return "-"
        if (!validPromoRegex.matches(code)) return "-"
        return code
    }

    fun promoCodeFromText(text: String?): String {
        if (text.isNullOrBlank()) return "-"
        val decoded = HtmlEntities.decode(text)
        val flat = anyTagRegex.replace(decoded, " ")

        for (source in listOf(flat, decoded)) {
            val step = participationStepRegex.find(source) ?: continue
            val code = normalizePromoCode(step.groupValues[2])
            if (code != "-") return code
        }

        for (source in listOf(flat, decoded)) {
            val dated = datedEntryCodeRegex.find(source) ?: continue
            val code = normalizePromoCode(dated.value)
            if (code != "-") return code
        }

        var firstQueryCode = "-"
        for (query in promoQueryRegex.findAll(decoded)) {
            val code = normalizePromoCode(query.groupValues[1])
            if (code == "-") continue
            val startIdx = maxOf(0, query.range.first - 500)
            val before = decoded.substring(startIdx, query.range.first)
            if (discountBeforeRegex.containsMatchIn(before)) continue
            if (code.startsWith("LP-", ignoreCase = true)) return code
            if (firstQueryCode == "-") firstQueryCode = code
        }
        if (firstQueryCode != "-") return firstQueryCode

        for (m in promoCodeRegex.findAll(decoded)) {
            val code = normalizePromoCode(m.groupValues[1])
            if (code == "-") continue
            val looksStructured = code.startsWith("LP-", ignoreCase = true) || structuredCodeRegex.containsMatchIn(code)
            if (!looksStructured) continue
            return code
        }
        return "-"
    }

    fun prizePoolFromHtml(html: String?): String {
        if (html.isNullOrEmpty()) return "-"
        val m = prizeLabelRegex.find(html) ?: prizePoolMarkupRegex.find(html)
        var amount = if (m != null) HtmlEntities.decode(m.groupValues[1]) else null
        if (amount == null || !Regex("[0-9]").containsMatchIn(amount)) {
            val t = prizePoolTextRegex.find(htmlToText(html))
            amount = t?.groupValues?.get(1)
        }
        return if (amount == null) "-" else usdAmount(amount)
    }

    fun tryUsdValue(shown: String?): BigDecimal? {
        if (shown.isNullOrBlank() || shown.trim() == "-") return null
        val digits = shown.replace(Regex("[^0-9.]"), "")
        if (digits.isEmpty()) return null
        return digits.toBigDecimalOrNull()
    }

    fun usdAmount(raw: String?): String {
        if (raw.isNullOrBlank()) return "-"
        val value = Regex("""\s+""").replace(HtmlEntities.decode(raw), " ")
            .trim().uppercase(Locale.ROOT)
        if (value.isEmpty() || value == "-") return "-"
        val n = amountNumberRegex.find(value) ?: return "-"
        var number = n.value
        val sep = number.indexOfAny(charArrayOf('.', ','))
        if (sep >= 0) {
            val fraction = number.substring(sep + 1)
            number = if (fraction.length == 3) {
                number.substring(0, sep) + fraction
            } else {
                number.substring(0, sep) + "." + fraction
            }
        }
        val amount = number.toBigDecimalOrNull() ?: return "-"
        val symbols = DecimalFormatSymbols(Locale.US)
        val shown = if (amount.stripTrailingZeros().scale() <= 0) {
            DecimalFormat("#,##0", symbols).format(amount.toBigInteger())
        } else {
            DecimalFormat("#,##0.00", symbols).format(amount)
        }
        val other = otherCurrencyRegex.find(value)
        if (other != null) {
            val code = when (val c = other.value.uppercase(Locale.ROOT)) {
                "€" -> "EUR"
                "£" -> "GBP"
                "₺" -> "TRY"
                "R$" -> "BRL"
                else -> c
            }
            return "$shown $code"
        }
        return "$shown$"
    }

    fun minimumDepositFromText(text: String?, knownPromoCode: String? = null): String {
        if (text.isNullOrBlank()) return "-"
        val decoded = HtmlEntities.decode(text)

        val step = participationStepRegex.find(decoded)
        if (step != null) {
            val amount = usdAmount(step.groupValues[1])
            if (amount != "-") return amount
        }

        val m = minimumDepositRegex.find(decoded)
            ?: participationDepositRegex.find(decoded)
            ?: jsonMinimumDepositRegex.find(decoded)
            ?: flexibleDepositBeforePromoRegex.find(decoded)
            ?: flexiblePromoBeforeDepositRegex.find(decoded)
        if (m != null) {
            val value = usdAmount(m.groupValues[1])
            if (value != "-") return value
        }

        if (!knownPromoCode.isNullOrBlank() && knownPromoCode != "-") {
            val promoIndex = decoded.indexOf(knownPromoCode, ignoreCase = true)
            if (promoIndex >= 0) {
                val start = maxOf(0, promoIndex - 700)
                val end = minOf(decoded.length, start + 1400)
                val nearby = decoded.substring(start, end)

                val amountNearPromo = amountNearPromoRegex.find(nearby)
                if (amountNearPromo != null && depositContextRegex.containsMatchIn(nearby)) {
                    val value = usdAmount(amountNearPromo.groupValues[1])
                    if (value != "-") return value
                }

                val promoLocal = promoIndex - start
                var bestMoney: String? = null
                var bestDistance = Int.MAX_VALUE
                for (money in moneyAmountRegex.findAll(nearby)) {
                    val ctxStart = maxOf(0, money.range.first - 180)
                    val ctxEnd = minOf(nearby.length, money.range.last + 181)
                    val context = nearby.substring(ctxStart, ctxEnd)
                    if (!depositContextRegex.containsMatchIn(context)) continue
                    val center = (money.range.first + money.range.last) / 2
                    val distance = kotlin.math.abs(center - promoLocal)
                    if (distance < bestDistance) {
                        bestDistance = distance
                        bestMoney = money.value
                    }
                }
                if (bestMoney != null) {
                    val value = usdAmount(bestMoney)
                    if (value != "-") return value
                }
            }
        }
        return "-"
    }

    fun tryCompleteDate(html: String?, today: LocalDate): Pair<String, Boolean>? {
        if (html.isNullOrEmpty()) return null
        val m = completeDateRegex.find(html) ?: return null
        val day = m.groupValues[1].toIntOrNull() ?: return null
        val month = m.groupValues[2].toIntOrNull() ?: return null
        val year = m.groupValues[3].toIntOrNull() ?: return null
        if (month !in 1..12 || year !in 2000..2100) return null
        val end = try {
            LocalDate.of(year, month, day)
        } catch (_: Exception) {
            return null
        }
        return DateUtils.formatDisplayDateUpper(end) to end.isBefore(today)
    }

    /** What the current page design states in its header boxes (see metadataRegex). */
    class PageMetadata(val ticket: MatchResult?, val participants: String?, val status: String, val end: java.time.OffsetDateTime?)

    /** Null when the page does not use this design. */
    fun readMetadata(html: String): PageMetadata? {
        var ticket: MatchResult? = null
        var participants: String? = null
        var end: java.time.OffsetDateTime? = null
        var found = false
        for (box in metadataRegex.findAll(html)) {
            found = true
            val value = HtmlEntities.decode(box.groupValues[3]).trim()
            if (end == null) {
                end = metadataCountdownRegex.find(box.groupValues[2])?.let {
                    try { java.time.OffsetDateTime.parse(it.groupValues[1].trim()) } catch (_: Exception) { null }
                }
            }
            val pair = metadataTicketRegex.find(value)
            if (pair != null) {
                if (ticket == null) ticket = pair
            } else if (participants == null && metadataCountRegex.matches(value)) {
                participants = value.filter { it.isDigit() }
            }
        }
        if (!found) return null
        return PageMetadata(ticket, participants, statusTagRegex.find(html)?.groupValues?.get(1)?.lowercase().orEmpty(), end)
    }

    /** True for the site's empty 0/0 template on the current design (see [parsePage]). */
    fun isEmptyPage(html: String): Boolean {
        val page = readMetadata(html) ?: return false
        val ticket = page.ticket ?: return false
        return page.end == null && parseIntDigits(ticket.groupValues[2]) == 0
    }

    fun parsePage(html: String): ParseResult {
        val text = htmlToText(html)
        val page = readMetadata(html)
        // On the current design a giveaway without a ticket box has no ticket limit; its other numbers
        // (tickets per person, rules text) must not be taken for one.
        val tm = if (page != null) page.ticket else ticketLineRegex.find(text)
            ?: ticketFallbackRegex.find(text)
            ?: ticketGenericRegex.find(text)

        var remaining = tm?.let { parseIntDigits(it.groupValues[1]) }
        var total = tm?.let { parseIntDigits(it.groupValues[2]) }
        var ticket = if (remaining != null && total != null) "$remaining / $total" else "-"

        val decodedHtml = HtmlEntities.decode(html)
        var promoCode = promoCodeFromText(decodedHtml)
        if (promoCode == "-") promoCode = promoCodeFromText(text)
        var minimumDeposit = minimumDepositFromText(text, promoCode)
        if (minimumDeposit == "-") minimumDeposit = minimumDepositFromText(decodedHtml, promoCode)

        var deadline = "-"
        var explicitEnded = false
        var hasLiveDeadlineSignal = false

        val notStarted = page?.status == "comming"
        val completeDate = if (page == null) tryCompleteDate(html, LocalDate.now()) else null
        val visibleDeadline = if (page != null) {
            val end = page.end
            when {
                page.status == "red" || (end != null && !notStarted && !end.toInstant().isAfter(java.time.Instant.now())) -> "Ended"
                notStarted -> "-"
                // The day as the page itself shows it.
                end != null -> DateUtils.formatDisplayDateUpper(end.toLocalDate())
                else -> "-"
            }
        } else if (completeDate != null) {
            if (completeDate.second) "Ended" else completeDate.first
        } else {
            val fromTimer = deadlineFromRenderedCompletionText(text)
            if (fromTimer != "-") fromTimer else deadlineFromVisibleText(text)
        }

        when {
            visibleDeadline.equals("Ended", ignoreCase = true) -> {
                explicitEnded = true
                deadline = "Ended"
            }
            visibleDeadline != "-" -> {
                hasLiveDeadlineSignal = true
                deadline = visibleDeadline
            }
            page != null -> hasLiveDeadlineSignal = page.status == "live"
            else -> {
                if (timeToCompletionLabelRegex.containsMatchIn(text)) {
                    hasLiveDeadlineSignal = true
                } else {
                    deadline = absoluteDeadlineFromHtml(html)
                    if (deadline != "-") hasLiveDeadlineSignal = true
                    if (!hasLiveDeadlineSignal && deadlineLineRegex.containsMatchIn(text)) {
                        hasLiveDeadlineSignal = true
                    }
                }
            }
        }

        // While the site's data is unavailable its pages still answer 200, with 0/0 tickets, 0 people, a 0$
        // deposit and no end date. That is not a reading: it once moved every running giveaway to History.
        if (total == 0) {
            if (if (page != null) page.end == null else !explicitEnded) {
                return ParseResult("unknown", "-", "-", "-", "-", "-", emptyPage = true)
            }
            // With a real end date, 0/0 means there is no ticket limit, not that tickets ran out.
            ticket = "-"
            remaining = null
            total = null
        }

        val soldOut = remaining != null && remaining <= 0
        val hasTickets = remaining != null && remaining > 0
        val status = when {
            notStarted -> "unknown"
            explicitEnded || soldOut -> "ended"
            hasTickets || hasLiveDeadlineSignal -> "active"
            else -> "unknown"
        }

        return ParseResult(
            status = status,
            ticket = ticket,
            promoCode = promoCode,
            minimumDeposit = minimumDeposit,
            prizePool = prizePoolFromHtml(html),
            deadline = if (explicitEnded) "Ended" else deadline,
            remaining = remaining,
            total = total,
            participants = page?.participants
        )
    }

    fun tryTicketNumbers(value: String?): Pair<Long, Long>? {
        if (value.isNullOrEmpty()) return null
        val m = ticketPairRegex.matchEntire(value) ?: return null
        val a = m.groupValues[1].replace(",", "").replace(".", "").toLongOrNull() ?: return null
        val b = m.groupValues[2].replace(",", "").replace(".", "").toLongOrNull() ?: return null
        return a to b
    }

    fun tryMinimumDepositValue(raw: String?): BigDecimal? {
        if (raw.isNullOrBlank()) return null
        val text = raw.trim()
        if (text == "-" || text.equals("N/A", ignoreCase = true)) return null
        val m = depositNumberRegex.find(text) ?: return null
        return m.value.replace(',', '.').toBigDecimalOrNull()
    }

    fun tryDeadlineDate(item: GiveawayItem?, useHistoryFallback: Boolean): LocalDate? {
        if (item == null) return null
        val raw = item.deadline.trim()
        if (raw.isNotEmpty() && raw != "-" && !raw.equals("Ended", ignoreCase = true)) {
            DateUtils.parseLocalDate(raw)?.let { return it }
        }
        if (useHistoryFallback && !item.lastChecked.isNullOrBlank()) {
            DateUtils.parseLocalDate(item.lastChecked)?.let { return it }
        }
        return null
    }

    fun parseLinkList(text: String): Pair<List<String>, List<String>> {
        val links = ArrayList<String>()
        val rejected = ArrayList<String>()
        val seen = HashSet<String>(16)
        val pieces = text.split(Regex("""[\s,;]+""")).filter { it.isNotEmpty() }
        for (piece in pieces) {
            val token = piece.trim().trim('<', '>', '"', '\'', '(', ')', '[', ']')
            if (token.isEmpty()) continue
            val whole = directUrlRegex.matchEntire(token)
            if (whole == null) {
                rejected.add(piece.trim())
                continue
            }
            val url = GiveawayInfo.cleanDiscoveredUrl(whole.value)
            val key = GiveawayInfo.giveawayKey(url)
            if (key.isNotEmpty() && seen.add(key)) {
                links.add(url)
            }
        }
        return links to rejected
    }
}
