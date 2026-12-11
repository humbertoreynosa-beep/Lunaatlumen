package com.example.domain

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

data class WebFetchResult(
    val ok: Boolean,
    val url: String,
    val finalUrl: String = url,
    val statusCode: Int = 0,
    val contentType: String = "",
    val title: String = "",
    val body: String = "",
    val bytesRead: Int = 0,
    val headers: Map<String, String> = emptyMap(),
    val errorCode: String? = null,
    val errorMessage: String? = null
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "ok" to ok,
        "url" to url,
        "final_url" to finalUrl,
        "status_code" to statusCode,
        "content_type" to contentType,
        "title" to title,
        "body" to body,
        "bytes_read" to bytesRead,
        "headers" to headers,
        "error_code" to errorCode,
        "error_message" to errorMessage,
        "summary" to if (ok) "Fetched $finalUrl (HTTP $statusCode, $bytesRead bytes)" else (errorMessage ?: "Fetch failed")
    )
}

data class ScrapedLink(
    val text: String,
    val href: String
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "text" to text,
        "href" to href
    )
}

data class WebScrapeResult(
    val ok: Boolean,
    val url: String,
    val finalUrl: String = url,
    val statusCode: Int = 0,
    val title: String = "",
    val metaDescription: String = "",
    val readableText: String = "",
    val headings: List<String> = emptyList(),
    val links: List<ScrapedLink> = emptyList(),
    val tables: List<List<List<String>>> = emptyList(),
    val selectorMatches: List<Map<String, String>> = emptyList(),
    val errorCode: String? = null,
    val errorMessage: String? = null
) {
    val text: String get() = readableText

    fun toMarkdownSummary(): String = buildString {
        appendLine("# ${title.ifBlank { finalUrl }}")
        appendLine("Source: $finalUrl")
        if (metaDescription.isNotBlank()) {
            appendLine()
            appendLine("> $metaDescription")
        }
        if (headings.isNotEmpty()) {
            appendLine()
            appendLine("## Outline")
            headings.take(15).forEach { appendLine("- $it") }
        }
        if (readableText.isNotBlank()) {
            appendLine()
            appendLine("## Content")
            appendLine(readableText)
        }
        if (links.isNotEmpty()) {
            appendLine()
            appendLine("## Links")
            links.take(20).forEach { appendLine("- [${it.text}](${it.href})") }
        }
    }.trim()

    fun toMap(): Map<String, Any?> = mapOf(
        "ok" to ok,
        "url" to url,
        "final_url" to finalUrl,
        "status_code" to statusCode,
        "title" to title,
        "meta_description" to metaDescription,
        "text" to readableText,
        "readable_text" to readableText,
        "headings" to headings,
        "links" to links.map { it.toMap() },
        "tables" to tables,
        "selector_matches" to selectorMatches,
        "error_code" to errorCode,
        "error_message" to errorMessage,
        "summary" to if (ok) "Scraped '${title.ifBlank { finalUrl }}' (${headings.size} headings, ${links.size} links)" else (errorMessage ?: "Scrape failed")
    )
}

data class WebSearchHit(
    val rank: Int,
    val title: String,
    val url: String,
    val snippet: String
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "rank" to rank,
        "title" to title,
        "url" to url,
        "snippet" to snippet
    )
}

data class WebSearchResult(
    val ok: Boolean,
    val query: String,
    val provider: String = "duckduckgo",
    val results: List<WebSearchHit> = emptyList(),
    val errorCode: String? = null,
    val errorMessage: String? = null
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "ok" to ok,
        "query" to query,
        "provider" to provider,
        "count" to results.size,
        "results" to results.map { it.toMap() },
        "error_code" to errorCode,
        "error_message" to errorMessage,
        "summary" to if (ok) "Found ${results.size} result(s) for '$query'" else (errorMessage ?: "Search failed")
    )
}

class SsrfBlockedException(
    val errorCode: String,
    message: String
) : SecurityException(message)

/**
 * SSRF-hardened URL fetcher, Jsoup headless HTML scraper, and web search engine.
 */
class WebBrowserAndScraperEngine(
    private val allowLoopbackForTest: Boolean = false,
    private val searchEndpointOverride: String? = null
) {

    suspend fun fetchUrl(
        rawUrl: String,
        method: String = "GET",
        maxBytes: Int = 262_144,
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        timeoutMs: Int = 15_000
    ): WebFetchResult = withContext(Dispatchers.IO) {
        val cleanUrl = rawUrl.trim()
        val initialUri = validateUrlSyntax(cleanUrl, allowLoopbackForTest).getOrElse { err ->
            val code = (err as? SsrfBlockedException)?.errorCode ?: "INVALID_URL"
            return@withContext WebFetchResult(
                ok = false,
                url = cleanUrl,
                errorCode = code,
                errorMessage = err.message ?: "Blocked URL"
            )
        }

        val normalizedMethod = method.trim().uppercase(Locale.ROOT).ifEmpty { "GET" }
        if (normalizedMethod !in setOf("GET", "HEAD", "POST")) {
            return@withContext WebFetchResult(
                ok = false,
                url = cleanUrl,
                errorCode = "INVALID_METHOD",
                errorMessage = "Unsupported HTTP method '$normalizedMethod'"
            )
        }

        var currentUri = initialUri
        val cappedBytes = maxBytes.coerceIn(1024, 2 * 1024 * 1024)
        val cappedTimeout = timeoutMs.coerceIn(2_000, 30_000)

        for (redirects in 0..MAX_REDIRECTS) {
            try {
                validateResolvedHostAddresses(currentUri.host.orEmpty(), allowLoopbackForTest)
                val conn = (URL(currentUri.toString()).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    requestMethod = normalizedMethod
                    connectTimeout = cappedTimeout
                    readTimeout = cappedTimeout
                    setRequestProperty("User-Agent", DEFAULT_USER_AGENT)
                    setRequestProperty("Accept", "text/html,application/xhtml+xml,application/json,text/plain,*/*;q=0.8")
                    headers.forEach { (k, v) ->
                        if (k.isNotBlank() && !k.equals("Host", ignoreCase = true)) {
                            setRequestProperty(k, v)
                        }
                    }
                    if (normalizedMethod == "POST" && body != null) {
                        doOutput = true
                        outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    }
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")?.trim()
                    conn.disconnect()
                    if (loc.isNullOrEmpty() || redirects >= MAX_REDIRECTS) {
                        return@withContext WebFetchResult(
                            ok = false,
                            url = cleanUrl,
                            finalUrl = currentUri.toString(),
                            statusCode = code,
                            errorCode = "REDIRECT_BLOCKED",
                            errorMessage = if (redirects >= MAX_REDIRECTS) "Too many redirects" else "Redirect missing Location header"
                        )
                    }
                    val nextUri = runCatching { currentUri.resolve(loc) }.getOrNull()
                        ?: return@withContext WebFetchResult(
                            ok = false,
                            url = cleanUrl,
                            finalUrl = currentUri.toString(),
                            statusCode = code,
                            errorCode = "REDIRECT_BLOCKED",
                            errorMessage = "Invalid redirect target '$loc'"
                        )
                    validateUrlSyntax(nextUri.toString(), allowLoopbackForTest).getOrThrow()
                    currentUri = nextUri
                    continue
                }

                val cType = conn.contentType.orEmpty()
                val headerMap = linkedMapOf<String, String>()
                conn.headerFields?.forEach { (k, v) ->
                    if (!k.isNullOrBlank() && !v.isNullOrEmpty()) {
                        headerMap[k] = v.joinToString(", ")
                    }
                }
                val rawBytes = if (normalizedMethod == "HEAD") {
                    ByteArray(0)
                } else {
                    val stream = runCatching { conn.inputStream }.getOrNull() ?: conn.errorStream
                    if (stream != null) readBoundedBytes(stream, cappedBytes) else ByteArray(0)
                }
                conn.disconnect()
                val charset = parseCharset(cType) ?: Charsets.UTF_8
                val rawText = String(rawBytes, charset)
                val title = if (cType.contains("html", ignoreCase = true)) {
                    runCatching { Jsoup.parse(rawText, currentUri.toString()).title() }.getOrDefault("")
                } else ""
                val ok = code in 200..299
                return@withContext WebFetchResult(
                    ok = ok,
                    url = cleanUrl,
                    finalUrl = currentUri.toString(),
                    statusCode = code,
                    contentType = cType,
                    title = title,
                    body = rawText,
                    bytesRead = rawBytes.size,
                    headers = headerMap,
                    errorCode = if (ok) null else "HTTP_$code",
                    errorMessage = if (ok) null else "HTTP status $code from ${currentUri.host}"
                )
            } catch (ssrf: SsrfBlockedException) {
                return@withContext WebFetchResult(
                    ok = false,
                    url = cleanUrl,
                    finalUrl = currentUri.toString(),
                    errorCode = ssrf.errorCode,
                    errorMessage = ssrf.message
                )
            } catch (e: Exception) {
                return@withContext WebFetchResult(
                    ok = false,
                    url = cleanUrl,
                    finalUrl = currentUri.toString(),
                    errorCode = "FETCH_ERROR",
                    errorMessage = e.localizedMessage ?: "Failed to fetch URL"
                )
            }
        }
        return@withContext WebFetchResult(
            ok = false,
            url = cleanUrl,
            finalUrl = currentUri.toString(),
            errorCode = "REDIRECT_BLOCKED",
            errorMessage = "Too many redirects"
        )
    }

    suspend fun scrapePage(
        rawUrl: String,
        cssSelector: String? = null,
        includeLinks: Boolean = true,
        maxLinks: Int = 40,
        maxTextChars: Int = 24_000
    ): WebScrapeResult {
        val fetched = fetchUrl(rawUrl = rawUrl, method = "GET", maxBytes = 512_000)
        if (!fetched.ok && fetched.body.isBlank()) {
            return WebScrapeResult(
                ok = false,
                url = fetched.url,
                finalUrl = fetched.finalUrl,
                statusCode = fetched.statusCode,
                errorCode = fetched.errorCode,
                errorMessage = fetched.errorMessage
            )
        }
        val parsed = parseScrapeHtml(
            html = fetched.body,
            baseUrl = fetched.finalUrl.ifBlank { fetched.url },
            cssSelector = cssSelector,
            includeLinks = includeLinks,
            maxLinks = maxLinks,
            maxTextChars = maxTextChars
        )
        return parsed.copy(
            ok = fetched.ok || parsed.readableText.isNotBlank() || parsed.selectorMatches.isNotEmpty(),
            url = fetched.url,
            finalUrl = fetched.finalUrl,
            statusCode = fetched.statusCode,
            errorCode = if (fetched.ok) null else fetched.errorCode,
            errorMessage = if (fetched.ok) null else fetched.errorMessage
        )
    }

    suspend fun searchWeb(
        query: String,
        maxResults: Int = 8
    ): WebSearchResult {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) {
            return WebSearchResult(
                ok = false,
                query = cleanQuery,
                errorCode = "INVALID_QUERY",
                errorMessage = "Search query cannot be blank."
            )
        }
        val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
        val targetUrl = searchEndpointOverride?.replace("{query}", encoded)
            ?: "$DEFAULT_SEARCH_ENDPOINT?q=$encoded"
        val fetched = fetchUrl(rawUrl = targetUrl, method = "GET", maxBytes = 512_000)
        if (!fetched.ok && fetched.body.isBlank()) {
            return WebSearchResult(
                ok = false,
                query = cleanQuery,
                errorCode = fetched.errorCode ?: "SEARCH_FAILED",
                errorMessage = fetched.errorMessage ?: "Web search request failed."
            )
        }
        val hits = parseDuckDuckGoSearchHtml(fetched.body, maxResults = maxResults.coerceIn(1, 20))
        return WebSearchResult(
            ok = true,
            query = cleanQuery,
            provider = "duckduckgo",
            results = hits
        )
    }

    companion object {
        private const val DEFAULT_USER_AGENT = "Luna.OsX/5.0 (Android; HeadlessScraper)"
        private const val MAX_REDIRECTS = 5
        private const val DEFAULT_SEARCH_ENDPOINT = "https://html.duckduckgo.com/html/"

        val defaultInstance: WebBrowserAndScraperEngine by lazy { WebBrowserAndScraperEngine() }

        private val BLOCKED_HOSTNAMES = setOf(
            "localhost",
            "localhost.localdomain",
            "ip6-localhost",
            "ip6-loopback",
            "metadata",
            "metadata.google.internal",
            "metadata.goog",
            "instance-data"
        )

        fun normalizeBrowserInputUrl(rawInput: String): String {
            val trimmed = rawInput.trim()
            if (trimmed.isEmpty()) return ""
            if (trimmed.contains("://") || trimmed.startsWith("javascript:", ignoreCase = true) ||
                trimmed.startsWith("data:", ignoreCase = true) || trimmed.startsWith("about:", ignoreCase = true)
            ) {
                return trimmed
            }
            return if (!trimmed.contains(" ") && trimmed.contains(".")) {
                "https://$trimmed"
            } else {
                val q = URLEncoder.encode(trimmed, "UTF-8")
                "$DEFAULT_SEARCH_ENDPOINT?q=$q"
            }
        }

        fun validateUrlSyntax(
            rawUrl: String,
            allowLoopbackForTest: Boolean = false
        ): Result<URI> {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) {
                return Result.failure(SsrfBlockedException("INVALID_URL", "URL cannot be empty."))
            }
            val uri = try {
                URI(trimmed)
            } catch (e: Exception) {
                return Result.failure(SsrfBlockedException("INVALID_URL", "Malformed URL: ${e.message}"))
            }
            val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
            if (scheme != "http" && scheme != "https") {
                return Result.failure(
                    SsrfBlockedException(
                        "SSRF_BLOCKED",
                        "Blocked unsafe URL scheme '$scheme'. Only http and https are permitted."
                    )
                )
            }
            val host = uri.host?.trim()?.trimStart('[')?.trimEnd(']')?.lowercase(Locale.ROOT).orEmpty()
            if (host.isEmpty()) {
                return Result.failure(SsrfBlockedException("INVALID_URL", "URL is missing a host."))
            }
            if (!allowLoopbackForTest) {
                if (host in BLOCKED_HOSTNAMES || host.endsWith(".local") || host.endsWith(".internal") || host.endsWith(".localhost")) {
                    return Result.failure(
                        SsrfBlockedException("SSRF_BLOCKED", "Blocked private or internal host '$host'.")
                    )
                }
                if (isIpLiteral(host)) {
                    val parsed = runCatching { InetAddress.getByName(host) }.getOrNull()
                    if (parsed == null || !isPublicInetAddress(parsed)) {
                        return Result.failure(
                            SsrfBlockedException("SSRF_BLOCKED", "Blocked private, loopback, or metadata IP '$host'.")
                        )
                    }
                }
            }
            return Result.success(uri)
        }

        internal fun validateResolvedHostAddresses(
            host: String,
            allowLoopbackForTest: Boolean = false
        ) {
            val cleanHost = host.trim().trimStart('[').trimEnd(']').lowercase(Locale.ROOT)
            if (allowLoopbackForTest && (cleanHost == "127.0.0.1" || cleanHost == "::1" || cleanHost == "localhost")) {
                return
            }
            if (!allowLoopbackForTest && (cleanHost in BLOCKED_HOSTNAMES || cleanHost.endsWith(".local") || cleanHost.endsWith(".internal"))) {
                throw SsrfBlockedException("SSRF_BLOCKED", "Blocked internal host '$cleanHost'.")
            }
            val addresses = InetAddress.getAllByName(cleanHost)
            if (addresses.isEmpty()) {
                throw SsrfBlockedException("INVALID_URL", "Could not resolve host '$cleanHost'.")
            }
            for (addr in addresses) {
                val permitted = if (allowLoopbackForTest) {
                    addr.isLoopbackAddress || isPublicInetAddress(addr)
                } else {
                    isPublicInetAddress(addr)
                }
                if (!permitted) {
                    throw SsrfBlockedException(
                        "SSRF_BLOCKED",
                        "Host '$cleanHost' resolved to non-public address ${addr.hostAddress}."
                    )
                }
            }
        }

        private fun isIpLiteral(host: String): Boolean {
            val v4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
            return v4.matches(host) || host.contains(":")
        }

        internal fun isPublicInetAddress(addr: InetAddress): Boolean {
            if (addr.isAnyLocalAddress ||
                addr.isLoopbackAddress ||
                addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress ||
                addr.isMulticastAddress
            ) {
                return false
            }
            when (addr) {
                is Inet4Address -> {
                    val b = addr.address
                    val o0 = b[0].toInt() and 0xFF
                    val o1 = b[1].toInt() and 0xFF
                    if (o0 == 0 || o0 == 10 || o0 == 127) return false
                    if (o0 == 100 && o1 in 64..127) return false
                    if (o0 == 169 && o1 == 254) return false
                    if (o0 == 172 && o1 in 16..31) return false
                    if (o0 == 192 && o1 == 168) return false
                    if (o0 >= 224) return false
                }
                is Inet6Address -> {
                    val b = addr.address
                    val first = b[0].toInt() and 0xFF
                    if ((first and 0xFE) == 0xFC) return false
                    if (first == 0xFE && (b[1].toInt() and 0xC0) == 0x80) return false
                }
            }
            return true
        }

        fun parseScrapeHtml(
            html: String,
            baseUrl: String,
            cssSelector: String? = null,
            includeLinks: Boolean = true,
            maxLinks: Int = 40,
            maxTextChars: Int = 24_000
        ): WebScrapeResult {
            val doc: Document = Jsoup.parse(html, baseUrl)
            doc.select("script, style, noscript, svg").remove()
            val title = doc.title().trim()
            val metaDesc = doc.selectFirst("meta[name=description]")?.attr("content")?.trim()
                ?: doc.selectFirst("meta[property=og:description]")?.attr("content")?.trim().orEmpty()
            val headings = doc.select("h1, h2, h3")
                .map { it.text().trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(30)
            val tables = doc.select("table").take(10).mapNotNull { tbl ->
                val rows = tbl.select("tr").take(40).mapNotNull { tr ->
                    val cells = tr.select("th, td").map { it.text().trim() }.filter { it.isNotEmpty() }
                    cells.takeIf { it.isNotEmpty() }
                }
                rows.takeIf { it.isNotEmpty() }
            }
            val cleanText = (doc.body()?.text() ?: doc.text()).trim().take(maxTextChars.coerceIn(500, 100_000))
            val selected = if (!cssSelector.isNullOrBlank()) {
                runCatching {
                    doc.select(cssSelector.trim())
                        .mapNotNull { el ->
                            val t = el.text().trim()
                            if (t.isEmpty()) null
                            else mapOf(
                                "tag" to el.tagName().lowercase(Locale.ROOT),
                                "text" to t
                            )
                        }
                        .take(50)
                }.getOrDefault(emptyList())
            } else emptyList()
            val links = if (includeLinks) {
                doc.select("a[href]")
                    .mapNotNull { el ->
                        val href = el.absUrl("href").ifBlank { el.attr("href") }.trim()
                        if (href.isEmpty() || href.startsWith("#") || href.startsWith("javascript:", ignoreCase = true)) {
                            null
                        } else {
                            val txt = el.text().trim().ifEmpty { href }
                            ScrapedLink(text = txt.take(120), href = href)
                        }
                    }
                    .distinctBy { it.href }
                    .take(maxLinks.coerceIn(1, 100))
            } else emptyList()

            return WebScrapeResult(
                ok = true,
                url = baseUrl,
                finalUrl = baseUrl,
                statusCode = 200,
                title = title,
                metaDescription = metaDesc,
                readableText = cleanText,
                headings = headings,
                links = links,
                tables = tables,
                selectorMatches = selected
            )
        }

        fun parseDuckDuckGoSearchHtml(html: String, maxResults: Int = 8): List<WebSearchHit> {
            val doc = Jsoup.parse(html)
            val out = mutableListOf<WebSearchHit>()

            val containers = doc.select("div.result, div.web-result")
            for (el in containers) {
                val anchor = el.selectFirst("a.result__a") ?: el.selectFirst("a[href]") ?: continue
                val rawHref = anchor.attr("href").trim()
                val cleanUrl = unwrapDuckDuckGoHref(rawHref)
                if (cleanUrl.isBlank()) continue
                val title = anchor.text().trim().ifEmpty { cleanUrl }
                val snippet = el.selectFirst(".result__snippet")?.text()?.trim().orEmpty()
                out += WebSearchHit(rank = out.size + 1, title = title, url = cleanUrl, snippet = snippet)
                if (out.size >= maxResults) return out
            }

            if (out.isEmpty()) {
                val liteLinks = doc.select("a.result-link")
                for (anchor in liteLinks) {
                    val cleanUrl = unwrapDuckDuckGoHref(anchor.attr("href").trim())
                    if (cleanUrl.isBlank()) continue
                    val title = anchor.text().trim().ifEmpty { cleanUrl }
                    val snippet = anchor.parent()?.parent()?.nextElementSibling()?.selectFirst(".result-snippet")?.text()?.trim().orEmpty()
                    out += WebSearchHit(rank = out.size + 1, title = title, url = cleanUrl, snippet = snippet)
                    if (out.size >= maxResults) break
                }
            }
            return out
        }

        private fun unwrapDuckDuckGoHref(rawHref: String): String {
            if (rawHref.isBlank()) return ""
            val normalized = if (rawHref.startsWith("//")) "https:$rawHref" else rawHref
            val idx = normalized.indexOf("uddg=")
            if (idx >= 0) {
                val sub = normalized.substring(idx + 5).substringBefore('&')
                val decoded = runCatching { URLDecoder.decode(sub, "UTF-8") }.getOrNull().orEmpty()
                if (decoded.startsWith("http://") || decoded.startsWith("https://")) {
                    return decoded
                }
            }
            return if (normalized.startsWith("http://") || normalized.startsWith("https://")) normalized else ""
        }

        private fun readBoundedBytes(stream: java.io.InputStream, maxBytes: Int): ByteArray {
            val buffer = ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            var total = 0
            stream.use { input ->
                while (total < maxBytes) {
                    val remaining = maxBytes - total
                    val read = input.read(chunk, 0, minOf(chunk.size, remaining))
                    if (read <= 0) break
                    buffer.write(chunk, 0, read)
                    total += read
                }
            }
            return buffer.toByteArray()
        }

        private fun parseCharset(contentType: String): java.nio.charset.Charset? {
            val match = Regex("""charset=([A-Za-z0-9._-]+)""", RegexOption.IGNORE_CASE).find(contentType)
                ?: return null
            return runCatching { java.nio.charset.Charset.forName(match.groupValues[1]) }.getOrNull()
        }
    }
}
