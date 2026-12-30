package com.nucdroid.app.nuclei

import okhttp3.Request
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/** Respons HTTP mentah untuk crawler DAST (dipisah agar bisa diuji tanpa jaringan). */
data class DastHttpResponse(
    val code: Int,
    val body: String,
    val location: String?,
    val error: String? = null,
    /** Terisi jika validasi TLS normal menolak sertifikat target (diterima mode scanner). */
    val certIssue: String? = null
) {
    val sizeBytes: Int get() = body.toByteArray(Charsets.UTF_8).size
}

interface DastHttpFetcher {
    fun fetch(url: String): DastHttpResponse?
}

/**
 * Fetcher produksi: memakai ScannerHttpClient (trust-all untuk target scan),
 * timeout 5 detik per request, redirect diikuti manual oleh crawler. HTTP/1.1
 * dipaksa karena sebagian target (mis. demo.testfire.net) bermasalah saat
 * negosiasi HTTP/2.
 */
class OkHttpDastFetcher(proxyUrl: String? = null) : DastHttpFetcher {

    private val client = ScannerHttpClient.newClient(proxyUrl)
    private val checkedHosts = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    var certificateIssue: String? = null
        private set

    override fun fetch(url: String): DastHttpResponse? {
        checkCertificateOnce(url)
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", DastCrawler.NUCLEI_USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                var readError: String? = null
                val body = if (response.code in 200..299) {
                    runCatching { response.peekBody(MAX_BODY_BYTES).string() }
                        .getOrElse { error ->
                            readError = error.message?.takeIf { it.isNotBlank() }
                                ?: error.javaClass.simpleName
                            ""
                        }
                } else {
                    ""
                }
                DastHttpResponse(
                    code = response.code,
                    body = body,
                    location = response.header("Location"),
                    error = readError,
                    certIssue = certificateIssue
                )
            }
        } catch (error: Exception) {
            DastHttpResponse(
                code = 0,
                body = "",
                location = null,
                error = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName,
                certIssue = certificateIssue
            )
        }
    }

    private fun checkCertificateOnce(url: String) {
        val uri = runCatching { URI(url) }.getOrNull() ?: return
        if (!uri.scheme.equals("https", ignoreCase = true)) return
        val host = uri.host ?: return
        val port = if (uri.port > 0) uri.port else 443
        val key = "$host:$port"
        if (!checkedHosts.add(key)) return
        val issue = ScannerHttpClient.validateCertificate(host, port)
        if (!issue.isNullOrBlank()) certificateIssue = issue
    }

    private companion object {
        const val MAX_BODY_BYTES = 512L * 1024L
    }
}

data class DastDiscoveryResult(
    val urls: List<String>,
    val skippedPostForms: Int,
    val requestsMade: Int,
    val usedFallback: Boolean,
    val crawlerSkipped: Boolean,
    val alreadyParameterized: Boolean,
    val visitedPages: Int = 0,
    val totalLinks: Int = 0,
    val totalForms: Int = 0,
    val parameterizedFound: Int = 0
)

/**
 * Crawler sederhana sebelum DAST: mengambil halaman utama, mengumpulkan semua
 * link (a/frame/iframe/meta refresh) dan form, lalu mengunjungi maksimal 10
 * halaman turunan sesuai prioritas. Total request crawler + verifikasi fallback
 * dibatasi 25 dan setiap request timeout 5 detik.
 */
object DastCrawler {

    /** User-Agent default Nuclei (terverifikasi dari request Nuclei v3.11.1). */
    const val NUCLEI_USER_AGENT =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/117.0.0.0 Safari/537.36"

    const val FUZZING_NOT_RUNNING_MESSAGE =
        "Fuzzing sepertinya tidak berjalan, request terlalu sedikit. " +
            "Target mungkin tidak punya parameter yang bisa disuntik. " +
            "Coba masukkan URL berparameter, contoh /search?query=test"

    const val MAX_REQUESTS = 25
    const val MAX_CHILD_PAGES = 10
    const val MAX_URLS = 20
    const val MAX_REDIRECTS = ScannerHttpClient.MAX_REDIRECTS
    const val REQUEST_TIMEOUT_SECONDS = 5

    val PRIORITY_PARAMS = listOf(
        "q", "query", "search", "keyword", "id", "page", "name", "input",
        "term", "cat", "product", "user", "file", "url", "redirect"
    )

    /** Prioritas halaman turunan: kata pada path lebih dulu daripada ekstensi. */
    val PRIORITY_PATH_WORDS = listOf(
        "search", "cari", "query", "product", "item", "detail", "article",
        "news", "page", "category", "user", "profile"
    )

    val PRIORITY_EXTENSIONS = listOf(".jsp", ".php", ".asp", ".aspx")

    val DANGEROUS_PATH_WORDS = listOf(
        "logout", "log-out", "signout", "delete", "remove", "destroy", "drop"
    )

    val GUESS_PATHS = listOf(
        "/search?q=test",
        "/search?query=test",
        "/index.php?q=test",
        "/index.php?id=1",
        "/?q=test",
        "/?s=test",
        "/?search=test",
        "/product?id=1",
        "/item?id=1",
        "/page?id=1",
        "/search.jsp?query=test",
        "/search.php?q=test",
        "/search.aspx?q=test",
        "/search.asp?q=test"
    )

    private val EXCLUDED_INPUT_TYPES = setOf("submit", "button", "image", "file", "password", "reset")
    private val PAGE_EXTENSIONS = setOf("jsp", "php", "html", "htm", "asp", "aspx", "do", "action", "cgi", "cfm")
    private val ASSET_EXTENSIONS = setOf(
        "css", "js", "mjs", "png", "jpg", "jpeg", "gif", "svg", "ico", "webp",
        "pdf", "zip", "gz", "rar", "7z", "woff", "woff2", "ttf", "eot", "mp4",
        "mp3", "avi", "mov", "xml", "json", "txt", "map"
    )

    private data class Candidate(
        val url: String,
        val paramNames: List<String>,
        val score: Int,
        val order: Int
    )

    private data class FormInfo(
        val action: String,
        val method: String,
        val params: List<Pair<String, String>>
    )

    private data class PageParse(
        val parameterizedLinks: List<String>,
        val childLinks: List<String>,
        val forms: List<FormInfo>,
        val linkCount: Int
    )

    private data class FetchOutcome(
        val requestedUrl: String,
        val finalUrl: String,
        val code: Int,
        val body: String,
        val error: String?
    )

    private data class ChildEntry(
        val url: String,
        val priority: Int,
        val order: Int
    )

    fun discover(
        targetUrl: String,
        fetcher: DastHttpFetcher? = null,
        onLog: (String) -> Unit = {}
    ): DastDiscoveryResult {
        val target = targetUrl.trim()
        if (target.isEmpty()) {
            return DastDiscoveryResult(emptyList(), 0, 0, false, false, false)
        }
        if (target.contains("?")) {
            return DastDiscoveryResult(
                urls = listOf(target),
                skippedPostForms = 0,
                requestsMade = 0,
                usedFallback = false,
                crawlerSkipped = true,
                alreadyParameterized = true
            )
        }

        val startUri = runCatching { URI(target) }.getOrNull()
        val targetHost = startUri?.host?.lowercase()
        if (startUri == null || targetHost.isNullOrBlank()) {
            onLog("[DAST-CRAWL] URL target tidak valid: $target")
            val origin = originOf(target)
            val guesses = if (origin != null) GUESS_PATHS.map { origin + it } else emptyList()
            return DastDiscoveryResult(
                urls = guesses.ifEmpty { listOf(target) },
                skippedPostForms = 0,
                requestsMade = 0,
                usedFallback = true,
                crawlerSkipped = false,
                alreadyParameterized = false
            )
        }

        val http = fetcher ?: OkHttpDastFetcher()
        var budget = MAX_REQUESTS
        var requestsMade = 0
        var skippedPostForms = 0
        var visitedPages = 0
        var totalLinks = 0
        var totalForms = 0
        var childOrder = 0
        var certWarningLogged = false

        fun logCertIssueOnce(issue: String?) {
            if (certWarningLogged || issue.isNullOrBlank()) return
            certWarningLogged = true
            onLog("[DAST-CRAWL] Sertifikat target bermasalah/tidak terpercaya, tetap dilanjutkan mode scanner.")
            onLog("[DAST-CRAWL] Detail sertifikat: $issue")
        }

        val candidates = LinkedHashMap<String, Candidate>()
        val childMap = LinkedHashMap<String, ChildEntry>()
        val visitedKeys = mutableSetOf<String>()

        fun addCandidate(raw: String) {
            val normalized = normalizeCandidate(raw, targetHost) ?: return
            val names = paramNamesOf(normalized)
            if (names.isEmpty()) return
            val key = dedupeKey(normalized)
            if (candidates.containsKey(key)) return
            val score = priorityScore(names)
            candidates[key] = Candidate(normalized, names, score, candidates.size)
        }

        fun addChildren(links: List<String>) {
            links.forEach { link ->
                val key = link.substringBefore('#').substringBefore('?')
                if (key in visitedKeys) return@forEach
                if (childMap.containsKey(key)) return@forEach
                childMap[key] = ChildEntry(link, childPriority(link), childOrder++)
            }
        }

        fun fetchPage(url: String): FetchOutcome {
            var current = url
            var redirects = 0
            while (true) {
                if (budget <= 0) {
                    val message = "anggaran request ($MAX_REQUESTS) habis"
                    onLog("[DAST-CRAWL] GET $current -> GAGAL: $message")
                    return FetchOutcome(url, current, 0, "", message)
                }
                budget--
                requestsMade++
                val response = http.fetch(current)
                if (response == null) {
                    val message = "tidak ada respons dari fetcher"
                    onLog("[DAST-CRAWL] GET $current -> GAGAL: $message")
                    return FetchOutcome(url, current, 0, "", message)
                }
                logCertIssueOnce(response.certIssue)
                if (!response.error.isNullOrBlank()) {
                    onLog("[DAST-CRAWL] GET $current -> GAGAL: ${response.error}")
                    return FetchOutcome(url, current, response.code, "", response.error)
                }
                if (response.code in 300..399) {
                    val location = response.location
                    if (location.isNullOrBlank()) {
                        onLog("[DAST-CRAWL] GET $current -> status ${response.code}, redirect tanpa Location")
                        return FetchOutcome(url, current, response.code, "", "redirect tanpa Location")
                    }
                    if (redirects >= MAX_REDIRECTS) {
                        onLog("[DAST-CRAWL] GET $current -> status ${response.code}, redirect melebihi batas $MAX_REDIRECTS")
                        return FetchOutcome(url, current, response.code, "", "redirect melebihi batas")
                    }
                    val next = resolveUrl(current, location)
                    if (next == null) {
                        onLog("[DAST-CRAWL] GET $current -> status ${response.code}, Location tidak valid: $location")
                        return FetchOutcome(url, current, response.code, "", "Location tidak valid")
                    }
                    if (hostOf(next) != targetHost) {
                        onLog("[DAST-CRAWL] GET $current -> status ${response.code}, redirect ke host lain dihentikan: $next")
                        return FetchOutcome(url, current, response.code, "", "redirect ke host lain")
                    }
                    onLog("[DAST-CRAWL] GET $current -> status ${response.code}, redirect ke $next")
                    current = next
                    redirects++
                    continue
                }
                return FetchOutcome(url, current, response.code, response.body, null)
            }
        }

        fun consumePage(outcome: FetchOutcome): PageParse? {
            // Setiap percobaan GET dihitung sebagai halaman yang dikunjungi, termasuk
            // yang gagal, supaya ringkasan tidak pernah salah melaporkan 0 halaman.
            visitedPages++
            if (outcome.code == 0) {
                // Error jaringan/TLS sudah dicatat sebagai baris GAGAL di fetchPage.
                return null
            }
            if (outcome.code !in 200..299) {
                onLog(
                    "[DAST-CRAWL] GET ${outcome.requestedUrl} -> status ${outcome.code}, " +
                        "final URL ${outcome.finalUrl}, ukuran HTML 0 byte, link ditemukan 0, form ditemukan 0"
                )
                return null
            }
            val parsed = parsePage(outcome.finalUrl, outcome.body, targetHost)
            onLog(
                "[DAST-CRAWL] GET ${outcome.requestedUrl} -> status ${outcome.code}, " +
                    "final URL ${outcome.finalUrl}, ukuran HTML ${outcome.body.toByteArray(Charsets.UTF_8).size} byte, " +
                    "link ditemukan ${parsed.linkCount}, form ditemukan ${parsed.forms.size}"
            )
            parsed.parameterizedLinks.forEach { addCandidate(it) }
            parsed.forms.forEach { form ->
                if (form.params.isEmpty()) return@forEach
                if (form.method.equals("post", ignoreCase = true)) {
                    skippedPostForms++
                    return@forEach
                }
                val base = form.action.substringBefore('#').substringBefore('?')
                val existingQuery = form.action.substringAfter('?', "").substringBefore('#')
                val params = mutableListOf<Pair<String, String>>()
                if (existingQuery.isNotBlank()) {
                    existingQuery.split('&').forEach { pair ->
                        val name = pair.substringBefore('=')
                        val value = pair.substringAfter('=', "")
                        if (name.isNotBlank()) params.add(decode(name) to decode(value))
                    }
                }
                params.addAll(form.params)
                val query = params.joinToString("&") { (name, value) ->
                    encode(name) + "=" + encode(value)
                }
                addCandidate("$base?$query")
            }
            totalLinks += parsed.linkCount
            totalForms += parsed.forms.size
            return parsed
        }

        onLog(
            "[DAST-CRAWL] Mulai crawler: target=$target, maks $MAX_CHILD_PAGES halaman turunan, " +
                "$MAX_REQUESTS request, timeout $REQUEST_TIMEOUT_SECONDS detik"
        )

        val mainOutcome = fetchPage(target)
        val mainParsed = consumePage(mainOutcome)
        visitedKeys.add(target.substringBefore('#').substringBefore('?'))
        if (mainParsed != null) {
            addChildren(mainParsed.childLinks)
        }

        var childVisited = 0
        while (childVisited < MAX_CHILD_PAGES && budget > 0 && candidates.size < MAX_URLS) {
            val next = childMap.values
                .filter { it.url.substringBefore('#').substringBefore('?') !in visitedKeys }
                .minWithOrNull(compareBy<ChildEntry> { it.priority }.thenBy { it.order })
                ?: break
            val key = next.url.substringBefore('#').substringBefore('?')
            visitedKeys.add(key)
            childVisited++
            val outcome = fetchPage(next.url)
            val parsed = consumePage(outcome) ?: continue
            addChildren(parsed.childLinks)
        }

        val sorted = candidates.values
            .sortedWith(compareByDescending<Candidate> { it.score }.thenBy { it.order })
            .map { it.url }
            .take(MAX_URLS)

        onLog(
            "[DAST-CRAWL] Total halaman dikunjungi: $visitedPages, total link: $totalLinks, " +
                "total form: $totalForms, URL berparameter: ${candidates.size}"
        )

        if (sorted.isNotEmpty()) {
            return DastDiscoveryResult(
                urls = sorted,
                skippedPostForms = skippedPostForms,
                requestsMade = requestsMade,
                usedFallback = false,
                crawlerSkipped = false,
                alreadyParameterized = false,
                visitedPages = visitedPages,
                totalLinks = totalLinks,
                totalForms = totalForms,
                parameterizedFound = candidates.size
            )
        }

        // Fallback hanya dipakai kalau crawler benar-benar 0 URL berparameter.
        onLog("[DAST] Crawler tidak menemukan parameter, memakai daftar tebakan umum.")
        val origin = originOf(mainOutcome.finalUrl) ?: originOf(target)
        if (origin == null) {
            onLog("[DAST] Origin target tidak dapat ditentukan, memakai target apa adanya.")
            return DastDiscoveryResult(
                urls = listOf(target),
                skippedPostForms = skippedPostForms,
                requestsMade = requestsMade,
                usedFallback = true,
                crawlerSkipped = false,
                alreadyParameterized = false,
                visitedPages = visitedPages,
                totalLinks = totalLinks,
                totalForms = totalForms,
                parameterizedFound = 0
            )
        }

        val guesses = GUESS_PATHS.map { origin + it }
        val kept = mutableListOf<String>()
        var budgetExhausted = false
        for (guess in guesses) {
            if (budget <= 0) {
                budgetExhausted = true
                break
            }
            budget--
            requestsMade++
            val relative = guess.removePrefix(origin).ifEmpty { "/" }
            val response = http.fetch(guess)
            logCertIssueOnce(response?.certIssue)
            when {
                response == null -> {
                    kept.add(guess)
                    onLog("[DAST] Tebakan $relative -> error jaringan (tidak ada respons), bukan 404, tidak dibuang")
                }
                !response.error.isNullOrBlank() -> {
                    kept.add(guess)
                    onLog("[DAST] Tebakan $relative -> error jaringan (${response.error}), bukan 404, tidak dibuang")
                }
                response.code == 404 ->
                    onLog("[DAST] Tebakan $relative -> 404, dibuang")
                else -> {
                    kept.add(guess)
                    onLog("[DAST] Tebakan $relative -> ${response.code}, dipakai")
                }
            }
        }
        if (budgetExhausted) {
            onLog("[DAST] Anggaran request habis saat verifikasi tebakan.")
        }

        val finalUrls = if (kept.isNotEmpty()) {
            kept.take(MAX_URLS)
        } else {
            onLog(
                "[DAST] Semua tebakan 404, memakai 3 tebakan pertama. " +
                    "Target mungkin tidak punya halaman berparameter yang umum."
            )
            guesses.take(3)
        }

        return DastDiscoveryResult(
            urls = finalUrls,
            skippedPostForms = skippedPostForms,
            requestsMade = requestsMade,
            usedFallback = true,
            crawlerSkipped = false,
            alreadyParameterized = false,
            visitedPages = visitedPages,
            totalLinks = totalLinks,
            totalForms = totalForms,
            parameterizedFound = 0
        )
    }

    private fun parsePage(pageUrl: String, html: String, targetHost: String): PageParse {
        val parameterized = mutableListOf<String>()
        val children = mutableListOf<String>()
        var linkCount = 0

        fun handleRef(rawRef: String?) {
            val href = rawRef?.trim().orEmpty()
            if (href.isEmpty()) return
            val resolved = resolveUrl(pageUrl, href) ?: return
            if (hostOf(resolved) != targetHost) return
            linkCount++
            if (isDangerousPath(resolved)) return
            val query = resolved.substringAfter("?", "")
            if (resolved.contains("?") && query.isNotBlank()) {
                parameterized.add(resolved)
            } else if (isLikelyPage(resolved)) {
                children.add(resolved)
            }
        }

        Regex("<a\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(html).forEach { match ->
            handleRef(attr(match.value, "href"))
        }
        Regex("<(?:frame|iframe)\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(html).forEach { match ->
            handleRef(attr(match.value, "src"))
        }
        Regex("<meta\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(html).forEach { match ->
            val tag = match.value
            val equiv = attr(tag, "http-equiv")?.trim().orEmpty()
            if (equiv.equals("refresh", ignoreCase = true)) {
                val content = attr(tag, "content").orEmpty()
                val urlPart = Regex("(?i)url\\s*=\\s*(['\"]?)([^;'\"]+)\\1")
                    .find(content)
                    ?.groupValues
                    ?.get(2)
                    ?.trim()
                if (!urlPart.isNullOrBlank()) handleRef(urlPart)
            }
        }

        val forms = mutableListOf<FormInfo>()
        val formOpen = Regex("<form\\b[^>]*>", RegexOption.IGNORE_CASE)
        val formClose = Regex("</form\\s*>", RegexOption.IGNORE_CASE)
        val inputRegex = Regex("<input\\b[^>]*>", RegexOption.IGNORE_CASE)
        val openings = formOpen.findAll(html).toList()
        openings.forEachIndexed { index, open ->
            val contentStart = open.range.last + 1
            val close = formClose.find(html, contentStart)
            val nextOpenStart = openings.getOrNull(index + 1)?.range?.first ?: html.length
            val contentEnd = when {
                close == null -> nextOpenStart
                close.range.first < nextOpenStart -> close.range.first
                else -> nextOpenStart
            }.coerceAtLeast(contentStart)
            val formTag = open.value
            val body = html.substring(contentStart, contentEnd)

            val method = attr(formTag, "method")?.trim()?.lowercase().orEmpty().ifBlank { "get" }
            val actionRaw = attr(formTag, "action")?.trim().orEmpty()
            val pageBase = pageUrl.substringBefore('#').substringBefore('?')
            val action = if (actionRaw.isEmpty()) {
                pageBase
            } else {
                resolveUrl(pageUrl, actionRaw) ?: pageBase
            }
            val params = mutableListOf<Pair<String, String>>()
            inputRegex.findAll(body).forEach { inputMatch ->
                val tag = inputMatch.value
                val type = attr(tag, "type")?.trim()?.lowercase().orEmpty().ifBlank { "text" }
                if (type in EXCLUDED_INPUT_TYPES) return@forEach
                val name = attr(tag, "name")?.trim().orEmpty()
                if (name.isEmpty()) return@forEach
                val value = if (type == "hidden") {
                    attr(tag, "value")?.takeIf { it.isNotBlank() } ?: "test"
                } else {
                    "test"
                }
                params.add(name to value)
            }
            forms.add(FormInfo(action, method, params))
        }

        return PageParse(parameterized, children, forms, linkCount)
    }

    private fun normalizeCandidate(raw: String, targetHost: String): String? {
        val resolved = runCatching { URI(raw) }.getOrNull() ?: return null
        if (resolved.host?.lowercase() != targetHost) return null
        val scheme = resolved.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        if (isDangerousPath(raw)) return null
        val withoutFragment = raw.substringBefore('#')
        if (!withoutFragment.contains("?")) return null
        if (withoutFragment.substringAfter("?", "").isBlank()) return null
        return withoutFragment
    }

    private fun resolveUrl(base: String, ref: String): String? {
        val cleaned = ref.trim()
        if (cleaned.isEmpty() || cleaned.startsWith("#")) return null
        val lower = cleaned.lowercase()
        if (lower.startsWith("javascript:") || lower.startsWith("mailto:") ||
            lower.startsWith("tel:") || lower.startsWith("data:") || lower.startsWith("blob:")
        ) return null
        return runCatching {
            val baseUri = URI(base)
            val resolved = baseUri.resolve(cleaned.replace(" ", "%20"))
            val withoutFragment = resolved.toString().substringBefore('#')
            val uri = URI(withoutFragment)
            val scheme = uri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return null
            if (uri.host.isNullOrBlank()) return null
            withoutFragment
        }.getOrNull()
    }

    private fun hostOf(url: String): String? =
        runCatching { URI(url).host?.lowercase() }.getOrNull()

    private fun originOf(url: String): String? = runCatching {
        val uri = URI(url)
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host ?: return null
        val port = if (uri.port > 0) ":${uri.port}" else ""
        "$scheme://$host$port"
    }.getOrNull()

    private fun isDangerousPath(url: String): Boolean {
        val path = runCatching { URI(url).path }.getOrNull()?.lowercase() ?: return false
        return DANGEROUS_PATH_WORDS.any { path.contains(it) }
    }

    private fun childPriority(url: String): Int {
        val path = runCatching { URI(url).path }.getOrNull()?.lowercase().orEmpty()
        if (PRIORITY_PATH_WORDS.any { path.contains(it) }) return 0
        if (PRIORITY_EXTENSIONS.any { path.endsWith(it) }) return 1
        return 2
    }

    private fun isLikelyPage(url: String): Boolean {
        val path = runCatching { URI(url).path }.getOrNull() ?: return false
        val last = path.substringAfterLast('/').lowercase()
        if (last.isEmpty()) return true
        if (!last.contains('.')) return true
        val ext = last.substringAfterLast('.')
        if (ext in ASSET_EXTENSIONS) return false
        if (ext in PAGE_EXTENSIONS) return true
        return ext !in ASSET_EXTENSIONS
    }

    private fun paramNamesOf(url: String): List<String> {
        val query = runCatching { URI(url).rawQuery }.getOrNull() ?: return emptyList()
        if (query.isBlank()) return emptyList()
        return query.split('&')
            .map { it.substringBefore('=') }
            .map { decode(it).trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    private fun dedupeKey(url: String): String {
        val path = runCatching { URI(url).path }.getOrNull().orEmpty()
        val names = paramNamesOf(url).map { it.lowercase() }.sorted()
        return path + "?" + names.joinToString("&")
    }

    private fun priorityScore(names: List<String>): Int {
        val lower = names.map { it.lowercase() }.toSet()
        return PRIORITY_PARAMS.count { it in lower }
    }

    private fun encode(value: String): String = runCatching {
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }.getOrDefault(value)

    private fun decode(value: String): String = runCatching {
        URLDecoder.decode(value, "UTF-8")
    }.getOrDefault(value)

    private fun attr(tag: String, name: String): String? {
        val regex = Regex(
            "(?i)(?<![\\w-])" + Regex.escape(name) + "\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))"
        )
        val match = regex.find(tag) ?: return null
        val raw = match.groups[1]?.value
            ?: match.groups[2]?.value
            ?: match.groups[3]?.value
            ?: return null
        return decodeEntities(raw)
    }

    private fun decodeEntities(value: String): String {
        return value
            .replace("&amp;", "&", ignoreCase = true)
            .replace("&lt;", "<", ignoreCase = true)
            .replace("&gt;", ">", ignoreCase = true)
            .replace("&quot;", "\"", ignoreCase = true)
            .replace("&#39;", "'")
            .replace("&#x27;", "'", ignoreCase = true)
            .replace("&nbsp;", " ")
    }
}
