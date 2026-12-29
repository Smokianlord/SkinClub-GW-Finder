package com.smokianlord.skinclubgwfinder.scanner

import com.smokianlord.skinclubgwfinder.model.AppData
import com.smokianlord.skinclubgwfinder.model.GiveawayItem
import com.smokianlord.skinclubgwfinder.util.DateUtils
import java.net.URI
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

object GiveawayInfo {
    private val urlSlugRegex = Regex("""/(\d{6})(?:/|$|\?)""")
    // Some creators drop the date's leading zero: nerdzito.club/021126 uses LP-NERDZITO-21126.
    private val entryCodeRegex = Regex("""^LP-(.+)-(\d{5,6})$""", RegexOption.IGNORE_CASE)
    private val datedSuffixRegex = Regex("""-(\d{6})$""")
    private val slugDateFormat = DateTimeFormatter.ofPattern("ddMMyy", Locale.US)

    val builtInCreators: Map<String, String> = linkedMapOf(
        "Peereira" to "peereira.club",
        "Neok" to "neok.club",
        "Lekoen" to "lekoen.club",
        "Lukinhas" to "lukinhas.club",
        "Garmour" to "garmour.club",
        "Pinkdrive" to "pinkdrive.club",
        "BrunoCS2" to "brunocs2.club",
        "TACO" to "thetaco.club",
        "Paulinhoeletric" to "paulinho.club",
        "Vitokng" to "vitokng.club",
        "Wtcn" to "wtcn.club",
        "Imorr" to "imorr.club",
        "Skinwin" to "skinwin.club",
        "Maherco" to "maherco.club",
        "Elfanta" to "elfanta.club",
        "Anomaly" to "anomaly.club",
        "Blarg" to "blarg.club",
        "Bomman" to "bomman.club",
        "bysTaXx" to "bystaxx.club",
        "DEVNGUYEN" to "devnguyen.club",
        "DrewCS2" to "drewcs2.club",
        "DrewUnboxing" to "drewunboxing.club",
        "ErycTriceps" to "eryctriceps.club",
        "HaiX" to "haix.club",
        "Jon Sandman" to "jonsandman.club",
        "McNasty" to "mcnasty.club",
        "MrTweeday" to "mrtweeday.club",
        "NadeKing" to "nadeking.club",
        "RickyWorld" to "rickyworld.club",
        "SAMZ" to "samz.club",
        "shynW" to "shynw.club",
        "SwaggerSouls" to "swagger.club",
        "Tarifa" to "tarifa.club",
        "TheSparkles" to "thesparkles.club",
        "Tuitenbo" to "tuitenbo.club",
        "Viruzz" to "viruzz.club",
        "Znorux" to "znorux.club",
        "THE ASH" to "theash.club",
        "TheDooo" to "thedooo.club",
        "Yumi" to "tooyumi.club",
        "Yinger" to "yinger.club",
        "Dona" to "thedona.club",
        "WaffleXD" to "wafflecs.club",
        "Kryoz" to "kryoz.club",
        "Python" to "thepython.club",
        "JOISPOI24" to "joispoi.club",
        "Joaco" to "joaco.club",
        "iNoToRiOuS" to "inotorious.club",
        "TCK10" to "tck10.club",
        "Karrigan" to "karrigan.club",
        "Theasylum" to "theasylum.club",
        "Thewindoh" to "thewindoh.club",
        // Found December 2026 by looking up creator names on the shared giveaway server.
        "BLACK" to "blackcs.club",
        "Deni" to "deni.club",
        "Guizzi" to "guizzi.club",
        "Hexawi" to "hexawi.club",
        "HOLMESO" to "holmeso.club",
        "KASSAD" to "kassadcs2.club",
        "LIONHEARTZ CS" to "lionheartzcs.club",
        "LousyBucket" to "lousybucket.club",
        "LoveBup" to "lovebup.club",
        "Nerdzito" to "nerdzito.club",
        "peacemaker" to "thepeacemaker.club",
        "SAVAGECS" to "savagecs.club",
        "SrzRox" to "srzrox.club",
        "TodoCS2" to "todocs2.club",
        "togsfps" to "togsfps.club",
        "AustinCS" to "austincs.club",
        "Freakazoid" to "thefreakazoid.club",
        "oAlexCS" to "oalexcs.club",
        "ValGang" to "valgang.club",
        "AdilsWrld" to "adilswrld.club",
        "MattCS" to "mattcs.club",
        "LUCAS1" to "thelucas.club",
        "michel" to "themichel.club",
        "NANO" to "thenano.club",
        "roman" to "theromans.club",
        "Trippy" to "thetrippy.club",
        "Zelicon" to "zelicon.club",
        "DAVOS" to "thedavos.club",
        "ESA" to "theesa.club",
        "Snake" to "thesnake.club",
        "vini" to "thevini.club",
        "Barisg" to "barisg.club",
        "BigPuffer" to "bigpuffer.club",
        "c0ker" to "c0ker.club",
        "CoconutB" to "coconutb.club",
        "FranzJ" to "franzj.club",
        "Gattouze" to "gattouze.club",
        "h0nda" to "h0nda.club",
        "Horcus" to "horcus.club",
        "Chedid" to "iamchedid.club",
        "Imantado" to "imantado.club",
        "Its voo" to "itsvoo.club",
        "Jcorko" to "jcorko.club",
        "JonVlogs" to "jonvlogs.club",
        "Monkdl" to "monkdl.club",
        "naoww" to "naoww.club",
        "NESTAZZZ" to "nestazzz.club",
        "pigzadaxd" to "pigzadaxd.club",
        "POKER" to "pokersc.club",
        "RemValorant" to "remvalorant.club",
        "saragalovic" to "saragalovic.club",
        "Softwilly" to "softwilly.club",
        "SoloBean" to "solobean.club",
        "Unspeakable" to "theunspeakable.club",
        "Zerrgy" to "zerrgy.club",
        "MojoOnPc" to "mojoonpc.club"
    )

    private val domainCreators: Map<String, String> = buildMap {
        for ((creator, domain) in builtInCreators) {
            put(domain.lowercase(Locale.ROOT), creator)
        }
    }

    fun urlSlug(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return urlSlugRegex.find(url)?.groupValues?.get(1)
    }

    fun hasCode(code: String?): Boolean =
        !code.isNullOrBlank() && code.trim() != "-"

    fun hasValue(value: String?): Boolean =
        !value.isNullOrBlank() && value.trim() != "-"

    fun isEntryCodeFor(code: String?, url: String?): Boolean {
        if (!hasCode(code)) return false
        val slug = urlSlug(url)
        return slug == null || entryCodeRegex.matches(code!!.trim())
    }

    fun entryCodeOrDash(code: String?, url: String?): String =
        if (isEntryCodeFor(code, url)) code!! else "-"

    fun giveawayDate(url: String?): LocalDate {
        val slug = urlSlug(url) ?: return LocalDate.MIN
        return try {
            LocalDate.parse(slug, slugDateFormat)
        } catch (_: Exception) {
            LocalDate.MIN
        }
    }

    // When a giveaway that was already over the first time it was found ended, for its place in
    // History: old pages from Deep Search's two-year lookback are placed a month after their dated
    // slug (creator giveaways run about a month), never later than now. Same rule as the desktop app.
    fun firstSeenEnded(url: String?, now: Instant): Instant {
        val dated = giveawayDate(url)
        if (dated == LocalDate.MIN) return now
        val estimate = dated.plusMonths(1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant()
        return if (estimate.isBefore(now)) estimate else now
    }

    fun hostKey(url: String?): String {
        val raw = url?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        return try {
            val u = URI(raw)
            val host = (u.host ?: "").lowercase(Locale.ROOT)
            if (host.startsWith("www.")) host.substring(4) else host
        } catch (_: Exception) {
            raw.lowercase(Locale.ROOT)
        }
    }

    fun giveawayKey(url: String?): String {
        val raw = url?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        return try {
            val u = URI(raw)
            val host = (u.host ?: "").lowercase(Locale.ROOT).let {
                if (it.startsWith("www.")) it.substring(4) else it
            }
            val path = (u.path ?: "").trimEnd('/').lowercase(Locale.ROOT)
            host + path
        } catch (_: Exception) {
            val q = raw.indexOf('?')
            val base = if (q >= 0) raw.substring(0, q) else raw
            base.trimEnd('/').lowercase(Locale.ROOT)
        }
    }

    fun cleanDiscoveredUrl(rawUrl: String?): String {
        val raw = rawUrl.orEmpty()
        if (raw.isBlank()) return raw
        val cleaned = raw.trim().trimEnd('.', ',', ';', ')', ']', '}')
        return try {
            val u = URI(cleaned)
            val scheme = u.scheme ?: "https"
            val authority = u.rawAuthority ?: return cleaned
            var path = u.rawPath ?: "/"
            if (!path.endsWith("/")) path += "/"
            "$scheme://$authority$path"
        } catch (_: Exception) {
            cleaned
        }
    }

    fun shortUrl(url: String?): String {
        var s = (url ?: "").trim()
        if (s.startsWith("https://", ignoreCase = true)) s = s.substring(8)
        else if (s.startsWith("http://", ignoreCase = true)) s = s.substring(7)
        if (s.startsWith("www.", ignoreCase = true)) s = s.substring(4)
        val quiz = s.indexOf("/quizzes/", ignoreCase = true)
        if (quiz > 0 && s.startsWith("community.skin.club", ignoreCase = true)) {
            s = s.substring(quiz + 1)
        }
        return s.trimEnd('/')
    }

    fun inferCreator(url: String?, fallback: String?): String {
        return try {
            val u = URI(url.orEmpty())
            var host = (u.host ?: "").lowercase(Locale.ROOT)
            if (host.startsWith("www.")) host = host.substring(4)
            domainCreators[host]?.let { return it }
            if (!fallback.isNullOrBlank()) return fallback
            val stem = host.split('.').firstOrNull().orEmpty()
                .replace('-', ' ')
                .replace('_', ' ')
            if (stem.isEmpty()) "Unknown"
            else stem.split(' ')
                .filter { it.isNotEmpty() }
                .joinToString(" ") { w -> w.replaceFirstChar { c -> c.titlecase(Locale.US) } }
                .ifEmpty { "Unknown" }
        } catch (_: Exception) {
            if (fallback.isNullOrBlank()) "Unknown" else fallback
        }
    }

    fun recency(item: GiveawayItem): Instant {
        DateUtils.parseInstantUtc(item.historySince)?.let { return it }
        DateUtils.parseInstantUtc(item.lastChecked)?.let { return it }
        return Instant.MIN
    }

    /**
     * The prize a win notification shows: the latest win's, as on top of the Won tab. Of several prizes won
     * in one giveaway, the first.
     */
    fun latestPrize(wins: List<GiveawayItem>): String =
        wins.sortedWith(compareByDescending<GiveawayItem> { recency(it) }.thenByDescending { giveawayDate(it.url) })
            .first().wonPrize.orEmpty().substringBefore(';').trim()

    private fun isNewer(a: GiveawayItem, b: GiveawayItem): Boolean {
        val byDate = giveawayDate(a.url).compareTo(giveawayDate(b.url))
        if (byDate != 0) return byDate > 0
        return recency(a).isAfter(recency(b))
    }

    fun latestPerCreator(items: List<GiveawayItem>): List<GiveawayItem> {
        val best = LinkedHashMap<String, GiveawayItem>()
        for (item in items) {
            val key = hostKey(item.url)
            val current = best[key]
            if (current == null || isNewer(item, current)) {
                best[key] = item
            }
        }
        return best.values.toList()
    }

    /**
     * v2.5.2 and older read the site's empty template (0/0 tickets, 0 people, 0$, no end date) as "sold out" and
     * moved running giveaways to History, which Refresh never reads again. Such an entry goes back to running with
     * its false numbers cleared, so the next Refresh or sync fills in the real ones.
     */
    fun repairEmptyRead(item: GiveawayItem): GiveawayItem {
        val empty = item.status.equals("ended", ignoreCase = true) && item.ticket.replace(" ", "") == "0/0" && !hasValue(item.deadline)
        if (!empty) return item
        return item.copy(
            status = "active", ticket = "-", participants = null,
            minimumDeposit = if (item.minimumDeposit.trim() == "0$") "-" else item.minimumDeposit,
            readAt = null, historySince = null, winIdentity = null
        )
    }

    fun repairEntryCodes(data: AppData): Pair<AppData, Boolean> {
        var changed = false
        val tokens = HashMap<String, String>()
        for (item in data.items) {
            if (!isEntryCodeFor(item.promoCode, item.url) || urlSlug(item.url) == null) continue
            val m = entryCodeRegex.matchEntire(item.promoCode.trim())
            if (m != null) {
                tokens[hostKey(item.url)] = m.groupValues[1]
            }
        }

        val repaired = data.items.map { item ->
            val slug = urlSlug(item.url)
            if (slug == null) {
                item
            } else {
                var current = item
                if (hasCode(current.promoCode) && !isEntryCodeFor(current.promoCode, current.url)) {
                    val dated = datedSuffixRegex.containsMatchIn(current.promoCode.trim())
                    current = current.copy(
                        promoCode = "-",
                        minimumDeposit = if (dated) "-" else current.minimumDeposit
                    )
                    changed = true
                }
                val token = tokens[hostKey(current.url)]
                if (!hasCode(current.promoCode) &&
                    current.status.equals("ended", ignoreCase = true) &&
                    token != null
                ) {
                    current = current.copy(promoCode = "LP-$token-$slug")
                    changed = true
                }
                current
            }
        }
        return data.copy(items = repaired) to changed
    }
}
