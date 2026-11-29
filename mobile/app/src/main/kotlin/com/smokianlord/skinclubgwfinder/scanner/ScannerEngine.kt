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

    private fun fastProbeSlugs(): List<String> {
        val slugs = LinkedHashSet<String>()
        val today = LocalDate.now()
        val fmt = DateTimeFormatter.ofPattern("ddMMyy", Locale.US)
        for (offset in 0..8L) {
            slugs.add(fmt.format(today.minusDays(offset)))
        }
        for (monthOffset in -1..2L) {
            val month = today.minusMonths(monthOffset).withDayOfMonth(1)
            for (day in 1..2) {
                slugs.add(fmt.format(month.withDayOfMonth(day)))
            }
        }
        return slugs.toList()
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
            var lastEx: Exception? = null
            for (attempt in 1..FETCH_ATTEMPTS) {
                var retry = false
                try {
                    val result = executeHttpGet(url, maxBytes, requireSameUrl, settings.httpTimeoutSeconds * 1000)
                    if ((result.status == 429 || result.status >= 500) && attempt < FETCH_ATTEMPTS) {
                        retry = true
                    } else {
                        return@withPermit result
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    lastEx = e
                    retry = true
                } catch (e: Exception) {
                    lastEx = e
                    retry = true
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
                val generatedProbe = c.source.equals("domain-probe", ignoreCase = true) ||
                    c.source.equals("discovered-domain-probe", ignoreCase = true)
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
                    if (activePage && rendered.deadline != "-") {
                        deadline = rendered.deadline
                        if (rendered.deadline.equals("Ended", ignoreCase = true)) {
                            status = "ended"
                        }
                    }
                }

                item = item.copy(
                    status = status,
                    ticket = p.ticket,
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
        return try {
            ActivityLog.write("SOURCE", "Fetching $url")
            val fetched = fetchPage(url, MAX_DISCOVERY_BYTES, false, settings)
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
                    val needPrize = q.status == "active" && !GiveawayInfo.hasValue(q.prizePool)
                    val needEnd = q.endsAt.isNullOrBlank()
                    if (!needPrize && !needEnd) return@async q
                    gate.withPermit {
                        try {
                            val detail = fetchPage(q.url, MAX_DISCOVERY_BYTES, false, settings)
                            if (detail.body != null) {
                                if (needPrize) q = q.copy(prizePool = ScannerQuizzes.quizFirstPrize(detail.body))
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
                    added = added.copy(historySince = nowIso)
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
                ticket = if (u.ticket != "-") u.ticket else cur.ticket,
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
                val cur = mergedItems[idx]
                mergedItems[idx] = cur.copy(
                    creator = s.creator,
                    url = s.url,
                    status = s.status,
                    ticket = s.ticket,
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
            lastDeepScan = scanned.lastDeepScan ?: live.lastDeepScan
        )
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
            val nowIso = DateUtils.nowUtcIso()
            ActivityLog.write("SCAN", "Refresh complete; ${updates.size} pages checked")
            data.copy(
                items = mutableItems,
                quizzes = updatedQuizzes,
                lastScan = nowIso
            )
        } finally {
            phase = "Idle"
        }
    }

    suspend fun deepScan(data: AppData, settings: AppSettings): AppData = scanMutex.withLock {
        try {
            phase = "Deep Search: reading sources and checking pages"
            sourcesReadCounter.set(0)
            discoveryFailuresCounter.set(0)
            lastUnreachable = 0
            resetChecks(0)
            ActivityLog.write("SCAN", "Deep Search started: Telegram, YouTube, partner socials and web search")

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
                val ytJob = async(Dispatchers.IO) { discoverYoutube(settings) }
                val socialJob = async(Dispatchers.IO) { discoverPartnerSocials(settings) }
                val webJob = async(Dispatchers.IO) { discoverWeb(settings) }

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

            // 3 retry rounds for unreachable pages
            for (round in 1..3) {
                val failedIndices = allUpdates.indices.filter { allUpdates[it].unreachable }
                if (failedIndices.isEmpty()) break
                phase = "Deep Search: re-checking ${failedIndices.size} unreachable pages (round $round of 3)"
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
                for (k in failedIndices.indices) {
                    allUpdates[failedIndices[k]] = redone[k]
                }
            }

            lastDiscoveryFailures = discoveryFailuresCounter.get()
            lastUnreachable = allUpdates.count { it.unreachable }
            for (u in allUpdates) {
                if (u.unreachable) {
                    ActivityLog.write("WARN", "Could not reach after retries: ${u.url} (${u.error})")
                }
            }

            val useful = allUpdates.filter { u ->
                val k = GiveawayInfo.giveawayKey(u.url)
                u.status == "active" || u.status == "ended" || knownKeys.contains(k)
            }

            val mutableItems = data.items.toMutableList()
            mergeItems(mutableItems, useful)
            fillMissingPrizePools(mutableItems, settings)
            phase = "Deep Search: reading quizzes"
            val updatedQuizzes = refreshQuizzes(data.quizzes, settings) ?: data.quizzes
            val nowIso = DateUtils.nowUtcIso()
            ActivityLog.write("SCAN", "Deep Search complete; ${useful.size} useful results saved")
            data.copy(
                items = mutableItems,
                quizzes = updatedQuizzes,
                lastScan = nowIso,
                lastDeepScan = nowIso
            )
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
