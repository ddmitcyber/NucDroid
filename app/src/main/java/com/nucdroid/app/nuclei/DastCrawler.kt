package com.nucdroid.app.nuclei

import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Respons HTTP mentah untuk crawler DAST (dipisah agar bisa diuji tanpa jaringan). */
data class DastHttpResponse(
    val code: Int,
    val body: String,
    val location: String?
)

interface DastHttpFetcher {
    fun fetch(url: String): DastHttpResponse?
}

/** Fetcher produksi: OkHttp, timeout 10 detik, redirect diikuti manual oleh crawler. */
class OkHttpDastFetcher(proxyUrl: String? = null) : DastHttpFetcher {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .apply {
            if (!proxyUrl.isNullOrBlank()) {
                val uri = runCatching { URI(proxyUrl) }.getOrNull()
                val host = uri?.host
                val port = uri?.port ?: -1
                if (!host.isNullOrBlank() && port > 0) {
                    proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(host, port)))
                }
            }
        }
        .build()

    override fun fetch(url: String): DastHttpResponse? {
        return runCatching {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", DastCrawler.NUCLEI_USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                val body = if (response.code in 200..299) {
                    runCatching { response.peekBody(MAX_BODY_BYTES).string() }.getOrDefault("")
                } else {
                    ""
                }
                DastHttpResponse(response.code, body, response.header("Location"))
            }
        }.getOrNull()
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
    val alreadyParameterized: Boolean
)

/**
 * Crawler sederhana sebelum DAST: mencari URL berparameter dari halaman utama
 * dan maksimal 5 halaman turunan langsung. Tidak pernah membuka URL hasil crawl
 * satu per satu dan total request dibatasi 6.
 */
object DastCrawler {

    /** User-Agent default Nuclei (terverifikasi dari request Nuclei v3.11.1). */
    const val NUCLEI_USER_AGENT =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/117.0.0.0 Safari/537.36"

    const val FUZZING_NOT_RUNNING_MESSAGE =
        "Fuzzing sepertinya tidak berjalan, request terlalu sedikit. " +
            "Target mungkin tidak punya parameter yang bisa disuntik. " +
            "Coba masukkan URL berparameter, contoh /search?query=test"

    const val MAX_REQUESTS = 6
    const val MAX_CHILD_PAGES = 5
    const val MAX_URLS = 20
    const val MAX_REDIRECTS = 3

    val PRIORITY_PARAMS = listOf(
        "q", "query", "search", "keyword", "id", "page", "name", "input",
        "term", "cat", "product", "user", "file", "url", "redirect"
    )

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
        "/page?id=1"
    )

    private val EXCLUDED_INPUT_TYPES = setOf("submit", "button", "image", "file", "password")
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
        val forms: List<FormInfo>
    )

    fun discover(targetUrl: String, fetcher: DastHttpFetcher? = null): DastDiscoveryResult {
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
        val visitedPages = mutableSetOf<String>()
        val candidates = LinkedHashMap<String, Candidate>()

        fun addCandidate(raw: String) {
            val normalized = normalizeCandidate(raw, targetHost) ?: return
            val names = paramNamesOf(normalized)
            if (names.isEmpty()) return
            val key = dedupeKey(normalized)
            if (candidates.containsKey(key)) return
            val score = priorityScore(names)
            candidates[key] = Candidate(normalized, names, score, candidates.size)
        }

        fun fetchPage(url: String): Pair<String, String>? {
            var current = url
            var redirects = 0
            while (true) {
                if (budget <= 0) return null
                budget--
                requestsMade++
                val response = http.fetch(current) ?: return null
                if (response.code in 300..399) {
                    val location = response.location
                    if (location.isNullOrBlank() || redirects >= MAX_REDIRECTS) return null
                    val next = resolveUrl(current, location) ?: return null
                    if (hostOf(next) != targetHost) return null
                    current = next
                    redirects++
                    continue
                }
                if (response.code !in 200..299) return null
                return current to response.body
            }
        }

        fun consumePage(pageUrl: String, html: String): PageParse {
            val parsed = parsePage(pageUrl, html, targetHost)
            parsed.parameterizedLinks.forEach { addCandidate(it) }
            parsed.forms.forEach { form ->
                if (form.params.isEmpty()) return@forEach
                if (form.method.equals("post", ignoreCase = true)) {
                    skippedPostForms++
                    return@forEach
                }
                val base = form.action.substringBefore('#').substringBefore('?')
                val query = form.params.joinToString("&") { (name, value) ->
                    encode(name) + "=" + encode(value)
                }
                addCandidate("$base?$query")
            }
            return parsed
        }

        val main = fetchPage(target)
        var originBase = originOf(target)
        if (main != null) {
            val (mainUrl, html) = main
            visitedPages.add(mainUrl.substringBefore('#').substringBefore('?'))
            originBase = originOf(mainUrl) ?: originBase
            val mainParse = consumePage(mainUrl, html)

            var childCount = 0
            for (link in mainParse.childLinks) {
                if (childCount >= MAX_CHILD_PAGES || budget <= 0) break
                val clean = link.substringBefore('#').substringBefore('?')
                if (!visitedPages.add(clean)) continue
                childCount++
                val child = fetchPage(link) ?: continue
                consumePage(child.first, child.second)
            }
        }

        val sorted = candidates.values
            .sortedWith(compareByDescending<Candidate> { it.score }.thenBy { it.order })
            .map { it.url }
            .take(MAX_URLS)

        if (sorted.isNotEmpty()) {
            return DastDiscoveryResult(
                urls = sorted,
                skippedPostForms = skippedPostForms,
                requestsMade = requestsMade,
                usedFallback = false,
                crawlerSkipped = false,
                alreadyParameterized = false
            )
        }

        val origin = originBase ?: originOf(target)
        val guesses = origin?.let { base -> GUESS_PATHS.map { base + it } }.orEmpty()
        return DastDiscoveryResult(
            urls = guesses.ifEmpty { listOf(target) },
            skippedPostForms = skippedPostForms,
            requestsMade = requestsMade,
            usedFallback = true,
            crawlerSkipped = false,
            alreadyParameterized = false
        )
    }

    private fun parsePage(pageUrl: String, html: String, targetHost: String): PageParse {
        val parameterized = mutableListOf<String>()
        val children = mutableListOf<String>()

        val anchorRegex = Regex("<a\\b[^>]*>", RegexOption.IGNORE_CASE)
        anchorRegex.findAll(html).forEach { match ->
            val href = attr(match.value, "href")?.trim().orEmpty()
            if (href.isEmpty()) return@forEach
            val resolved = resolveUrl(pageUrl, href) ?: return@forEach
            if (hostOf(resolved) != targetHost) return@forEach
            if (isDangerousPath(resolved)) return@forEach
            if (resolved.contains("?")) {
                parameterized.add(resolved)
            } else if (isLikelyPage(resolved)) {
                children.add(resolved)
            }
        }

        val forms = mutableListOf<FormInfo>()
        val formRegex = Regex("<form\\b[^>]*>(.*?)</form>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val inputRegex = Regex("<input\\b[^>]*>", RegexOption.IGNORE_CASE)
        formRegex.findAll(html).forEach { formMatch ->
            val formTag = formMatch.value.substringBefore('>') + ">"
            val method = attr(formTag, "method")?.trim()?.lowercase().orEmpty().ifBlank { "get" }
            val actionRaw = attr(formTag, "action")?.trim().orEmpty()
            val action = if (actionRaw.isEmpty()) {
                pageUrl.substringBefore('#').substringBefore('?')
            } else {
                resolveUrl(pageUrl, actionRaw) ?: return@forEach
            }
            val params = mutableListOf<Pair<String, String>>()
            inputRegex.findAll(formMatch.groupValues[1]).forEach { inputMatch ->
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

        return PageParse(parameterized, children, forms)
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

    private fun isLikelyPage(url: String): Boolean {
        val path = runCatching { URI(url).path }.getOrNull() ?: return false
        val last = path.substringAfterLast('/').lowercase()
        if (last.isEmpty()) return true
        if (!last.contains('.')) return true
        val ext = last.substringAfterLast('.')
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
            "(?i)\\b" + Regex.escape(name) + "\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))"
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
