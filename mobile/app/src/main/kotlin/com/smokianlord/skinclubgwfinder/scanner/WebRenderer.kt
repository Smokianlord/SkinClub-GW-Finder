package com.smokianlord.skinclubgwfinder.scanner

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.smokianlord.skinclubgwfinder.data.ActivityLog
import com.smokianlord.skinclubgwfinder.data.SimpleJson
import com.smokianlord.skinclubgwfinder.model.AppSettings
import com.smokianlord.skinclubgwfinder.model.RenderedFields
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

object WebRenderer {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val renderThrottle = Semaphore(2)
    private val renderCacheGate = Any()
    private val renderCache = HashMap<String, Pair<Long, RenderedFields>>()
    private const val RENDER_CACHE_MS = 10L * 60L * 1000L

    private val queuedCount = AtomicInteger(0)
    private val runningCount = AtomicInteger(0)

    val queuedRenders: Int get() = queuedCount.get()
    val runningRenders: Int get() = runningCount.get()

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun forgetCache(url: String) {
        synchronized(renderCacheGate) {
            renderCache.remove(url.lowercase())
        }
    }

    private fun tryGetCache(url: String): RenderedFields? {
        val now = System.currentTimeMillis()
        synchronized(renderCacheGate) {
            val hit = renderCache[url.lowercase()] ?: return null
            if (now - hit.first > RENDER_CACHE_MS) {
                renderCache.remove(url.lowercase())
                return null
            }
            return hit.second
        }
    }

    private fun storeCache(url: String, fields: RenderedFields) {
        synchronized(renderCacheGate) {
            renderCache[url.lowercase()] = System.currentTimeMillis() to fields
        }
    }

    private val bodyTextScript = """
        (() => {
            try {
                if (!document.body) return '';
                return document.body.innerText || document.body.textContent || '';
            } catch (e) { return ''; }
        })()
    """.trimIndent()

    private val metadataScript = """
        (() => {
            try {
                const out = [];
                if (document.documentElement) out.push(document.documentElement.textContent || '');
                document.querySelectorAll('*').forEach(el => {
                    try {
                        if (typeof el.value === 'string' && el.value) out.push('value=' + el.value);
                        if (el.href && /(?:utm_promo|promo_code|promocode)=/i.test(el.href)) out.push('href=' + el.href);
                        if (!el.attributes) return;
                        for (const a of el.attributes) {
                            const pair = (a.name || '') + '=' + (a.value || '');
                            if (/promo|code|deposit|minimum|min[-_ ]?deposit|top[-_ ]?up|recharge/i.test(pair)) out.push(pair);
                        }
                    } catch (_) {}
                });
                document.querySelectorAll('script').forEach(s => {
                    try {
                        const t = s.textContent || '';
                        if (/promo|promocode|minimumDeposit|minDeposit|minimum_deposit|min_deposit|deposit|topup|top_up|recharge/i.test(t))
                            out.push(t.slice(0, 60000));
                    } catch (_) {}
                });
                try {
                    for (let i = 0; i < localStorage.length; i++) {
                        const k = localStorage.key(i) || '';
                        const v = localStorage.getItem(k) || '';
                        if (/promo|deposit|minimum|minDeposit|topup|recharge/i.test(k + ' ' + v)) out.push(k + '=' + v);
                    }
                } catch (_) {}
                try {
                    for (let i = 0; i < sessionStorage.length; i++) {
                        const k = sessionStorage.key(i) || '';
                        const v = sessionStorage.getItem(k) || '';
                        if (/promo|deposit|minimum|minDeposit|topup|recharge/i.test(k + ' ' + v)) out.push(k + '=' + v);
                    }
                } catch (_) {}
                return out.join('\n').slice(0, 300000);
            } catch (e) { return ''; }
        })()
    """.trimIndent()

    suspend fun fetchRenderedFields(url: String, settings: AppSettings): RenderedFields {
        tryGetCache(url)?.let {
            ActivityLog.write("CACHE", "Using rendered metadata: $url")
            return it
        }
        val ctx = appContext ?: return RenderedFields()
        if (url.isBlank()) return RenderedFields()

        queuedCount.incrementAndGet()
        ActivityLog.write("QUEUE", "Waiting to render $url")
        renderThrottle.acquire()
        queuedCount.decrementAndGet()
        runningCount.incrementAndGet()

        var webView: WebView? = null
        try {
            tryGetCache(url)?.let { return it }
            ActivityLog.write("RENDER", "Loading $url")
            val timeoutMs = settings.renderTimeoutSeconds * 1000L
            val result = withTimeoutOrNull(timeoutMs) {
                val pageLoaded = CompletableDeferred<Boolean>()
                val wv = createHeadlessWebView(ctx, pageLoaded)
                webView = wv
                loadUrlOnMain(wv, url)

                // Wait up to 8s for initial load, then poll DOM up to 10s like PC
                withTimeoutOrNull(8000L) { pageLoaded.await() }

                var deadline = "-"
                var promoCode = "-"
                var minimumDeposit = "-"
                val pollEnd = System.currentTimeMillis() + 10000L

                while (System.currentTimeMillis() < pollEnd) {
                    val renderedData = evalJsOnMain(wv, bodyTextScript)
                    val promo = ScannerParsing.promoCodeFromText(renderedData)
                    if (promo != "-") promoCode = promo
                    val minDeposit = ScannerParsing.minimumDepositFromText(renderedData, promoCode)
                    if (minDeposit != "-") minimumDeposit = minDeposit

                    if (promoCode == "-" || minimumDeposit == "-") {
                        val metadata = evalJsOnMain(wv, metadataScript)
                        if (promoCode == "-") {
                            val fromMeta = ScannerParsing.promoCodeFromText(metadata)
                            if (fromMeta != "-") promoCode = fromMeta
                        }
                        if (minimumDeposit == "-") {
                            val depMeta = ScannerParsing.minimumDepositFromText(metadata, promoCode)
                            if (depMeta != "-") minimumDeposit = depMeta
                        }
                    }

                    var dl = ScannerParsing.deadlineFromRenderedCompletionText(renderedData)
                    if (dl == "-") dl = ScannerParsing.deadlineFromVisibleText(renderedData)
                    if (dl != "-") deadline = dl

                    if (deadline != "-" && promoCode != "-" && minimumDeposit != "-") {
                        val complete = RenderedFields(deadline = deadline, promoCode = promoCode, minimumDeposit = minimumDeposit)
                        storeCache(url, complete)
                        ActivityLog.write("RENDER", "Metadata complete: $url")
                        return@withTimeoutOrNull complete
                    }
                    delay(500)
                }

                val partial = RenderedFields(deadline = deadline, promoCode = promoCode, minimumDeposit = minimumDeposit)
                storeCache(url, partial)
                ActivityLog.write("RENDER", "Finished with partial metadata: $url")
                partial
            }
            if (result == null) {
                ActivityLog.write("TIMEOUT", "Render timed out: $url")
                return RenderedFields()
            }
            return result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ActivityLog.write("ERROR", "Render stopped: $url — ${e.message}")
            return RenderedFields()
        } finally {
            runningCount.decrementAndGet()
            val wv = webView
            if (wv != null) {
                mainHandler.post {
                    try {
                        wv.stopLoading()
                        wv.destroy()
                    } catch (_: Exception) {
                    }
                }
            }
            renderThrottle.release()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun createHeadlessWebView(
        ctx: Context,
        pageLoaded: CompletableDeferred<Boolean>
    ): WebView = withContext(Dispatchers.Main) {
        val wv = WebView(ctx)
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadsImagesAutomatically = false
            blockNetworkImage = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            userAgentString = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/152 Safari/537.36"
        }
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (!pageLoaded.isCompleted) pageLoaded.complete(true)
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true && !pageLoaded.isCompleted) {
                    pageLoaded.complete(false)
                }
            }
        }
        wv
    }

    private suspend fun loadUrlOnMain(wv: WebView, url: String) = withContext(Dispatchers.Main) {
        wv.loadUrl(url)
    }

    private suspend fun evalJsOnMain(wv: WebView, script: String): String {
        val deferred = CompletableDeferred<String>()
        mainHandler.post {
            try {
                wv.evaluateJavascript(script) { raw ->
                    deferred.complete(decodeJsString(raw))
                }
            } catch (_: Exception) {
                deferred.complete("")
            }
        }
        return withTimeoutOrNull(2500L) { deferred.await() } ?: ""
    }

    private fun decodeJsString(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        return try {
            val wrapped = "{\"v\":$raw}"
            (SimpleJson.parseObject(wrapped)["v"] as? String).orEmpty()
        } catch (_: Exception) {
            raw.trim('"')
        }
    }
}
