package com.example.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicReference

data class WebSearchResultItem(
    val title: String,
    val url: String,
    val snippet: String
)

/**
 * Local HTTP web tools for the agent (`web_search`, `fetch_url`, `download_file`).
 * Uses standard HttpURLConnection (zero API keys, zero extra deps), enforces the
 * Internet kill-switch, validates every URL & redirect hop against private/local IPs,
 * caps timeouts and payload sizes, and frames all returned text as untrusted data.
 */
class WebTools(
    private val fileTool: WorkspaceFileTool,
    private val isInternetEnabled: () -> Boolean,
    private val resolveDnsForValidation: Boolean = true
) {
    private val activeConnection = AtomicReference<HttpURLConnection?>(null)

    fun stopActiveRequest() {
        activeConnection.getAndSet(null)?.let { conn ->
            runCatching { conn.disconnect() }
        }
    }

    fun requireInternetEnabled() {
        if (!isInternetEnabled()) {
            throw IllegalStateException("الاتصال بالإنترنت متوقف حالياً عبر زر الأمان.")
        }
    }

    suspend fun webSearch(
        query: String,
        maxResults: Int = DEFAULT_MAX_SEARCH_RESULTS
    ): String = withContext(Dispatchers.IO) {
        requireInternetEnabled()
        val trimmed = query.trim()
        require(trimmed.isNotEmpty()) { "عبارة البحث فارغة." }
        val safeMax = maxResults.coerceIn(1, 10)
        val encoded = URLEncoder.encode(trimmed, Charsets.UTF_8.name())
        val searchUrl = "https://html.duckduckgo.com/html/?q=$encoded"

        val (_, bodyText) = fetchTextWithRedirects(
            initialUrl = searchUrl,
            maxBytes = MAX_HTML_BYTES,
            timeoutMs = NETWORK_TIMEOUT_MS
        )
        val items = parseDuckDuckGoResults(bodyText, safeMax)
        if (items.isEmpty()) {
            return@withContext WebUrlSafety.wrapUntrustedWebData(
                source = "web_search:$trimmed",
                content = "لم يتم العثور على نتائج نصية واضحة للاستعلام: $trimmed"
            )
        }
        val formatted = buildString {
            append("نتائج البحث عن: ")
            append(trimmed)
            append("\n")
            items.forEachIndexed { index, item ->
                append("${index + 1}) ${item.title}\n")
                append("   الرابط: ${item.url}\n")
                if (item.snippet.isNotBlank()) {
                    append("   ملخص: ${item.snippet}\n")
                }
            }
        }.trim()
        WebUrlSafety.wrapUntrustedWebData(
            source = "web_search:$trimmed",
            content = formatted
        )
    }

    suspend fun fetchUrl(
        rawUrl: String,
        maxChars: Int = DEFAULT_MAX_PAGE_CHARS
    ): String = withContext(Dispatchers.IO) {
        requireInternetEnabled()
        val safeMax = maxChars.coerceIn(500, 30_000)
        val (finalUrl, bodyText) = fetchTextWithRedirects(
            initialUrl = rawUrl.trim(),
            maxBytes = MAX_HTML_BYTES,
            timeoutMs = NETWORK_TIMEOUT_MS
        )
        val extracted = if (looksLikeHtml(bodyText)) {
            WebUrlSafety.extractReadableTextFromHtml(bodyText, maxChars = safeMax)
        } else {
            val trimmed = bodyText.trim()
            if (trimmed.length > safeMax) trimmed.take(safeMax) + "\n...(تم اقتطاع النص عند $safeMax حرف)" else trimmed
        }
        val header = if (extracted.isBlank()) {
            "(الصفحة لا تحتوي على نص واضح؛ قد تعتمد على JavaScript — جرّب مهارة webview_fetch.)"
        } else {
            extracted
        }
        WebUrlSafety.wrapUntrustedWebData(
            source = finalUrl,
            content = header
        )
    }

    suspend fun downloadFile(
        rawUrl: String,
        relativePath: String,
        maxBytes: Long = MAX_DOWNLOAD_BYTES
    ): String = withContext(Dispatchers.IO) {
        requireInternetEnabled()
        val cleanRel = relativePath.trim()
        require(cleanRel.isNotEmpty()) { "المعامل 'path' مطلوب لتحديد اسم الملف داخل مساحة العمل." }
        if (WebUrlSafety.isBlockedDownloadExtension(cleanRel)) {
            throw SecurityException("مرفوض أمنياً: لا يُسمح بتنزيل ملفات تنفيذية أو برمجية قابلة للتحميل الديناميكي ($cleanRel).")
        }

        val destFile = fileTool.resolveSafePath(cleanRel)
        val conn = openValidatedConnection(rawUrl.trim(), NETWORK_TIMEOUT_MS)
        activeConnection.set(conn)
        val tempFile = File(destFile.parentFile ?: fileTool.activeWorkingDir, ".dl_${System.currentTimeMillis()}.tmp")
        try {
            val finalUrl = conn.url.toString()
            if (WebUrlSafety.isBlockedDownloadExtension(conn.url.path.orEmpty())) {
                throw SecurityException("مرفوض أمنياً: امتداد الملف على الخادم محظور (${conn.url.path}).")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("فشل التنزيل: استجابة الخادم HTTP $code من $finalUrl")
            }
            val contentLength = conn.contentLengthLong
            if (contentLength > maxBytes) {
                throw IOException("حجم الملف (${contentLength} بايت) يتجاوز الحد الأقصى المسموح ($maxBytes بايت).")
            }
            destFile.parentFile?.mkdirs()
            var totalRead = 0L
            conn.inputStream.use { input ->
                tempFile.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        requireInternetEnabled()
                        val read = input.read(buffer)
                        if (read == -1) break
                        totalRead += read
                        if (totalRead > maxBytes) {
                            throw IOException("تجاوز حجم التنزيل الحد الأقصى المسموح ($maxBytes بايت).")
                        }
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (destFile.exists()) destFile.delete()
            if (!tempFile.renameTo(destFile)) {
                tempFile.copyTo(destFile, overwrite = true)
                tempFile.delete()
            }
            val summary = "تم تنزيل الملف بنجاح داخل مجلد العمل:\nالمسار: $cleanRel\nالحجم: $totalRead بايت\nالمصدر: $finalUrl"
            WebUrlSafety.wrapUntrustedWebData(source = finalUrl, content = summary)
        } catch (e: Exception) {
            if (tempFile.exists()) tempFile.delete()
            throw e
        } finally {
            activeConnection.compareAndSet(conn, null)
            runCatching { conn.disconnect() }
        }
    }

    internal fun parseDuckDuckGoResults(html: String, maxResults: Int): List<WebSearchResultItem> {
        val results = mutableListOf<WebSearchResultItem>()
        val links = DDG_RESULT_LINK_REGEX.findAll(html).toList()
        val snippets = DDG_SNIPPET_REGEX.findAll(html).map {
            WebUrlSafety.extractReadableTextFromHtml(it.groupValues[1], maxChars = 320)
        }.toList()

        links.forEachIndexed { idx, match ->
            if (results.size >= maxResults) return@forEachIndexed
            val rawHref = WebUrlSafety.decodeHtmlEntities(match.groupValues[1]).trim()
            val resolvedUrl = resolveDuckDuckGoHref(rawHref) ?: return@forEachIndexed
            val schemeCheck = WebUrlSafety.validateUrl(resolvedUrl, resolveDns = false)
            if (schemeCheck.isFailure) return@forEachIndexed
            val title = WebUrlSafety.extractReadableTextFromHtml(match.groupValues[2], maxChars = 200)
                .ifBlank { resolvedUrl }
            val snippet = snippets.getOrNull(idx).orEmpty()
            results.add(WebSearchResultItem(title = title, url = resolvedUrl, snippet = snippet))
        }
        return results
    }

    private fun resolveDuckDuckGoHref(rawHref: String): String? {
        if (rawHref.startsWith("//")) return "https:$rawHref"
        if (rawHref.startsWith("http://") || rawHref.startsWith("https://")) {
            val uddg = runCatching {
                val query = URI(rawHref).rawQuery.orEmpty()
                query.split("&")
                    .firstOrNull { it.startsWith("uddg=") }
                    ?.removePrefix("uddg=")
                    ?.let { URLDecoder.decode(it, Charsets.UTF_8.name()) }
            }.getOrNull()
            return uddg?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: rawHref
        }
        if (rawHref.startsWith("/l/?") || rawHref.contains("uddg=")) {
            val query = rawHref.substringAfter('?', "")
            val uddg = query.split("&")
                .firstOrNull { it.startsWith("uddg=") }
                ?.removePrefix("uddg=")
                ?.let { runCatching { URLDecoder.decode(it, Charsets.UTF_8.name()) }.getOrNull() }
            if (!uddg.isNullOrBlank() && (uddg.startsWith("http://") || uddg.startsWith("https://"))) {
                return uddg
            }
        }
        return null
    }

    private fun fetchTextWithRedirects(
        initialUrl: String,
        maxBytes: Int,
        timeoutMs: Int
    ): Pair<String, String> {
        val conn = openValidatedConnection(initialUrl, timeoutMs)
        activeConnection.set(conn)
        try {
            val finalUrl = conn.url.toString()
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("فشل جلب الصفحة: HTTP $code من $finalUrl")
            }
            val contentType = conn.contentType?.lowercase().orEmpty()
            val charsetName = Regex("""charset=([a-zA-Z0-9\-_]+)""")
                .find(contentType)
                ?.groupValues?.getOrNull(1)
                ?: Charsets.UTF_8.name()
            val charset = runCatching { charset(charsetName) }.getOrDefault(Charsets.UTF_8)

            val out = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    requireInternetEnabled()
                    val read = input.read(buf)
                    if (read == -1) break
                    val remaining = maxBytes - total
                    if (remaining <= 0) break
                    val toWrite = read.coerceAtMost(remaining)
                    out.write(buf, 0, toWrite)
                    total += toWrite
                }
            }
            return finalUrl to out.toString(charset.name())
        } finally {
            activeConnection.compareAndSet(conn, null)
            runCatching { conn.disconnect() }
        }
    }

    private fun openValidatedConnection(initialUrl: String, timeoutMs: Int): HttpURLConnection {
        var currentUrl = initialUrl
        repeat(MAX_REDIRECTS + 1) { hop ->
            requireInternetEnabled()
            val validated = WebUrlSafety.validateUrl(currentUrl, resolveDns = resolveDnsForValidation)
                .getOrThrow()
            val conn = (URL(validated.toString()).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.7")
                setRequestProperty("Accept-Language", "ar,en;q=0.8")
            }
            val code = conn.responseCode
            if (code in REDIRECT_CODES) {
                val location = conn.getHeaderField("Location")
                runCatching { conn.disconnect() }
                if (location.isNullOrBlank()) {
                    throw IOException("إعادة توجيه HTTP $code بدون عنوان Location.")
                }
                if (hop == MAX_REDIRECTS) {
                    throw IOException("تم تجاوز الحد الأقصى لإعادة التوجيه ($MAX_REDIRECTS).")
                }
                currentUrl = validated.resolve(location).toString()
            } else {
                return conn
            }
        }
        throw IOException("تعذر الاتصال بالرابط.")
    }

    private fun looksLikeHtml(text: String): Boolean {
        val sample = text.take(1500).lowercase()
        return sample.contains("<html") || sample.contains("<body") ||
            sample.contains("<div") || sample.contains("<p") || sample.contains("<!doctype html")
    }

    companion object {
        const val NETWORK_TIMEOUT_MS = 25_000
        const val MAX_HTML_BYTES = 1_500_000
        const val MAX_DOWNLOAD_BYTES = 15L * 1024L * 1024L
        const val DEFAULT_MAX_SEARCH_RESULTS = 5
        const val DEFAULT_MAX_PAGE_CHARS = 12_000
        private const val MAX_REDIRECTS = 5
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Mobile Safari/537.36"

        private val DDG_RESULT_LINK_REGEX = Regex(
            """<a[^>]*class="[^"]*result__a[^"]*"[^>]*href="([^"]+)"[^>]*>([\s\S]*?)</a>""",
            RegexOption.IGNORE_CASE
        )
        private val DDG_SNIPPET_REGEX = Regex(
            """<a[^>]*class="[^"]*result__snippet[^"]*"[^>]*>([\s\S]*?)</a>|<div[^>]*class="[^"]*result__snippet[^"]*"[^>]*>([\s\S]*?)</div>""",
            RegexOption.IGNORE_CASE
        )
    }
}
