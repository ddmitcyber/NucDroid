package com.nucdroid.app.nuclei

import android.content.Context
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

class NucleiManager(private val context: Context) {

    private val appContext = context.applicationContext

    val nativeBinary: File = File(appContext.applicationInfo.nativeLibraryDir, "libnuclei.so")
    val downloadedBinary: File = File(appContext.filesDir, "bin/libnuclei.so")
    val templatesDir: File = NucleiPaths.templatesDir(appContext)
    private val updateDir: File = File(appContext.cacheDir, "update")

    @Volatile
    private var resolvedBinary: File? = null
    private val templateUpdateLock = java.util.concurrent.atomic.AtomicBoolean(false)

    // Cache ringan (plain SharedPreferences) untuk jumlah template dan path tech-detect.
    // Sengaja tidak memakai EncryptedSharedPreferences karena dibaca di jalur kritis scan.
    private val cachePrefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private data class ShortResult(
        val exitCode: Int,
        val output: String,
        val error: String?
    )

    private data class ReleaseAsset(
        val tag: String,
        val name: String,
        val url: String,
        val size: Long
    )

    fun isArm64Device(): Boolean = Build.SUPPORTED_ABIS.any { it == "arm64-v8a" }

    @Synchronized
    fun ensureCaBundle(): File? {
        val destination = NucleiPaths.caBundle(appContext)
        if (destination.isFile && destination.length() > 10_000) return destination
        return runCatching {
            appContext.assets.open("cacert.pem").use { input ->
                destination.outputStream().use { output -> input.copyTo(output) }
            }
            destination
        }.getOrNull()
    }

    fun resolveBinary(): File? {
        val resolved = resolvedBinary
        if (resolved != null && resolved.isFile && resolved.length() > 1_000_000) return resolved
        val candidates = candidateBinaries()
        return candidates.firstOrNull()
    }

    private fun candidateBinaries(): List<File> {
        return listOf(downloadedBinary, nativeBinary).filter { it.isFile && it.length() > 1_000_000 }
    }

    private fun sourceLabel(file: File): String {
        return when (file.absolutePath) {
            downloadedBinary.absolutePath -> "Update (filesDir)"
            nativeBinary.absolutePath -> "Bawaan (nativeLibraryDir)"
            else -> file.parent ?: "-"
        }
    }

    suspend fun getStatus(): NucleiStatus = withContext(Dispatchers.IO) {
        NucleiPaths.ensure(appContext)
        NucleiPaths.migrateLegacy(appContext)
        ensureCaBundle()
        val templateCount = countTemplates()
        if (!isArm64Device()) {
            return@withContext NucleiStatus(
                checked = true,
                ready = false,
                templateCount = templateCount,
                message = "Perangkat ini bukan ARM64. NucDroid membutuhkan Android arm64-v8a."
            )
        }

        val candidates = candidateBinaries()
        if (candidates.isEmpty()) {
            resolvedBinary = null
            return@withContext NucleiStatus(
                checked = true,
                ready = false,
                templateCount = templateCount,
                message = "Binary nuclei tidak ditemukan. Unduh Nuclei untuk memasangnya."
            )
        }

        var lastError = ""
        for (file in candidates) {
            val result = runShortCommand(listOf(file.absolutePath, "-version"), 20)
            val version = parseVersion(result.output)
            if (result.exitCode == 0 && version != null) {
                resolvedBinary = file
                return@withContext NucleiStatus(
                    checked = true,
                    ready = true,
                    version = version,
                    templateCount = templateCount,
                    binaryPath = file.absolutePath,
                    source = sourceLabel(file),
                    message = null
                )
            }
            lastError = result.error
                ?: result.output.lineSequence().firstOrNull { it.isNotBlank() }
                ?: "exit code ${result.exitCode}"
        }

        resolvedBinary = null
        NucleiStatus(
            checked = true,
            ready = false,
            templateCount = templateCount,
            binaryPath = candidates.first().absolutePath,
            message = "Binary ditemukan tetapi gagal dijalankan: $lastError"
        )
    }

    /**
     * Jumlah template dari cache. Hanya menghitung rekursif sekali (saat cache
     * belum ada) lalu menyimpannya ke SharedPreferences. Saat scan berikutnya
     * nilai cache langsung dipakai tanpa menyentuh 14.955 file lagi.
     */
    @Synchronized
    fun cachedTemplateCount(): Int {
        val cached = cachePrefs.getInt(KEY_TEMPLATE_COUNT, -1)
        if (cached >= 0) {
            // Jika cache 0 tetapi folder ternyata berisi sesuatu (mis. diubah manual),
            // hitung ulang sekali. listFiles() hanya membaca satu direktori, bukan rekursif.
            if (cached > 0 || !hasAnyEntry(templatesDir)) return cached
        }
        return refreshTemplateCount()
    }

    /** Menghitung ulang jumlah template secara rekursif lalu menyimpan hasilnya ke cache. */
    @Synchronized
    fun refreshTemplateCount(): Int {
        val count = countYamlFiles(templatesDir)
        cachePrefs.edit().putInt(KEY_TEMPLATE_COUNT, count).apply()
        return count
    }

    fun countTemplates(): Int = cachedTemplateCount()

    private fun hasAnyEntry(dir: File): Boolean {
        if (!dir.isDirectory) return false
        return runCatching { !dir.listFiles().isNullOrEmpty() }.getOrDefault(false)
    }

    /**
     * Mencari tech-detect.yaml: cek path standar langsung, pencarian rekursif
     * hanya jika file di path standar tidak ada. Hasilnya disimpan di cache.
     */
    @Synchronized
    fun findTechDetectTemplate(): File? {
        val cachedPath = cachePrefs.getString(KEY_TECH_DETECT_PATH, null)
        if (!cachedPath.isNullOrBlank()) {
            val cached = File(cachedPath)
            if (cached.isFile) return cached
            cachePrefs.edit().remove(KEY_TECH_DETECT_PATH).apply()
        }
        val direct = File(templatesDir, NucleiTestCommand.TEMPLATE_RELATIVE_PATH)
        if (direct.isFile) {
            cachePrefs.edit().putString(KEY_TECH_DETECT_PATH, direct.absolutePath).apply()
            return direct
        }
        val found = runCatching {
            templatesDir.walkTopDown().firstOrNull { file ->
                file.isFile && (file.name == "tech-detect.yaml" || file.name == "tech-detect.yml")
            }
        }.getOrNull()
        if (found != null) {
            cachePrefs.edit().putString(KEY_TECH_DETECT_PATH, found.absolutePath).apply()
        }
        return found
    }

    /**
     * Menentukan path template yang dipakai untuk sebuah perintah. Untuk preset
     * dengan -tags (mis. tech,misconfig,exposure) dipilih subfolder yang sempit
     * supaya Nuclei tidak memuat seluruh 14.955 template.
     */
    fun resolveTemplatePaths(command: String): List<String> = resolveTemplatePaths(templatesDir, command)

    private fun countYamlFiles(dir: File): Int {
        if (!dir.isDirectory) return 0
        return runCatching {
            dir.walkTopDown().count { file ->
                file.isFile && (file.extension.equals("yaml", true) || file.extension.equals("yml", true))
            }
        }.getOrDefault(0)
    }

    fun listTemplateCategories(): List<TemplateCategory> {
        return CATEGORY_PATHS.map { path ->
            TemplateCategory(
                name = path,
                path = path,
                count = countYamlFiles(File(templatesDir, path))
            )
        }
    }

    fun listTemplateFiles(categoryPath: String): List<TemplateFile> {
        val root = File(templatesDir, categoryPath)
        if (!root.isDirectory) return emptyList()
        return runCatching {
            root.walkTopDown()
                .filter { file ->
                    file.isFile && (file.extension.equals("yaml", true) || file.extension.equals("yml", true))
                }
                .sortedBy { it.relativeTo(root).path }
                .take(2000)
                .map { file ->
                    TemplateFile(
                        name = file.name,
                        relativePath = file.relativeTo(templatesDir).path,
                        sizeBytes = file.length()
                    )
                }
                .toList()
        }.getOrDefault(emptyList())
    }

    fun readTemplate(relativePath: String): String? {
        return runCatching {
            val root = templatesDir.canonicalFile
            val file = File(templatesDir, relativePath).canonicalFile
            if (!file.path.startsWith(root.path + File.separator)) return null
            if (!file.isFile) return null
            file.inputStream().bufferedReader(Charsets.UTF_8).use { reader ->
                val builder = StringBuilder()
                val buffer = CharArray(4096)
                while (builder.length < 300_000) {
                    val read = reader.read(buffer)
                    if (read < 0) break
                    builder.append(buffer, 0, read)
                }
                builder.toString()
            }
        }.getOrNull()
    }

    fun updateTemplates(onLine: (String) -> Unit, useLocalDns: Boolean = false): Int {
        if (!templateUpdateLock.compareAndSet(false, true)) {
            onLine("[INFO] Update templates sedang berjalan di layar lain.")
            return -1
        }
        try {
            NucleiPaths.ensure(appContext)
            NucleiPaths.migrateLegacy(appContext)
            ensureCaBundle()
            val binary = resolveBinary()
            if (binary == null) {
                onLine("[ERROR] Binary nuclei belum tersedia. Unduh Nuclei terlebih dahulu.")
                return -1
            }
            onLine("[INFO] HOME: ${NucleiPaths.homeDir(appContext).absolutePath}")
            onLine("[INFO] Template dir: ${templatesDir.absolutePath}")
            onLine("[INFO] Menjalankan nuclei -update-templates ...")
            val proxy = LocalDnsProxy()
            val proxyPort = if (useLocalDns) proxy.start() else null
            if (useLocalDns && proxyPort == null) {
                proxy.close()
                onLine("[WARN] Resolver DNS lokal gagal dimulai. Update template memakai DNS sistem.")
            }
            return try {
                val proxyUrl = proxyPort?.let { "http://127.0.0.1:$it" }
                val args = buildList {
                    add(binary.absolutePath)
                    add("-update-templates")
                    // Jangan tambahkan -duc di sini: pada nuclei 3.x flag tersebut membuat update dilewati.
                    add("-nc")
                    if (proxyUrl != null) {
                        add("-proxy")
                        add(proxyUrl)
                    }
                }
                val builder = processBuilder(args)
                if (proxyUrl != null) {
                    val env = builder.environment()
                    env["HTTP_PROXY"] = proxyUrl
                    env["HTTPS_PROXY"] = proxyUrl
                    env["http_proxy"] = proxyUrl
                    env["https_proxy"] = proxyUrl
                    env.remove("NO_PROXY")
                    env.remove("no_proxy")
                    onLine("[INFO] Resolver DNS lokal AKTIF di 127.0.0.1:$proxyPort.")
                } else if (!useLocalDns) {
                    onLine("[INFO] Resolver DNS lokal NONAKTIF. Update template memakai DNS sistem.")
                }
                val process = builder.redirectErrorStream(true).start()
                process.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        onLine(line)
                    }
                }
                val exit = process.waitFor()
                cachePrefs.edit().remove(KEY_TECH_DETECT_PATH).apply()
                val updatedCount = refreshTemplateCount()
                onLine("[INFO] Update templates selesai dengan kode $exit.")
                onLine("[INFO] Template (cache): $updatedCount")
                exit
            } catch (e: Exception) {
                onLine("[ERROR] Gagal update templates: ${e.message ?: e.javaClass.simpleName}")
                -1
            } finally {
                proxy.close()
            }
        } finally {
            templateUpdateLock.set(false)
        }
    }

    /**
     * Memastikan template tersedia. Jika folder template kosong, jalankan
     * nuclei -update-templates (tanpa -duc) dan alirkan outputnya ke [onLine].
     * Mengembalikan jumlah template YAML setelah proses selesai.
     */
    fun ensureTemplatesReady(onLine: (String) -> Unit, useLocalDns: Boolean = false): Int {
        NucleiPaths.ensure(appContext)
        NucleiPaths.migrateLegacy(appContext)
        var count = cachedTemplateCount()
        if (count > 0) return count
        onLine("[INFO] Template belum tersedia. Mengunduh template Nuclei...")
        val exit = updateTemplates(onLine, useLocalDns)
        count = refreshTemplateCount()
        if (count == 0) {
            onLine("[ERROR] Folder template masih kosong setelah update (exit $exit).")
        }
        return count
    }

    /** Menghapus seluruh isi folder template. Mengembalikan true bila folder sudah tidak berisi template. */
    fun deleteTemplates(): Boolean {
        if (templateUpdateLock.get()) return false
        return runCatching {
            NucleiPaths.migrateLegacy(appContext)
            if (templatesDir.exists()) templatesDir.deleteRecursively()
            cachePrefs.edit().remove(KEY_TECH_DETECT_PATH).apply()
            refreshTemplateCount() == 0
        }.getOrDefault(false)
    }


    suspend fun downloadAndInstallNuclei(
        onProgress: (UpdateProgress) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            if (!isArm64Device()) {
                return@withContext Result.failure(
                    IllegalStateException("Perangkat ini bukan ARM64. Binary Nuclei hanya tersedia untuk arm64-v8a.")
                )
            }

            onProgress(UpdateProgress(true, 2, "Mengambil rilis terbaru Nuclei dari GitHub..."))
            val asset = fetchLatestRelease()
            onProgress(UpdateProgress(true, 5, "Mengunduh ${asset.name}..."))

            updateDir.mkdirs()
            val zipFile = File(updateDir, "nuclei-update.zip")
            downloadFile(asset, zipFile) { percent ->
                onProgress(UpdateProgress(true, 5 + (percent * 65 / 100), "Mengunduh ${asset.name}... $percent%"))
            }

            onProgress(UpdateProgress(true, 75, "Mengekstrak binary nuclei..."))
            val extracted = File(updateDir, "nuclei.bin")
            val found = extractNucleiBinary(zipFile, extracted)
            if (!found) {
                return@withContext Result.failure(IOException("Arsip rilis tidak berisi binary nuclei."))
            }
            extracted.setExecutable(true, false)

            onProgress(UpdateProgress(true, 86, "Memasang binary nuclei..."))
            val destination = installBinary(extracted)

            onProgress(UpdateProgress(true, 94, "Memeriksa binary..."))
            val verify = runShortCommand(listOf(destination.absolutePath, "-version"), 20)
            val installedVersion = parseVersion(verify.output)
            if (verify.exitCode == 0 && installedVersion != null) {
                resolvedBinary = destination
                onProgress(UpdateProgress(false, 100, "Nuclei $installedVersion siap digunakan."))
                return@withContext Result.success("Nuclei $installedVersion berhasil dipasang.")
            }

            // Android 10+ dapat melarang eksekusi file dari direktori aplikasi yang writable.
            // Jika itu terjadi, binary bawaan dari nativeLibraryDir tetap dipakai.
            val fallbackStatus = getStatus()
            if (fallbackStatus.ready) {
                val message = "Nuclei ${asset.tag} terunduh, tetapi Android membatasi eksekusi binary dari folder aplikasi. " +
                    "Binary bawaan ${fallbackStatus.version} tetap digunakan."
                onProgress(UpdateProgress(false, 100, message))
                Result.success(message)
            } else {
                val detail = verify.error ?: verify.output.lineSequence().firstOrNull { it.isNotBlank() } ?: "tidak dapat dieksekusi"
                onProgress(UpdateProgress(false, 0, "Gagal memverifikasi binary.", detail))
                Result.failure(IllegalStateException("Binary nuclei tidak dapat dijalankan di perangkat ini: $detail"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = e.message ?: e.javaClass.simpleName
            onProgress(UpdateProgress(false, 0, "Update Nuclei gagal.", message))
            Result.failure(IllegalStateException("Update Nuclei gagal: $message"))
        }
    }

    private fun fetchLatestRelease(): ReleaseAsset {
        val request = Request.Builder()
            .url(GITHUB_LATEST_RELEASE)
            .header("User-Agent", "NucDroid-Android")
            .header("Accept", "application/vnd.github+json")
            .build()
        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("GitHub API HTTP ${response.code}: ${body.take(200)}")
            }
            val root = JSONObject(body)
            val tag = root.optString("tag_name", "latest")
            val assets = root.optJSONArray("assets") ?: throw IOException("Rilis GitHub tidak memiliki asset.")
            val parsed = (0 until assets.length()).mapNotNull { index ->
                val item = assets.optJSONObject(index) ?: return@mapNotNull null
                val name = item.optString("name")
                val url = item.optString("browser_download_url")
                if (name.isBlank() || url.isBlank()) null
                else ReleaseAsset(tag, name, url, item.optLong("size", 0L))
            }
            val selected = parsed.firstOrNull { it.name.contains("android_arm64", ignoreCase = true) }
                ?: parsed.firstOrNull { it.name.contains("linux_arm64", ignoreCase = true) }
                ?: throw IOException("Rilis $tag tidak menyediakan binary arm64.")
            return selected
        }
    }

    private fun downloadFile(asset: ReleaseAsset, destination: File, onPercent: (Int) -> Unit) {
        val request = Request.Builder()
            .url(asset.url)
            .header("User-Agent", "NucDroid-Android")
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Unduhan HTTP ${response.code}")
            val body = response.body ?: throw IOException("Body unduhan kosong.")
            val total = if (body.contentLength() > 0) body.contentLength() else asset.size
            var downloaded = 0L
            var lastPercent = -1
            body.byteStream().use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (total > 0) {
                            val percent = ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onPercent(percent)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun extractNucleiBinary(zipFile: File, destination: File): Boolean {
        ZipInputStream(FileInputStream(zipFile)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val name = entry.name.replace('\\', '/')
                if (!entry.isDirectory && (name == "nuclei" || name.endsWith("/nuclei"))) {
                    destination.parentFile?.mkdirs()
                    FileOutputStream(destination).use { output -> zip.copyTo(output) }
                    return true
                }
                entry = zip.nextEntry
            }
        }
        return false
    }

    private fun installBinary(source: File): File {
        downloadedBinary.parentFile?.mkdirs()
        var destination = downloadedBinary

        val nativeDir = nativeBinary.parentFile
        if (nativeDir != null && nativeDir.canWrite()) {
            val tempNative = File(nativeDir, ".libnuclei.so.tmp")
            try {
                source.copyTo(tempNative, overwrite = true)
                tempNative.setExecutable(true, false)
                if (nativeBinary.exists()) nativeBinary.delete()
                if (tempNative.renameTo(nativeBinary)) {
                    destination = nativeBinary
                    downloadedBinary.delete()
                } else {
                    tempNative.delete()
                }
            } catch (_: Exception) {
                tempNative.delete()
            }
        }

        if (destination != nativeBinary) {
            val temp = File(downloadedBinary.parentFile, "libnuclei.so.tmp")
            source.copyTo(temp, overwrite = true)
            temp.setExecutable(true, false)
            if (downloadedBinary.exists()) downloadedBinary.delete()
            if (!temp.renameTo(downloadedBinary)) {
                temp.copyTo(downloadedBinary, overwrite = true)
                temp.delete()
            }
            downloadedBinary.setExecutable(true, false)
        }
        return destination
    }

    /**
     * Satu-satunya tempat pembuatan ProcessBuilder Nuclei. Semua proses
     * (version, update templates, scan) memakai environment yang sama.
     */
    fun processBuilder(args: List<String>): ProcessBuilder {
        val home = NucleiPaths.ensure(appContext)
        val builder = ProcessBuilder(args)
        builder.directory(home)
        val env = builder.environment()
        env["HOME"] = home.absolutePath
        env["XDG_CONFIG_HOME"] = NucleiPaths.configDir(appContext).absolutePath
        env["XDG_CACHE_HOME"] = NucleiPaths.cacheDir(appContext).absolutePath
        env["TMPDIR"] = NucleiPaths.tmpDir(appContext).absolutePath
        env["TERM"] = "dumb"
        NucleiPaths.caBundle(appContext).takeIf { it.isFile }?.let { ca ->
            env["SSL_CERT_FILE"] = ca.absolutePath
        }
        return builder
    }

    private fun runShortCommand(args: List<String>, timeoutSeconds: Long): ShortResult {
        return try {
            val process = processBuilder(args).redirectErrorStream(true).start()
            val output = StringBuilder()
            val readerThread = Thread {
                try {
                    process.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                        while (true) {
                            val line = reader.readLine() ?: break
                            synchronized(output) {
                                output.append(line).append('\n')
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
            readerThread.start()
            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                process.waitFor(2, TimeUnit.SECONDS)
            }
            readerThread.join(1000)
            val exit = runCatching { process.exitValue() }.getOrDefault(-1)
            ShortResult(
                exitCode = exit,
                output = synchronized(output) { output.toString() },
                error = if (!finished) "timeout setelah ${timeoutSeconds}s" else null
            )
        } catch (e: Exception) {
            ShortResult(-1, "", e.message ?: e.javaClass.simpleName)
        }
    }

    private fun parseVersion(output: String): String? {
        val versionLine = output.lineSequence().firstOrNull {
            it.contains("Nuclei Engine Version", ignoreCase = true)
        } ?: output
        return VERSION_REGEX.find(versionLine)?.groupValues?.get(1)
    }

    companion object {
        private const val PREFS_NAME = "nucdroid_cache"
        private const val KEY_TEMPLATE_COUNT = "template_count"
        private const val KEY_TECH_DETECT_PATH = "tech_detect_path"
        private const val GITHUB_LATEST_RELEASE = "https://api.github.com/repos/projectdiscovery/nuclei/releases/latest"
        private val VERSION_REGEX = Regex("(?i)v?(\\d+\\.\\d+\\.\\d+(?:[-+][0-9A-Za-z.-]+)?)")

        /**
         * Menentukan path template yang dipakai untuk sebuah perintah. Untuk preset
         * dengan -tags (mis. tech,misconfig,exposure) dipilih subfolder yang sempit
         * supaya Nuclei tidak memuat seluruh 14.955 template.
         */
        fun resolveTemplatePaths(root: File, command: String): List<String> {
            val rootPath = root.absolutePath
            if (!root.isDirectory) return listOf(rootPath)
            val tokens = runCatching { com.nucdroid.app.ai.CommandValidator.tokenize(command) }
                .getOrDefault(emptyList())
            fun valueOf(flag: String): String? {
                val index = tokens.indexOfFirst { it.lowercase() == flag }
                if (index < 0 || index + 1 >= tokens.size) return null
                val value = tokens[index + 1]
                return if (value.startsWith("-")) null else value
            }
            val tags = valueOf("-tags") ?: valueOf("-tag")
            val type = valueOf("-type")?.lowercase()

            if (!type.isNullOrBlank()) {
                val typeDirs = type.split(',')
                    .mapNotNull { raw ->
                        when (raw.trim()) {
                            "http" -> "http"
                            "dns" -> "dns"
                            "ssl", "tls" -> "ssl"
                            "network", "tcp" -> "network"
                            else -> null
                        }
                    }
                    .map { File(root, it) }
                    .filter { it.isDirectory }
                if (typeDirs.isNotEmpty()) {
                    return typeDirs.map { it.absolutePath }
                }
            }

            if (!tags.isNullOrBlank()) {
                val tagList = tags.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                val protocolTags = setOf("dns", "ssl", "tls", "network", "tcp", "ftp", "smtp", "ssh")
                if (tagList.any { it in protocolTags }) {
                    return listOf(rootPath)
                }
                val mapped = tagList.mapNotNull { tag ->
                    when (tag) {
                        "tech", "technology", "technologies" -> "http/technologies"
                        "misconfig", "misconfiguration", "misconfigurations" -> "http/misconfiguration"
                        "exposure", "exposures" -> "http/exposures"
                        "takeover", "takeovers" -> "http/takeovers"
                        "default-login", "default-logins" -> "http/default-logins"
                        "cve", "cves" -> "http/cves"
                        "xss", "sqli", "lfi", "rfi", "rce", "ssrf", "xxe", "ssti",
                        "redirect", "crlf", "csrf", "idor", "upload" -> "http/vulnerabilities"
                        else -> null
                    }
                }.distinct().map { File(root, it) }.filter { it.isDirectory }
                if (mapped.isNotEmpty()) {
                    return mapped.map { it.absolutePath }
                }
                val httpDir = File(root, "http")
                if (httpDir.isDirectory) return listOf(httpDir.absolutePath)
            }

            return listOf(rootPath)
        }

        val CATEGORY_PATHS = listOf(
            "http/cves",
            "http/vulnerabilities",
            "http/exposures",
            "http/misconfiguration",
            "http/default-logins",
            "http/takeovers",
            "dns",
            "ssl",
            "network"
        )
    }
}
