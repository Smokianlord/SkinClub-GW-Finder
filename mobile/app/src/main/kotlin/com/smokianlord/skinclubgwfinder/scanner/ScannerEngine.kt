package com.smokianlord.skinclubgwfinder.scanner

import com.smokianlord.skinclubgwfinder.data.ActivityLog
import com.smokianlord.skinclubgwfinder.model.AppData
import com.smokianlord.skinclubgwfinder.model.AppSettings
import com.smokianlord.skinclubgwfinder.model.Candidate
import com.smokianlord.skinclubgwfinder.model.GiveawayItem
import com.smokianlord.skinclubgwfinder.util.DateUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream

data class PageFetch(
    val status: Int,
    val finalUrl: String,
    val body: String?
)

data class ScanProgress(
    val phase: String = "Idle",
    val activeChecks: Int = 0,
    val checksDone: Int = 0,
    val checksTotal: Int = 0,
    val sourcesRead: Int = 0,
    val queuedRenders: Int = 0,
    val runningRenders: Int = 0
)

object ScannerEngine {
    private val featuredPartnerNames = listOf(
        "ENCE", "G2 Esports", "HLTV", "GamerLegion", "Team Vitality",
        "James BanKs", "apEX", "karrigan", "Mauisnake", "Anders Blume",
        "Astralis", "9INE", "Virre CS2"
    )

    private val socialUrlRegex = Regex(
        """https?://(?:www\.)?(?:(?:youtube\.com|youtu\.be)/[^\s"'<>\\]+|(?:x\.com|twitter\.com)/[^\s"'<>\\]+|t\.me/[^\s"'<>\\]+|(?:discord\.gg|discord\.com)/[^\s"'<>\\]+|instagram\.com/[^\s"'<>\\]+|tiktok\.com/[^\s"'<>\\]+|twitch\.tv/[^\s"'<>\\]+|kick\.com/[^\s"'<>\\]+|facebook\.com/[^\s"'<>\\]+|threads\.net/[^\s"'<>\\]+)""",
        RegexOption.IGNORE_CASE
    )
    private val videoIdRegex = Regex(""""videoId":"([A-Za-z0-9_-]{11})"""")

    private const val MAX_PAGE_BYTES = 1024 * 1024
    private const val MAX_DISCOVERY_BYTES = 2 * 1024 * 1024
    private const val FETCH_ATTEMPTS = 3
    private const val SLOW_SITE_MESSAGE = "Site took too long to answer"

    val scanMutex = Mutex()
    private val hostGatesLock = Any()
    private val hostGates = HashMap<String, Semaphore>()

    @Volatile var quickRefresh: Boolean = false
    @Volatile var recheckDeadlines: Boolean = false
    @Volatile var lastDiscoveryFailures: Int = 0
        private set
    @Volatile var lastUnreachable: Int = 0
        private set

    @Volatile var phase: String = "Idle"
        private set
    private val activeChecksCounter = AtomicInteger(0)
    private val checksDoneCounter = AtomicInteger(0)
    private val checksTotalCounter = AtomicInteger(0)
    private val sourcesReadCounter = AtomicInteger(0)
    private val discoveryFailuresCounter = AtomicInteger(0)

    fun currentProgress(): ScanProgress = ScanProgress(
        phase = phase,
        activeChecks = activeChecksCounter.get(),
        checksDone = checksDoneCounter.get(),
        checksTotal = checksTotalCounter.get(),
        sourcesRead = sourcesReadCounter.get(),
        queuedRenders = WebRenderer.queuedRenders,
        runningRenders = WebRenderer.runningRenders
    )

    private fun resetChecks(total: Int) {
        checksDoneCounter.set(0)
        checksTotalCounter.set(total)
    }

    private fun hostGate(url: String, perHostConcurrency: Int): Semaphore {
        val host = GiveawayInfo.hostKey(url)
        synchronized(hostGatesLock) {
            return hostGates.getOrPut(host) { Semaphore(perHostConcurrency) }
        }
    }

    private fun normalizeDiscoveryHtml(s: String?): String {
        if (s == null) return ""
        var normalized = s
            .replace("\\u002F", "/").replace("\\u002f", "/")
            .replace("\\u003A", ":").replace("\\u003a", ":")
            .replace("\\u0026", "&")
            .replace("\\/", "/")
        normalized = HtmlEntities.decode(normalized)
        return try {
            HtmlEntities.urlDecode(normalized)
        } catch (_: Exception) {
            normalized
        }
    }

    private fun extractDirectUrls(raw: String?, source: String): List<Candidate> {
        if (raw.isNullOrEmpty() || !raw.contains(".club", ignoreCase = true)) return emptyList()
        val normalized = normalizeDiscoveryHtml(raw)
        val seen = HashSet<String>()
        val list = ArrayList<Candidate>()
        for (m in ScannerParsing.directUrlRegex.findAll(normalized)) {
            val url = GiveawayInfo.cleanDiscoveredUrl(HtmlEntities.decode(m.value))
            val key = GiveawayInfo.giveawayKey(url)
            if (key.isEmpty() || !seen.add(key)) continue
            list.add(Candidate(GiveawayInfo.inferCreator(url, null), url, source))
        }
        return list
    }

    private fun extractSocialUrls(raw: String?): List<String> {
        val normalized = normalizeDiscoveryHtml(raw)
        val seen = HashSet<String>()
        val urls = ArrayList<String>()
        for (m in socialUrlRegex.findAll(normalized)) {
            val url = HtmlEntities.decode(m.value).trim().trimEnd('.', ',', ';', ')', ']', '}')
            if (url.isNotEmpty() && seen.add(url.lowercase(Locale.ROOT))) urls.add(url)
        }
        return urls
    }

    private fun partnerSearchNames(): List<String> {
        val set = LinkedHashSet<String>()
        for (k in GiveawayInfo.builtInCreators.keys) set.add(k)
        for (p in featuredPartnerNames) set.add(p)
        return set.sortedWith(String.CASE_INSENSITIVE_ORDER)
    }

    private fun buildProbeUrl(host: String, slug: String): String = "https://$host/$slug/"

    // The dated links each creator site is probed for. The first two digits are the giveaway's number in that
    // month, not a day: every giveaway found so far is number 01, 02 or 03. Next month is included because a
    // page can go up a few days early; two months back are kept for late finds. Same as the desktop app.
    internal fun fastProbeSlugs(today: LocalDate = LocalDate.now()): List<String> {
        val month = DateTimeFormatter.ofPattern("MMyy", Locale.US)
        return (-1..2L).flatMap { back -> (1..3).map { "0$it" + month.format(today.minusMonths(back)) } }
    }

    // The old-giveaway search (History tab, "Find old giveaways") goes back to this month: two years
    // before the day it was set (11 December 2026). A fixed date, same as the desktop app.
    val ARCHIVE_START: LocalDate = LocalDate.of(2024, 12, 1)

    // Creator giveaways are dated the 1st, 2nd or 3rd of a month. These dates from this month back
    // to ARCHIVE_START, newest first.
    fun archiveSlugs(today: LocalDate = LocalDate.now()): List<String> {
        val fmt = DateTimeFormatter.ofPattern("ddMMyy", Locale.US)
        val slugs = ArrayList<String>()
        var m = today.withDayOfMonth(1)
        while (!m.isBefore(ARCHIVE_START)) {
            for (day in 1..3) slugs.add(fmt.format(m.withDayOfMonth(day)))
            m = m.minusMonths(1)
        }
        return slugs
    }

    // Archive probes for each .club site in sources not yet searched for old giveaways; sites are
    // added to started, and those in skip (done in an earlier search) are left out.
    fun archiveCandidates(sources: List<Candidate>, skip: Set<String>, started: MutableMap<String, String>): List<Candidate> {
        val probes = ArrayList<Candidate>()
        val slugs = archiveSlugs()
        for (c in sources) {
            val host = GiveawayInfo.hostKey(c.url)
            if (!host.endsWith(".club") || skip.contains(host) || started.containsKey(host)) continue
            val creator = GiveawayInfo.inferCreator("https://$host/", c.creator)
            started[host] = creator
            for (slug in slugs) probes.add(Candidate(creator, buildProbeUrl(host, slug), "archive-probe"))
        }
        return probes
    }

    private fun generatedCandidates(): List<Candidate> {
        val slugs = fastProbeSlugs()
        val list = ArrayList<Candidate>()
        for ((creator, domain) in GiveawayInfo.builtInCreators) {
            for (slug in slugs) {
                list.add(Candidate(creator, buildProbeUrl(domain, slug), "domain-probe"))
            }
        }
        return list
    }

    private fun addDiscoveredDomainProbes(candidates: MutableList<Candidate>) {
        val hosts = LinkedHashSet<String>()
        for (c in candidates.toList()) {
            try {
                val u = URI(c.url)
                var host = (u.host ?: "").lowercase(Locale.ROOT)
                if (host.startsWith("www.")) host = host.substring(4)
                if (host.endsWith(".club")) hosts.add(host)
            } catch (_: Exception) {
            }
        }
        val slugs = fastProbeSlugs()
        for (host in hosts) {
            val creator = GiveawayInfo.inferCreator("https://$host/", null)
            for (slug in slugs) {
                candidates.add(Candidate(creator, buildProbeUrl(host, slug), "discovered-domain-probe"))
            }
        }
    }

    private suspend fun fetchPage(
        url: String,
        maxBytes: Int,
        requireSameUrl: Boolean,
        settings: AppSettings
    ): PageFetch = withContext(Dispatchers.IO) {
        val gate = hostGate(url, settings.perHostConcurrency)
        gate.withPermit {
            val server = ServerLimiter.forUrl(url)
            var lastEx: Exception? = null
            for (attempt in 1..FETCH_ATTEMPTS) {
                var retry = false
                // The place at the server is held only while a request runs, not during the pause before a retry.
                var struggled = false
                server?.enter()
                try {
                    val result = executeHttpGet(url, maxBytes, requireSameUrl, settings.httpTimeoutSeconds * 1000)
                    struggled = result.status == 429 || result.status >= 500 ||
                        (result.body != null && ScannerParsing.isEmptyPage(result.body))
                    if ((result.status == 429 || result.status >= 500) && attempt < FETCH_ATTEMPTS) {
                        retry = true
                    } else {
                        return@withPermit result
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: java.net.SocketTimeoutException) {
                    lastEx = IOException(SLOW_SITE_MESSAGE, e)
                    retry = true
                    struggled = true
                } catch (e: Exception) {
                    lastEx = e
                    retry = true
                    // An unknown address is not the server struggling; a dropped connection is.
                    struggled = e is IOException && e !is java.net.UnknownHostException
                } finally {
                    if (server != null && server.exit(struggled)) {
                        ActivityLog.write("SLOW", "The giveaway server is struggling; now asking for ${server.limit} pages at once")
                    }
                }
                if (retry && attempt == FETCH_ATTEMPTS && lastEx != null) throw lastEx
                if (retry) delay(400L * attempt * attempt)
            }
            throw (lastEx ?: IOException("No response from $url"))
        }
    }

    private fun executeHttpGet(
        startUrl: String,
        maxBytes: Int,
        requireSameUrl: Boolean,
        timeoutMs: Int
    ): PageFetch {
        var currentUrl = startUrl
        var redirects = 0
        while (true) {
            val conn = (URI(currentUrl).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/152 Safari/537.36")
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                setRequestProperty("Accept-Encoding", "gzip, deflate")
            }
            try {
                val code = conn.responseCode
                if (code in 300..399 && redirects < 8) {
                    val loc = conn.getHeaderField("Location")
                    if (!loc.isNullOrBlank()) {
                        currentUrl = URI(currentUrl).resolve(loc).toString()
                        redirects++
                        continue
                    }
                }
                val finalUrl = conn.url?.toString() ?: currentUrl
                val success = code in 200..299
                val body = if (success && (!requireSameUrl ||
                        GiveawayInfo.giveawayKey(startUrl).equals(GiveawayInfo.giveawayKey(finalUrl), ignoreCase = true))
                ) {
                    val rawStream = conn.inputStream
                    val decodedStream: InputStream = when (conn.contentEncoding?.lowercase(Locale.ROOT)) {
                        "gzip" -> GZIPInputStream(rawStream)
                        "deflate" -> InflaterInputStream(rawStream)
                        else -> rawStream
                    }
                    decodedStream.use { readBodyCapped(it, conn.contentType, maxBytes) }
                } else {
                    null
                }
                return PageFetch(status = code, finalUrl = finalUrl, body = body)
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun readBodyCapped(stream: InputStream, contentType: String?, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (total < maxBytes) {
            val n = stream.read(buf, 0, minOf(buf.size, maxBytes - total))
            if (n <= 0) break
            out.write(buf, 0, n)
            total += n
        }
        val charset = extractCharset(contentType) ?: StandardCharsets.UTF_8
        return String(out.toByteArray(), charset)
    }

    private fun extractCharset(contentType: String?): Charset? {
        if (contentType.isNullOrBlank()) return null
        val match = Regex("""charset\s*=\s*["']?([A-Za-z0-9._-]+)""", RegexOption.IGNORE_CASE).find(contentType)
            ?: return null
        return try {
            Charset.forName(match.groupValues[1])
        } catch (_: Exception) {
            null
        }
    }

    private fun needsDeadlineRender(
        activePage: Boolean,
        deadlineFromPage: Boolean,
        haveCarriedDeadline: Boolean,
        lastRenderedAtUtc: Instant?,
        recentlyRendered: Boolean,
        forceRecheck: Boolean,
        recheckAfter: Duration,
        nowUtc: Instant
    ): Boolean {
        if (!activePage || deadlineFromPage) return false
        if (!haveCarriedDeadline) return !recentlyRendered || forceRecheck
        return forceRecheck || lastRenderedAtUtc == null || Duration.between(lastRenderedAtUtc, nowUtc) > recheckAfter
    }

    fun autoDeepSearchDue(
        lastDeepScanIso: String?,
        lastAttemptUtc: Instant?,
        intervalMinutes: Int,
        nowUtc: Instant
    ): Boolean {
        if (intervalMinutes <= 0) return false
        val interval = Duration.ofMinutes(intervalMinutes.toLong())
        if (lastAttemptUtc != null && Duration.between(lastAttemptUtc, nowUtc) < interval) return false
        val last = DateUtils.parseInstantUtc(lastDeepScanIso) ?: return true
        return Duration.between(last, nowUtc) >= interval
    }

    // YouTube and web search bring in very few giveaways (5 of the first 276) for hundreds of large pages, so
    // the automatic Deep Search includes them once a day. The Deep Search button always does.
    fun webSearchDue(lastWebSearchIso: String?, nowUtc: Instant): Boolean {
        val last = DateUtils.parseInstantUtc(lastWebSearchIso) ?: return true
        // A time in the future means the phone's clock was changed.
        return Duration.between(last, nowUtc) >= Duration.ofHours(24) || Duration.between(nowUtc, last) > Duration.ofMinutes(10)
    }

    // A search site that keeps refusing is left alone for the rest of the Deep Search: more requests only make
    // the block last longer. Host -> failed requests in a row.
    internal const val GIVE_UP_AFTER = 5
    private val sourceTrouble = HashMap<String, Int>()

    internal fun resetSources() = synchronized(sourceTrouble) { sourceTrouble.clear() }

    internal fun sourceGivenUp(host: String): Boolean = synchronized(sourceTrouble) { (sourceTrouble[host] ?: 0) >= GIVE_UP_AFTER }

    internal fun noteSourceAnswer(host: String, ok: Boolean) {
        val gaveUp = synchronized(sourceTrouble) {
            val failed = sourceTrouble[host] ?: 0
            if (failed >= GIVE_UP_AFTER) return // requests already on their way do not reopen it
            sourceTrouble[host] = if (ok) 0 else failed + 1
            !ok && failed + 1 == GIVE_UP_AFTER
        }
        if (gaveUp) ActivityLog.write("WARN", "$host keeps refusing; skipping it for the rest of this Deep Search")
    }

    suspend fun validateCandidate(
        c: Candidate,
        throttle: Semaphore,
        knownItems: Map<String, GiveawayItem>,
        settings: AppSettings
    ): GiveawayItem {
        return throttle.withPermit {
            activeChecksCounter.incrementAndGet()
            var item = GiveawayItem(
                creator = GiveawayInfo.inferCreator(c.url, c.creator),
                url = GiveawayInfo.cleanDiscoveredUrl(c.url),
                status = "unknown",
                ticket = "-",
                promoCode = "-",
                minimumDeposit = "-",
                prizePool = "-",
                deadline = "-",
                lastChecked = DateUtils.nowUtcIso(),
                source = c.source,
                error = null
            )
            try {
                ActivityLog.write("CHECK", c.url)
                val fetched = fetchPage(c.url, MAX_PAGE_BYTES, true, settings)
                if (fetched.status < 200 || fetched.status > 299) {
                    item = item.copy(
                        error = "HTTP ${fetched.status}",
                        unreachable = fetched.status == 429 || fetched.status >= 500
                    )
                    return@withPermit item
                }
                if (!GiveawayInfo.giveawayKey(c.url).equals(GiveawayInfo.giveawayKey(fetched.finalUrl), ignoreCase = true)) {
                    item = item.copy(error = "Page redirected to a different giveaway or homepage")
                    return@withPermit item
                }
                val html = fetched.body.orEmpty()
                val p = ScannerParsing.parsePage(html)
                if (p.emptyPage) {
                    // Everything saved stays as it is, and the page is tried again like a busy site.
                    item = item.copy(error = "The site is showing an empty page (0/0 tickets); saved numbers were kept", unreachable = true)
                    return@withPermit item
                }
                var promo = GiveawayInfo.entryCodeOrDash(p.promoCode, item.url)
                var minDep = if (p.promoCode != "-" && promo == "-") "-" else p.minimumDeposit
                var deadline = p.deadline
                var status = p.status
                var prizePool = p.prizePool
                val deadlineFromPage = deadline != "-"
                val activePage = status.equals("active", ignoreCase = true)

                var recentlyRendered = false
                var lastRenderedAt: Instant? = null
                var renderedAtStr: String? = null
                val prior = knownItems[GiveawayInfo.giveawayKey(c.url)]
                if (prior != null) {
                    renderedAtStr = prior.renderedAt
                    lastRenderedAt = DateUtils.parseInstantUtc(prior.renderedAt)
                    val retryInterval = Duration.ofHours(settings.metadataRetryHours.toLong())
                    recentlyRendered = lastRenderedAt != null && Duration.between(lastRenderedAt, Instant.now()) < retryInterval
                    if (activePage && deadline == "-" && !prior.deadline.isBlank() && prior.deadline != "-") {
                        val knownDeadline = DateUtils.parseLocalDate(prior.deadline)
                        if (knownDeadline != null && !knownDeadline.isBefore(LocalDate.now())) {
                            deadline = prior.deadline
                        }
                    }
                    if (promo == "-" && GiveawayInfo.isEntryCodeFor(prior.promoCode, item.url)) {
                        promo = prior.promoCode
                    }
                    if (minDep == "-" && !prior.minimumDeposit.isBlank() && prior.minimumDeposit != "-") {
                        minDep = prior.minimumDeposit
                    }
                    if (prizePool == "-" && GiveawayInfo.hasValue(prior.prizePool)) {
                        prizePool = prior.prizePool
                    }
                }

                val missingMetadata = (promo == "-" || minDep == "-") && !recentlyRendered
                val needsDeadline = needsDeadlineRender(
                    activePage = activePage,
                    deadlineFromPage = deadlineFromPage,
                    haveCarriedDeadline = deadline != "-",
                    lastRenderedAtUtc = lastRenderedAt,
                    recentlyRendered = recentlyRendered,
                    forceRecheck = recheckDeadlines,
                    recheckAfter = Duration.ofMinutes(settings.deadlineRecheckMinutes.toLong()),
                    nowUtc = Instant.now()
                )
                // Guessed date links (including the old-giveaway search's) only open a browser when
                // the page itself looks like a giveaway; some sites answer any date with a page.
                val generatedProbe = c.source.equals("domain-probe", ignoreCase = true) ||
                    c.source.equals("discovered-domain-probe", ignoreCase = true) ||
                    c.source.equals("archive-probe", ignoreCase = true)
                val staticSignal = !status.equals("unknown", ignoreCase = true) ||
                    ScannerParsing.staticGiveawaySignalRegex.containsMatchIn(html)
                val endedPage = status.equals("ended", ignoreCase = true)
                val allowRenderedMeta = missingMetadata && !endedPage && (!generatedProbe || staticSignal)

                if (!quickRefresh && (allowRenderedMeta || needsDeadline)) {
                    if (recheckDeadlines) WebRenderer.forgetCache(item.url)
                    val rendered = WebRenderer.fetchRenderedFields(item.url, settings)
                    renderedAtStr = DateUtils.nowUtcIso()
                    val renderedCode = GiveawayInfo.entryCodeOrDash(rendered.promoCode, item.url)
                    if (renderedCode != "-") {
                        promo = renderedCode
                        if (rendered.minimumDeposit != "-") minDep = rendered.minimumDeposit
                    }
                    // A date written into the page wins: a browser shows it in this phone's time zone,
                    // where an end at 23:59 UTC can be the next day.
                    if (activePage && !deadlineFromPage && rendered.deadline != "-") {
                        deadline = rendered.deadline
                        if (rendered.deadline.equals("Ended", ignoreCase = true)) {
                            status = "ended"
                        }
                    }
                }

                item = item.copy(
                    status = status,
                    ticket = p.ticket,
                    participants = p.participants,
                    readAt = if (p.status != "unknown") item.lastChecked else null,
                    promoCode = promo,
                    minimumDeposit = minDep,
                    prizePool = prizePool,
                    deadline = deadline,
                    renderedAt = renderedAtStr
                )
                return@withPermit item
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message.orEmpty().let { if (it.length > 160) it.substring(0, 160) else it }
                item = item.copy(error = msg.ifEmpty { e.javaClass.simpleName }, unreachable = true)
                return@withPermit item
            } finally {
                ActivityLog.write(
                    if (item.error == null) "RESULT" else "ERROR",
                    "${c.url} — ${item.status}${if (item.error == null) "" else ": ${item.error}"}"
                )
                activeChecksCounter.decrementAndGet()
                checksDoneCounter.incrementAndGet()
            }
        }
    }

    private suspend fun getStringSafe(url: String, settings: AppSettings): String {
        val host = try { URI(url).host.orEmpty() } catch (_: Exception) { "" }
        if (sourceGivenUp(host)) return ""
        return try {
            ActivityLog.write("SOURCE", "Fetching $url")
            val fetched = fetchPage(url, MAX_DISCOVERY_BYTES, false, settings)
            noteSourceAnswer(host, fetched.status != 403 && fetched.status != 429 && fetched.status < 500)
            if (fetched.status < 200 || fetched.status > 299) {
                ActivityLog.write("ERROR", "HTTP ${fetched.status} fetching $url")
                if (fetched.status == 429 || fetched.status >= 500) discoveryFailuresCounter.incrementAndGet()
                ""
            } else {
                val content = fetched.body.orEmpty()
                ActivityLog.write("SOURCE", "Received ${content.length} characters from $url")
                content
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            noteSourceAnswer(host, false)
            discoveryFailuresCounter.incrementAndGet()
            ActivityLog.write("ERROR", "Source failed after retries: $url — ${e.message}")
            ""
        } finally {
            sourcesReadCounter.incrementAndGet()
        }
    }

    private suspend fun discoverTelegram(settings: AppSettings): List<Candidate> {
        val found = ArrayList<Candidate>()
        for (channel in listOf("skinclubcreatorsgiveaway", "skinclubcs2")) {
            val raw = getStringSafe("https://t.me/s/$channel", settings)
            found.addAll(extractDirectUrls(raw, "telegram:$channel"))
        }
        return found
    }

    private suspend fun discoverYoutube(settings: AppSettings): List<Candidate> = coroutineScope {
        val found = ArrayList<Candidate>()
        val videoIds = LinkedHashSet<String>()
        val genericQueries = listOf(
            "skinclub giveaway",
            "skinclub cs2 giveaway",
            "skinclub partner giveaway",
            "skinclub .club giveaway"
        )
        for (q in genericQueries) {
            val raw = getStringSafe("https://www.youtube.com/results?search_query=" + URLEncoder.encode(q, "UTF-8"), settings)
            found.addAll(extractDirectUrls(raw, "youtube-search"))
            var added = 0
            for (m in videoIdRegex.findAll(raw)) {
                if (videoIds.size >= 120 || added >= 12) break
                if (videoIds.add(m.groupValues[1])) added++
            }
        }

        val gate = Any()
        val partnerSem = Semaphore(4)
        partnerSearchNames().map { partner ->
            async(Dispatchers.IO) {
                partnerSem.withPermit {
                    val q = "$partner skinclub"
                    val raw = getStringSafe("https://www.youtube.com/results?search_query=" + URLEncoder.encode(q, "UTF-8"), settings)
                    val local = extractDirectUrls(raw, "youtube-partner:$partner")
                    val localIds = videoIdRegex.findAll(raw).take(2).map { it.groupValues[1] }.toList()
                    synchronized(gate) {
                        found.addAll(local)
                        for (id in localIds) {
                            if (videoIds.size >= 120) break
                            videoIds.add(id)
                        }
                    }
                }
            }
        }.awaitAll()

        val watchSem = Semaphore(6)
        val batches = videoIds.take(120).map { id ->
            async(Dispatchers.IO) {
                watchSem.withPermit {
                    val raw = getStringSafe("https://www.youtube.com/watch?v=$id", settings)
                    extractDirectUrls(raw, "youtube-description")
                }
            }
        }.awaitAll()
        for (batch in batches) found.addAll(batch)
        found
    }

    private suspend fun discoverPartnerSocials(settings: AppSettings): List<Candidate> = coroutineScope {
        val found = ArrayList<Candidate>()
        val telegramPages = LinkedHashSet<String>()
        val gate = Any()
        val searchSem = Semaphore(4)
        partnerSearchNames().map { partner ->
            async(Dispatchers.IO) {
                searchSem.withPermit {
                    val q = "\"$partner\" SkinClub giveaway (YouTube OR X OR Twitter OR Telegram OR Discord OR Instagram OR TikTok OR Twitch OR Kick OR Facebook)"
                    val bing = "https://www.bing.com/search?q=" + URLEncoder.encode(q, "UTF-8") + "&count=20"
                    val raw = getStringSafe(bing, settings)
                    val local = extractDirectUrls(raw, "partner-social-search:$partner")
                    val socials = extractSocialUrls(raw)
                    synchronized(gate) {
                        found.addAll(local)
                        for (socialUrl in socials) {
                            if (telegramPages.size >= 60) break
                            val u = try { URI(socialUrl) } catch (_: Exception) { null } ?: continue
                            if (!u.host.equals("t.me", ignoreCase = true)) continue
                            if ((u.path ?: "").startsWith("/+")) continue
                            telegramPages.add(socialUrl)
                        }
                    }
                }
            }
        }.awaitAll()

        val tgSem = Semaphore(4)
        val batches = telegramPages.take(60).map { page ->
            async(Dispatchers.IO) {
                tgSem.withPermit {
                    val raw = getStringSafe(page, settings)
                    extractDirectUrls(raw, "partner-telegram")
                }
            }
        }.awaitAll()
        for (b in batches) found.addAll(b)
        found
    }

    private suspend fun discoverWeb(settings: AppSettings): List<Candidate> = coroutineScope {
        val queries = ArrayList<String>().apply {
            add("SkinClub giveaway .club Tickets left")
            add("SkinClub Time to completion .club")
            add("SkinClub partner giveaway .club")
            add("site:x.com/skinclubmedia SkinClub giveaway .club")
            add("site:x.com/skinclubpartner SkinClub giveaway .club")
            add("site:t.me/skinclubcs2 giveaway .club")
            for (slug in fastProbeSlugs()) {
                add("\"$slug\" SkinClub giveaway .club")
            }
        }
        val sem = Semaphore(4)
        val batches = queries.map { q ->
            async(Dispatchers.IO) {
                sem.withPermit {
                    val bing = "https://www.bing.com/search?q=" + URLEncoder.encode(q, "UTF-8") + "&count=50"
                    val raw = getStringSafe(bing, settings)
                    extractDirectUrls(raw, "web-search")
                }
            }
        }.awaitAll()
        batches.flatten()
    }

    private suspend fun fillMissingPrizePools(items: MutableList<GiveawayItem>, settings: AppSettings) = coroutineScope {
        val indices = items.indices.filter { idx ->
            val i = items[idx]
            i.url.isNotBlank() && !GiveawayInfo.hasValue(i.prizePool) && i.status != "unknown"
        }
        if (indices.isEmpty()) return@coroutineScope
        ActivityLog.write("SCAN", "Reading prize pools for ${indices.size} saved giveaways")
        val gate = Semaphore(8)
        indices.map { idx ->
            async(Dispatchers.IO) {
                gate.withPermit {
                    try {
                        val page = fetchPage(items[idx].url, MAX_PAGE_BYTES, true, settings)
                        if (page.status in 200..299 && !page.body.isNullOrEmpty()) {
                            val pool = ScannerParsing.prizePoolFromHtml(page.body)
                            if (GiveawayInfo.hasValue(pool)) {
                                items[idx] = items[idx].copy(prizePool = pool)
                            }
                        }
                    } catch (_: Exception) {
                    }
                }
            }
        }.awaitAll()
    }

    private suspend fun refreshQuizzes(existingQuizzes: List<GiveawayItem>, settings: AppSettings): List<GiveawayItem>? = coroutineScope {
        try {
            val found = ArrayList<GiveawayItem>()
            val seen = HashSet<String>()
            val nowUtc = Instant.now()
            for (page in 1..ScannerQuizzes.MAX_QUIZ_PAGES) {
                val url = if (page == 1) ScannerQuizzes.QUIZZES_URL else "${ScannerQuizzes.QUIZZES_URL}/page/$page"
                val fetched = fetchPage(url, MAX_DISCOVERY_BYTES, false, settings)
                if (fetched.status < 200 || fetched.status > 299 || fetched.body == null) {
                    if (page == 1) {
                        ActivityLog.write("ERROR", "Quizzes page answered HTTP ${fetched.status}; keeping the saved quizzes")
                        return@coroutineScope null
                    }
                    break
                }
                for (quiz in ScannerQuizzes.parseQuizList(fetched.body, nowUtc)) {
                    if (seen.add(quiz.url.lowercase(Locale.ROOT))) found.add(quiz)
                }
                if (!fetched.body.contains("/quizzes/page/${page + 1}", ignoreCase = true)) break
            }
            if (found.isEmpty()) {
                ActivityLog.write("WARN", "No quizzes found on the quizzes page; keeping the saved quizzes")
                return@coroutineScope null
            }

            val oldMap = existingQuizzes.associateBy { it.url.lowercase(Locale.ROOT) }
            val gate = Semaphore(3)
            val updated = found.map { quiz ->
                async(Dispatchers.IO) {
                    var q = quiz
                    val known = oldMap[q.url.lowercase(Locale.ROOT)]
                    if (known != null) {
                        if (GiveawayInfo.hasValue(known.prizePool)) q = q.copy(prizePool = known.prizePool)
                        if (q.endsAt.isNullOrBlank()) q = q.copy(endsAt = known.endsAt)
                    }
                    // A live quiz's prize can still change; a closed quiz is read only while its prize is missing.
                    val needPrize = q.status == "active" || !GiveawayInfo.hasValue(q.prizePool)
                    val needEnd = q.endsAt.isNullOrBlank()
                    if (!needPrize && !needEnd) return@async q
                    gate.withPermit {
                        try {
                            val detail = fetchPage(q.url, MAX_DISCOVERY_BYTES, false, settings)
                            if (detail.body != null) {
                                if (needPrize) {
                                    val prize = ScannerQuizzes.quizFirstPrize(detail.body)
                                    if (GiveawayInfo.hasValue(prize)) q = q.copy(prizePool = prize) // unreadable: the saved one stays
                                }
                                if (needEnd) q = q.copy(endsAt = ScannerQuizzes.quizEndFromPage(detail.body))
                            }
                        } catch (_: Exception) {
                        }
                    }
                    q
                }
            }.awaitAll()

            val liveCount = updated.count { it.status == "active" }
            ActivityLog.write("SCAN", "Quizzes: ${updated.size} listed, $liveCount live")
            updated
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ActivityLog.write("ERROR", "Quizzes could not be read (saved list kept): ${e.message}")
            null
        }
    }

    fun mergeItems(existing: MutableList<GiveawayItem>, updates: List<GiveawayItem>) {
        val byKey = HashMap<String, Int>()
        for (idx in existing.indices) {
            val k = GiveawayInfo.giveawayKey(existing[idx].url)
            if (k.isNotEmpty()) byKey[k] = idx
        }
        val nowIso = DateUtils.nowUtcIso()
        for (u in updates) {
            val key = GiveawayInfo.giveawayKey(u.url)
            if (key.isEmpty()) continue
            val existingIdx = byKey[key]
            if (existingIdx == null) {
                var added = u
                if (added.status.equals("ended", ignoreCase = true) && added.historySince.isNullOrBlank()) {
                    added = added.copy(historySince = GiveawayInfo.firstSeenEnded(added.url, Instant.now()).toString())
                }
                existing.add(added)
                byKey[key] = existing.lastIndex
                continue
            }
            val cur = existing[existingIdx]
            if (u.unreachable) {
                existing[existingIdx] = cur.copy(lastChecked = u.lastChecked, error = u.error)
                continue
            }
            // A check that could not classify the page (a redirect, an error page, an unknown layout) keeps
            // what is known, as on the desktop: it used to turn a running giveaway into "unknown".
            if (u.status.equals("unknown", ignoreCase = true) && !cur.status.equals("unknown", ignoreCase = true)) {
                existing[existingIdx] = cur.copy(
                    promoCode = if (GiveawayInfo.isEntryCodeFor(u.promoCode, u.url)) u.promoCode else cur.promoCode,
                    minimumDeposit = if (u.minimumDeposit != "-") u.minimumDeposit else cur.minimumDeposit,
                    prizePool = if (GiveawayInfo.hasValue(u.prizePool)) u.prizePool else cur.prizePool,
                    lastChecked = u.lastChecked,
                    error = u.error,
                    renderedAt = if (!u.renderedAt.isNullOrBlank()) u.renderedAt else cur.renderedAt
                )
                continue
            }
            val wasEnded = cur.status.equals("ended", ignoreCase = true)
            val nowEnded = u.status.equals("ended", ignoreCase = true)
            val hasFutureDeadline = DateUtils.parseLocalDate(u.deadline)?.let { !it.isBefore(LocalDate.now()) } ?: false
            val reopened = wasEnded && u.status.equals("active", ignoreCase = true) && hasFutureDeadline

            val nextStatus = if (wasEnded && !nowEnded && !reopened) cur.status else u.status
            val nextDeadline = if (wasEnded && !nowEnded && !reopened) cur.deadline else u.deadline
            val nextPromo = when {
                GiveawayInfo.isEntryCodeFor(u.promoCode, u.url) -> u.promoCode
                GiveawayInfo.isEntryCodeFor(cur.promoCode, cur.url) -> cur.promoCode
                else -> "-"
            }
            val nextMinDep = if (u.minimumDeposit != "-") u.minimumDeposit else cur.minimumDeposit
            val nextPrizePool = if (GiveawayInfo.hasValue(u.prizePool)) u.prizePool else cur.prizePool
            val nextRenderedAt = if (!u.renderedAt.isNullOrBlank()) u.renderedAt else cur.renderedAt
            val nextHistorySince = when {
                nextStatus.equals("ended", ignoreCase = true) && cur.historySince.isNullOrBlank() -> nowIso
                !nextStatus.equals("ended", ignoreCase = true) -> null
                else -> cur.historySince
            }

            existing[existingIdx] = cur.copy(
                creator = u.creator,
                status = nextStatus,
                // A running giveaway read without a ticket count has none: an old number kept here looked
                // freshly checked and was synced over the desktop's. An ended page may drop its count.
                ticket = if (u.ticket != "-" || nextStatus.equals("active", ignoreCase = true)) u.ticket else cur.ticket,
                participants = u.participants ?: cur.participants,
                readAt = u.readAt ?: cur.readAt,
                promoCode = nextPromo,
                minimumDeposit = nextMinDep,
                prizePool = nextPrizePool,
                deadline = nextDeadline,
                lastChecked = u.lastChecked,
                source = u.source,
                error = u.error,
                renderedAt = nextRenderedAt,
                historySince = nextHistorySince
            )
        }
    }

    /** True when page read [a] happened after page read [b] (ISO UTC times; null means never read). */
    private fun isNewerRead(a: String?, b: String?): Boolean {
        val at = DateUtils.parseInstantUtc(a) ?: return false
        val bt = DateUtils.parseInstantUtc(b) ?: return true
        return at.isAfter(bt)
    }

    fun applyScanResults(live: AppData, scanned: AppData): AppData {
        val mergedItems = live.items.toMutableList()
        val byKey = HashMap<String, Int>()
        for (idx in mergedItems.indices) {
            val k = GiveawayInfo.giveawayKey(mergedItems[idx].url)
            if (k.isNotEmpty()) byKey[k] = idx
        }
        for (s in scanned.items) {
            val k = GiveawayInfo.giveawayKey(s.url)
            if (k.isEmpty()) continue
            val idx = byKey[k]
            if (idx == null) {
                mergedItems.add(s)
                byKey[k] = mergedItems.lastIndex
            } else {
                // Results for another Steam profile than the scan's are kept aside, not shown.
                val live0 = mergedItems[idx].let { it.copy(profileWins = WinCheck.joinProfileWins(it.profileWins, s.profileWins)) }
                    .let { if (s.winIdentity != null) WinCheck.switchProfile(it, s.winIdentity) else it }
                val cur = if (s.resultsCheckedAt != null || live0.resultsCheckedAt == null)
                    live0.copy(wonPrize = s.wonPrize, resultsCheckedAt = s.resultsCheckedAt, winIdentity = s.winIdentity) else live0
                // A sync that arrived while the scan ran may have brought a newer read of this page.
                if (isNewerRead(cur.readAt, s.readAt)) {
                    mergedItems[idx] = cur
                    continue
                }
                mergedItems[idx] = cur.copy(
                    creator = s.creator,
                    url = s.url,
                    status = s.status,
                    ticket = s.ticket,
                    participants = s.participants,
                    readAt = s.readAt,
                    promoCode = s.promoCode,
                    minimumDeposit = s.minimumDeposit,
                    prizePool = if (GiveawayInfo.hasValue(s.prizePool)) s.prizePool else cur.prizePool,
                    deadline = s.deadline,
                    lastChecked = s.lastChecked,
                    source = s.source,
                    error = s.error,
                    renderedAt = s.renderedAt,
                    historySince = s.historySince
                )
            }
        }
        val nextQuizzes = if (scanned.quizzes.isNotEmpty()) scanned.quizzes else live.quizzes
        return live.copy(
            items = mergedItems,
            quizzes = nextQuizzes,
            lastScan = scanned.lastScan ?: live.lastScan,
            lastDeepScan = scanned.lastDeepScan ?: live.lastDeepScan,
            lastWebSearch = scanned.lastWebSearch ?: live.lastWebSearch,
            archivedHosts = (live.archivedHosts + scanned.archivedHosts).distinctBy { it.lowercase(Locale.ROOT) }
        )
    }

    // ---- Your prizes: winners lists of ended giveaways (same rules as the desktop app) ----

    // How long after a giveaway ends its page is re-read while no winners list is published yet.
    private val RESULTS_WAIT: Duration = Duration.ofDays(14)
    private val vanityCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    // Winners lists link to /profiles/<SteamID64>, so a custom /id/<name> link is turned into its
    // SteamID64 once (Steam's public profile XML). Falls back to the custom name if that fails.
    private suspend fun resolveIdentityKey(input: String, settings: AppSettings): String {
        val key = WinCheck.identityKey(input)
        if (!key.startsWith("vanity:")) return key
        val vanity = key.removePrefix("vanity:")
        vanityCache[vanity]?.let { return it }
        var resolved = key
        try {
            val f = fetchPage("https://steamcommunity.com/id/" + URLEncoder.encode(vanity, "UTF-8") + "/?xml=1", 256 * 1024, false, settings)
            WinCheck.steamXmlId64Regex.find(f.body.orEmpty())?.let { resolved = "id:" + it.groupValues[1] }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            ActivityLog.write("WARN", "Could not look up the Steam profile $vanity: ${e.message}")
        }
        // A failed lookup is not remembered, so the next check tries Steam again.
        if (resolved != key) vanityCache[vanity] = resolved
        return resolved
    }

    // Reads the winners list of each ended giveaway that still needs it and records your prizes. A page
    // is read again only while its list may still be published (14 days after it ended) or when the
    // Steam identity in Settings changed.
    private suspend fun checkWins(items: MutableList<GiveawayItem>, settings: AppSettings) {
        val input = settings.steamIdentity
        if (input.isBlank()) return
        val key = resolveIdentityKey(input, settings)
        if (key.isEmpty()) return
        if (key.startsWith("vanity:")) {
            // Winners lists link to Steam ID numbers, so an unresolved custom link would find nothing and
            // mark every page as checked. Try again on the next check instead.
            ActivityLog.write("WARN", "Could not look up your Steam profile; winners lists will be checked next time")
            return
        }
        // A Steam name only matches the pages that show the name you had when that giveaway was drawn.
        // Once a name match shows your Steam ID, it is kept with the checked pages ("name:x#id:7656...")
        // and pages that show an older name are matched by that ID (same rule as the desktop app).
        var learned = WinCheck.storedLearnedId(key, items)
        var identity = WinCheck.identityWithLearnedId(key, learned)
        val waitFrom = Instant.now().minus(RESULTS_WAIT)
        val isDue = { idx: Int ->
            val i = items[idx]
            when {
                !i.status.equals("ended", ignoreCase = true) -> false
                i.winIdentity != identity -> true
                else -> {
                    val endedAt = GiveawayInfo.recency(i)
                    (i.resultsCheckedAt == null && endedAt != Instant.MIN && endedAt.isAfter(waitFrom)) ||
                        WinCheck.conditionMissing(i, Instant.now())
                }
            }
        }
        val due = items.indices.filter(isDue).toMutableList()
        if (due.isEmpty()) return
        // Your own wins, read again only for the skin's condition. Such a check never takes a win away.
        val known = due.filter { !items[it].wonPrize.isNullOrEmpty() && items[it].winIdentity == identity }.toHashSet()
        phase = "Checking winners lists for your prizes"
        ActivityLog.write("WINS", "Checking ${due.size} ended giveaway(s) for your prizes")
        val throttle = Semaphore(settings.probeConcurrency)
        // A different Steam profile: its own wins are shown from here on, the other profile's are kept aside.
        for (idx in due) items[idx] = WinCheck.switchProfile(items[idx], identity)
        val named = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val lists = readWinnersLists(items, due, throttle, settings, key, named).toMutableList()
        if (learned == null && key.startsWith("name:")) {
            learned = WinCheck.learnSteamId(key, lists)
            // No win under this name: taking part is enough to know the account, but only when every ended
            // giveaway was read and exactly one account has the name.
                ?: named.singleOrNull()?.takeIf { due.size == items.count { i -> i.status.equals("ended", ignoreCase = true) } }
            if (learned != null) {
                identity = WinCheck.identityWithLearnedId(key, learned)
                ActivityLog.write("WINS", "Your Steam name matched one Steam account; pages that show an older name are checked again by it")
                val read = due.toHashSet()
                val more = items.indices.filter { it !in read && isDue(it) }
                if (more.isNotEmpty()) {
                    lists.addAll(readWinnersLists(items, more, throttle, settings, key, named))
                    due.addAll(more)
                }
            }
        }
        val stamp = DateUtils.nowUtcIso()
        var newWins = 0
        due.forEachIndexed { n, idx ->
            val winners = lists[n] ?: return@forEachIndexed   // page not read: try again next time
            var item = WinCheck.switchProfile(items[idx], identity).copy(winIdentity = identity)
            if (winners.isNotEmpty()) {
                val found = winners.filter { WinCheck.isMine(it, key, learned) }.joinToString("; ") { it.prize }
                val prize = if (found.isEmpty() && idx in known) item.wonPrize.orEmpty() else found
                if (prize.isNotEmpty() && item.wonPrize.isNullOrEmpty()) {
                    newWins++
                    ActivityLog.write("WON", "${item.creator} ${item.url} — $prize")
                }
                item = item.copy(wonPrize = WinCheck.keepPrizeDetail(item.wonPrize, prize), resultsCheckedAt = stamp)
            }
            items[idx] = item
        }
        ActivityLog.write("WINS", "Winners lists checked; $newWins new win(s)")
    }

    private suspend fun readWinnersLists(
        items: List<GiveawayItem>, indices: List<Int>, throttle: Semaphore, settings: AppSettings,
        key: String, named: MutableSet<String>
    ): List<List<WinCheck.Winner>?> {
        checksTotalCounter.addAndGet(indices.size)
        return coroutineScope {
            indices.map { idx ->
                async(Dispatchers.IO) {
                    throttle.withPermit {
                        try {
                            val f = fetchPage(items[idx].url, MAX_PAGE_BYTES, true, settings)
                            if (f.status in 200..299 && f.body != null && !ScannerParsing.isEmptyPage(f.body)) {
                                named.addAll(WinCheck.steamIdsNamed(f.body, key))
                                WinCheck.parseWinners(f.body)
                            } else null
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            null
                        } finally {
                            checksDoneCounter.incrementAndGet()
                        }
                    }
                }
            }.awaitAll()
        }
    }

    suspend fun refreshSaved(data: AppData, settings: AppSettings): AppData = scanMutex.withLock {
        try {
            phase = "Refresh: checking saved giveaways"
            val candidates = data.items.filter {
                !it.status.equals("ended", ignoreCase = true)
            }.map {
                Candidate(it.creator, it.url, it.source ?: "saved")
            }
            val knownItems = data.items.associateBy { GiveawayInfo.giveawayKey(it.url) }
            resetChecks(candidates.size)
            ActivityLog.write("SCAN", "Refresh started: checking ${candidates.size} open giveaways (ended giveaways skipped)")

            val throttle = Semaphore(settings.probeConcurrency)
            val updates = coroutineScope {
                candidates.map { c ->
                    async(Dispatchers.IO) {
                        validateCandidate(c, throttle, knownItems, settings)
                    }
                }.awaitAll()
            }

            val mutableItems = data.items.toMutableList()
            mergeItems(mutableItems, updates)
            fillMissingPrizePools(mutableItems, settings)
            phase = "Refresh: reading quizzes"
            val updatedQuizzes = refreshQuizzes(data.quizzes, settings) ?: data.quizzes
            checkWins(mutableItems, settings)
            val nowIso = DateUtils.nowUtcIso()
            // Without a connection nothing was refreshed: the daily Refresh is then tried again later.
            val offline = updates.isNotEmpty() && updates.all { it.unreachable }
            ActivityLog.write("SCAN", if (offline) "Refresh: none of the ${updates.size} pages could be reached" else "Refresh complete; ${updates.size} pages checked")
            data.copy(
                items = mutableItems,
                quizzes = updatedQuizzes,
                lastScan = if (offline) data.lastScan else nowIso
            )
        } finally {
            phase = "Idle"
        }
    }

    // webSearch: also read YouTube, partner socials and web search, not only the creator sites and Telegram.
    suspend fun deepScan(data: AppData, settings: AppSettings, webSearch: Boolean = true): AppData = scanMutex.withLock {
        try {
            phase = "Deep Search: reading sources and checking pages"
            sourcesReadCounter.set(0)
            discoveryFailuresCounter.set(0)
            lastUnreachable = 0
            resetChecks(0)
            ActivityLog.write("SCAN", "Deep Search started: creator sites and Telegram" + if (webSearch) ", YouTube, partner socials and web search" else " (YouTube and web search run once a day)")
            resetSources()

            val knownKeys = data.items.mapNotNull { GiveawayInfo.giveawayKey(it.url).ifEmpty { null } }.toHashSet()
            val knownItems = data.items.associateBy { GiveawayInfo.giveawayKey(it.url) }
            val endedKeys = data.items
                .filter { it.status.equals("ended", ignoreCase = true) }
                .map { GiveawayInfo.giveawayKey(it.url) }
                .toHashSet()

            val queued = HashSet<String>()
            val throttle = Semaphore(settings.probeConcurrency)
            val saved = data.items.map { Candidate(it.creator, it.url, it.source.orEmpty().ifBlank { "saved" }) }
            val savedProbes = saved.toMutableList().also { addDiscoveredDomainProbes(it) }
            // Deep Search only looks for new giveaways. Old ones (back to ARCHIVE_START) are found once
            // per site by the History tab's "Find old giveaways" (findOldGiveaways).
            val initialCandidates = ArrayList<Candidate>().apply {
                addAll(saved)
                addAll(generatedCandidates())
                addAll(savedProbes)
            }
            val uniqueInitial = ArrayList<Candidate>()
            for (c in initialCandidates) {
                val k = GiveawayInfo.giveawayKey(c.url)
                if (k.isEmpty() || endedKeys.contains(k) || !queued.add(k)) continue
                uniqueInitial.add(Candidate(c.creator, GiveawayInfo.cleanDiscoveredUrl(c.url), c.source))
            }
            checksTotalCounter.addAndGet(uniqueInitial.size)

            val allUpdates = coroutineScope {
                val initialJob = async(Dispatchers.IO) {
                    uniqueInitial.map { c ->
                        async(Dispatchers.IO) { validateCandidate(c, throttle, knownItems, settings) }
                    }.awaitAll()
                }
                val tgJob = async(Dispatchers.IO) { discoverTelegram(settings) }
                val ytJob = async(Dispatchers.IO) { if (webSearch) discoverYoutube(settings) else emptyList() }
                val socialJob = async(Dispatchers.IO) { if (webSearch) discoverPartnerSocials(settings) else emptyList() }
                val webJob = async(Dispatchers.IO) { if (webSearch) discoverWeb(settings) else emptyList() }

                val discovered = ArrayList<Candidate>().apply {
                    addAll(tgJob.await())
                    addAll(ytJob.await())
                    addAll(socialJob.await())
                    addAll(webJob.await())
                    addAll(saved)
                }
                addDiscoveredDomainProbes(discovered)

                val uniqueDiscovered = ArrayList<Candidate>()
                for (c in discovered) {
                    val k = GiveawayInfo.giveawayKey(c.url)
                    if (k.isEmpty() || endedKeys.contains(k) || !queued.add(k)) continue
                    uniqueDiscovered.add(Candidate(c.creator, GiveawayInfo.cleanDiscoveredUrl(c.url), c.source))
                }
                checksTotalCounter.addAndGet(uniqueDiscovered.size)
                phase = "Deep Search: finishing page checks"
                ActivityLog.write("SCAN", "Discovery complete; checking ${uniqueInitial.size + uniqueDiscovered.size} unique candidate pages")

                val discoveredResults = uniqueDiscovered.map { c ->
                    async(Dispatchers.IO) { validateCandidate(c, throttle, knownItems, settings) }
                }.awaitAll()
                (initialJob.await() + discoveredResults).toMutableList()
            }

            retryUnreachable(allUpdates, "Deep Search", knownItems, settings)
            lastDiscoveryFailures = discoveryFailuresCounter.get()

            val useful = allUpdates.filter { u ->
                val k = GiveawayInfo.giveawayKey(u.url)
                u.status == "active" || u.status == "ended" || knownKeys.contains(k)
            }

            val mutableItems = data.items.toMutableList()
            mergeItems(mutableItems, useful)
            fillMissingPrizePools(mutableItems, settings)
            phase = "Deep Search: reading quizzes"
            val updatedQuizzes = refreshQuizzes(data.quizzes, settings) ?: data.quizzes
            checkWins(mutableItems, settings)
            val nowIso = DateUtils.nowUtcIso()
            ActivityLog.write("SCAN", "Deep Search complete; ${useful.size} useful results saved")
            data.copy(
                items = mutableItems,
                quizzes = updatedQuizzes,
                lastScan = nowIso,
                lastDeepScan = nowIso,
                lastWebSearch = if (webSearch) nowIso else data.lastWebSearch
            )
        } finally {
            phase = "Idle"
        }
    }

    // A page that could not be read at all is not "no giveaway here": check those again, slowly and a
    // few at a time, before accepting they are unreachable. Sets lastUnreachable.
    private suspend fun retryUnreachable(
        allUpdates: MutableList<GiveawayItem>, label: String,
        knownItems: Map<String, GiveawayItem>, settings: AppSettings
    ) {
        for (round in 1..3) {
            val failedIndices = allUpdates.indices.filter { allUpdates[it].unreachable }
            if (failedIndices.isEmpty()) break
            phase = "$label: re-checking ${failedIndices.size} unreachable pages (round $round of 3)"
            ActivityLog.write("SCAN", "${failedIndices.size} pages could not be read; checking them again (round $round of 3)")
            checksTotalCounter.addAndGet(failedIndices.size)
            delay(2000L * round)
            val slow = Semaphore(4)
            val redone = coroutineScope {
                failedIndices.map { idx ->
                    async(Dispatchers.IO) {
                        val u = allUpdates[idx]
                        validateCandidate(Candidate(u.creator, u.url, u.source ?: "retry"), slow, knownItems, settings)
                    }
                }.awaitAll()
            }
            for (k in failedIndices.indices) allUpdates[failedIndices[k]] = redone[k]
        }
        lastUnreachable = allUpdates.count { it.unreachable }
        for (u in allUpdates) if (u.unreachable) ActivityLog.write("WARN", "Could not reach after retries: ${u.url} (${u.error})")
    }

    // Creator sites (saved giveaways and the built-in list) not yet searched for old giveaways,
    // host -> creator name. Empty once every known site is done.
    fun pendingArchiveSites(data: AppData): Map<String, String> {
        val sources = data.items.map { Candidate(it.creator, it.url, "saved") } + generatedCandidates()
        val pending = LinkedHashMap<String, String>()
        archiveCandidates(sources, data.archivedHosts.map { it.lowercase(Locale.ROOT) }.toHashSet(), pending)
        return pending
    }

    // Pages the last old-giveaway search found.
    @Volatile var lastOldGiveawaysFound: Int = 0
        private set

    // History tab, "Find old giveaways": checks every creator site not yet done for giveaways back to
    // ARCHIVE_START, once. A site is marked done (archivedHosts) only when all of its pages could be
    // read; one with unreadable pages is tried again next time. Deep Search never does this.
    suspend fun findOldGiveaways(data: AppData, settings: AppSettings): AppData = scanMutex.withLock {
        try {
            phase = "Finding old giveaways"
            lastUnreachable = 0
            resetChecks(0)
            val sources = data.items.map { Candidate(it.creator, it.url, "saved") } + generatedCandidates()
            val sites = LinkedHashMap<String, String>()
            val probes = archiveCandidates(sources, data.archivedHosts.map { it.lowercase(Locale.ROOT) }.toHashSet(), sites)
            ActivityLog.write("SCAN", "Finding old giveaways on ${sites.size} creator site${if (sites.size == 1) "" else "s"}, back to December 2024")
            val knownItems = data.items.associateBy { GiveawayInfo.giveawayKey(it.url) }
            val queued = HashSet<String>()
            val unique = probes.filter { c ->
                val k = GiveawayInfo.giveawayKey(c.url)
                k.isNotEmpty() && !knownItems.containsKey(k) && queued.add(k)
            }
            checksTotalCounter.addAndGet(unique.size)
            val throttle = Semaphore(settings.probeConcurrency)
            val updates = coroutineScope {
                unique.map { c -> async(Dispatchers.IO) { validateCandidate(c, throttle, knownItems, settings) } }.awaitAll()
            }.toMutableList()
            retryUnreachable(updates, "Finding old giveaways", knownItems, settings)

            val unreachableHosts = updates.filter { it.unreachable }.map { GiveawayInfo.hostKey(it.url) }.toHashSet()
            val nowArchived = (data.archivedHosts + sites.keys.filter { !unreachableHosts.contains(it) })
                .distinctBy { it.lowercase(Locale.ROOT) }
            val found = updates.filter { it.status == "active" || it.status == "ended" }
            lastOldGiveawaysFound = found.size
            val mutableItems = data.items.toMutableList()
            mergeItems(mutableItems, found)
            phase = "Finding old giveaways: reading winners lists"
            checkWins(mutableItems, settings)
            ActivityLog.write("SCAN", "Old-giveaway search complete; ${found.size} giveaway page${if (found.size == 1) "" else "s"} found")
            data.copy(items = mutableItems, archivedHosts = nowArchived)
        } finally {
            phase = "Idle"
        }
    }

    suspend fun validateMany(urls: List<String>, knownItems: Map<String, GiveawayItem>, settings: AppSettings): List<GiveawayItem> = scanMutex.withLock {
        try {
            resetChecks(urls.size)
            phase = "Checking the added links"
            val throttle = Semaphore(8)
            coroutineScope {
                urls.map { url ->
                    async(Dispatchers.IO) {
                        validateCandidate(Candidate(null, url, "manual"), throttle, knownItems, settings)
                    }
                }.awaitAll()
            }
        } finally {
            phase = "Idle"
        }
    }
}
