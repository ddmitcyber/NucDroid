package com.nucdroid.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.nucdroid.app.MainActivity
import com.nucdroid.app.NucDroidApp
import com.nucdroid.app.R
import com.nucdroid.app.ai.CommandValidator
import com.nucdroid.app.data.local.ParsedFinding
import com.nucdroid.app.nuclei.DastCrawler
import com.nucdroid.app.nuclei.LocalDnsProxy
import com.nucdroid.app.nuclei.NucleiOutputParser
import com.nucdroid.app.nuclei.NucleiPaths
import com.nucdroid.app.nuclei.NucleiTestCommand
import com.nucdroid.app.nuclei.OkHttpDastFetcher
import com.nucdroid.app.nuclei.RequestErrorDetector
import com.nucdroid.app.nuclei.ScanPhase
import com.nucdroid.app.nuclei.ScanStateHolder
import com.nucdroid.app.nuclei.TemplatePreset
import com.nucdroid.app.ui.formatDurationPrecise
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

private class StdoutStats {
    val total = AtomicInteger(0)
    val brace = AtomicInteger(0)
    val parsed = AtomicInteger(0)
    val failed = AtomicInteger(0)
    val firstFailedExample = AtomicReference<String?>(null)
}

class ScanService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var scanJob: Job? = null
    private var notificationManager: NotificationManager? = null

    private val app: NucDroidApp
        get() = application as NucDroidApp

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                if (scanJob?.isActive == true) {
                    ScanStateHolder.appendLine("[STOP] Membatalkan pemindaian...", "info")
                    updateNotification("Membatalkan pemindaian...", ongoing = true)
                    app.container.nucleiRunner.stop()
                } else {
                    stopSelf()
                }
            }

            ACTION_START -> {
                if (scanJob?.isActive == true) {
                    ScanStateHolder.appendLine("[INFO] Pemindaian lain masih berjalan.", "info")
                } else {
                    val command = intent.getStringExtra(EXTRA_COMMAND).orEmpty()
                    val prompt = intent.getStringExtra(EXTRA_PROMPT).orEmpty()
                    val mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_SCAN
                    val presetId = intent.getStringExtra(EXTRA_PRESET)
                    val dastAutoCrawl = intent.getBooleanExtra(EXTRA_DAST_CRAWL, true)
                    startForegroundNotification(
                        if (mode == MODE_TEST) "Menjalankan Tes Koneksi..." else "Memulai pemindaian..."
                    )
                    scanJob = serviceScope.launch {
                        if (mode == MODE_TEST) executeTest() else executeScan(command, prompt, presetId, dastAutoCrawl)
                    }
                }
            }

            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        app.container.nucleiRunner.stop()
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun executeScan(
        command: String,
        prompt: String,
        presetId: String? = null,
        dastAutoCrawl: Boolean = true
    ) {
        val startedAt = System.currentTimeMillis()
        fun elapsed(): Long = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
        fun logWaktu(stage: String) {
            val line = "[WAKTU] $stage: ${elapsed()}ms"
            ScanStateHolder.appendLine(line, "info")
            android.util.Log.i("NucDroidTiming", line)
        }
        fun failEarly(message: String, exitCode: Int? = null) {
            ScanStateHolder.appendLine("[ERROR] $message", "error", isError = true)
            logWaktu("Total aplikasi")
            ScanStateHolder.finish(
                phase = ScanPhase.FAILED,
                scanId = null,
                findingCount = 0,
                exitCode = exitCode,
                error = message
            )
            finishNotification("Gagal: ${message.take(80)}")
        }
        var dnsProxy: LocalDnsProxy? = null
        var dastListFile: File? = null
        try {
            ScanStateHolder.start(command, prompt, isTest = false, presetId = presetId)
            logWaktu("Tombol scan ditekan")
            ScanStateHolder.appendLine("[INFO] NucDroid memulai pemindaian...", "info")
            ScanStateHolder.appendLine("$ $command", "info")
            updateNotification("Memulai pemindaian...", ongoing = true)

            val manager = app.container.nucleiManager
            val settings = app.container.settingsStore.settings.value
            val useLocalDns = settings.nuclei.useLocalDns
            val templatesPath = manager.templatesDir.absolutePath
            val preset = TemplatePreset.fromId(presetId)
            ScanStateHolder.appendLine("[INFO] HOME: ${NucleiPaths.homeDir(this).absolutePath}", "info")
            ScanStateHolder.appendLine("[INFO] Template dir: $templatesPath", "info")
            if (preset != null) {
                ScanStateHolder.appendLine("[INFO] Preset: ${preset.label}", "info")
                if (preset.note != null && preset.warningLevel != TemplatePreset.WarningLevel.NONE) {
                    ScanStateHolder.appendLine("[WARN] ${preset.note}", "info")
                }
            }

            withContext(Dispatchers.IO) { NucleiPaths.migrateLegacy(this@ScanService) }

            val normalized = CommandValidator.normalize(command)
            val effectiveTarget = CommandValidator.extractTarget(normalized)
            var preferredPaths: List<String>
            var executionCommand: String
            if (preset != null) {
                val (existing, skipped) = withContext(Dispatchers.IO) { manager.resolvePresetPaths(preset) }
                if (skipped.isNotEmpty()) {
                    val kind = if (preset.files.isNotEmpty()) "Template preset" else "Folder template"
                    ScanStateHolder.appendLine(
                        "[WARN] $kind dilewati (tidak ada): ${skipped.joinToString(", ")}",
                        "info"
                    )
                }
                preferredPaths = existing.map { it.absolutePath }
                if (preferredPaths.isEmpty()) {
                    val message = if (preset == TemplatePreset.DAST) {
                        "Preset DAST gagal: folder template 'fuzzing' atau 'dast' tidak ditemukan di $templatesPath. " +
                            "Scan dibatalkan dan tidak memakai folder lain. " +
                            "Buka tab Templates lalu tekan Update Templates agar folder fuzzing/dast tersedia."
                    } else {
                        "Tidak ada folder template untuk preset ${preset.label}. " +
                            "Folder yang dicari: ${preset.folders.joinToString(", ")}. " +
                            "Tekan Update Templates di tab Templates lalu coba lagi."
                    }
                    failEarly(message)
                    return
                }
                executionCommand = CommandValidator.ensureTemplatePaths(
                    CommandValidator.ensureTemplatePath(normalized, templatesPath),
                    preferredPaths
                )
            } else {
                preferredPaths = manager.resolveTemplatePaths(normalized)
                executionCommand = CommandValidator.ensureTemplatePaths(
                    CommandValidator.ensureTemplatePath(normalized, templatesPath),
                    preferredPaths
                )
            }
            ScanStateHolder.appendLine("[INFO] Folder template: ${preferredPaths.joinToString(", ")}", "info")
            logWaktu("Validasi target selesai")

            val hasProxyFlag = runCatching {
                CommandValidator.tokenize(executionCommand).any {
                    it == "-proxy" || it == "-p" || it.startsWith("-proxy=")
                }
            }.getOrDefault(false)

            var localProxyUrl: String? = null
            if (useLocalDns && !hasProxyFlag) {
                val proxy = LocalDnsProxy()
                // Tunggu proxy lokal maksimal 5 detik; jika toggle OFF blok ini dilewati total.
                val proxyPort = withTimeoutOrNull(5_000) {
                    runInterruptible(Dispatchers.IO) { proxy.start() }
                }
                if (proxyPort != null) {
                    dnsProxy = proxy
                    localProxyUrl = "http://127.0.0.1:$proxyPort"
                    ScanStateHolder.setProxyActive(true)
                    ScanStateHolder.appendLine(
                        "[INFO] Resolver DNS lokal AKTIF di 127.0.0.1:$proxyPort untuk koneksi HTTP/HTTPS.",
                        "info"
                    )
                } else {
                    proxy.close()
                    ScanStateHolder.setProxyActive(false)
                    ScanStateHolder.appendLine(
                        "[WARN] Resolver DNS lokal gagal/melewati 5 detik. Scan memakai DNS sistem.",
                        "info"
                    )
                }
            } else if (hasProxyFlag) {
                ScanStateHolder.setProxyActive(true)
                ScanStateHolder.appendLine("[INFO] Proxy eksplisit pada perintah dipakai.", "info")
            } else {
                ScanStateHolder.setProxyActive(false)
                ScanStateHolder.appendLine(
                    "[INFO] Resolver DNS lokal NONAKTIF. Scan memakai DNS sistem (dilewati).",
                    "info"
                )
            }
            logWaktu("Resolver/proxy siap atau dilewati")

            // Jumlah template dari cache DataStore; dibatasi 5 detik per tahap.
            var templateCount = withTimeoutOrNull(5_000) {
                runInterruptible(Dispatchers.IO) { manager.cachedTemplateCount() }
            } ?: 0
            ScanStateHolder.appendLine("[INFO] Template (cache): $templateCount", "info")

            if (templateCount == 0) {
                ScanStateHolder.appendLine(
                    "[WARN] Template belum tersedia. Cek/update template dibatasi 5 detik...",
                    "info"
                )
                updateNotification("Memeriksa template Nuclei...", ongoing = true)
                var updateExit: Int? = null
                withTimeoutOrNull(5_000) {
                    updateExit = runInterruptible(Dispatchers.IO) {
                        manager.updateTemplates({ line ->
                            if (line.isNotBlank()) {
                                val severity = NucleiOutputParser.severityOf(line)
                                ScanStateHolder.appendLine(line, severity, isError = severity == "error")
                            }
                        }, useLocalDns)
                    }
                }
                templateCount = withTimeoutOrNull(5_000) {
                    runInterruptible(Dispatchers.IO) { manager.cachedTemplateCount() }
                } ?: 0
                ScanStateHolder.appendLine("[INFO] Template (cache): $templateCount", "info")
                if (templateCount == 0) {
                    failEarly(
                        "Template Nuclei belum tersedia. Cek/update template melewati batas 5 detik " +
                            "(exit ${updateExit ?: "timeout"}). Buka tab Templates lalu tekan Download / Update Template.",
                        updateExit
                    )
                    return
                }
                ScanStateHolder.appendLine("[INFO] Template siap. Melanjutkan pemindaian...", "info")
                updateNotification("Menjalankan pemindaian Nuclei...", ongoing = true)
                if (preset != null) {
                    val (existing, skipped) = withContext(Dispatchers.IO) { manager.resolvePresetPaths(preset) }
                    if (skipped.isNotEmpty()) {
                        val kind = if (preset.files.isNotEmpty()) "Template preset" else "Folder template"
                        ScanStateHolder.appendLine(
                            "[WARN] $kind dilewati (tidak ada): ${skipped.joinToString(", ")}",
                            "info"
                        )
                    }
                    preferredPaths = existing.map { it.absolutePath }
                    if (preferredPaths.isEmpty()) {
                        val message = if (preset == TemplatePreset.DAST) {
                            "Preset DAST gagal: folder template 'fuzzing' atau 'dast' tidak ditemukan di $templatesPath " +
                                "setelah update. Scan dibatalkan dan tidak memakai folder lain."
                        } else {
                            "Tidak ada folder template untuk preset ${preset.label} setelah update."
                        }
                        failEarly(message)
                        return
                    }
                } else {
                    preferredPaths = manager.resolveTemplatePaths(normalized)
                }
                executionCommand = CommandValidator.ensureTemplatePaths(
                    CommandValidator.ensureTemplatePath(normalized, templatesPath),
                    preferredPaths
                )
                ScanStateHolder.appendLine("[INFO] Folder template: ${preferredPaths.joinToString(", ")}", "info")
            }
            logWaktu("Cek update selesai atau dilewati")

            val estimatedCount = withTimeoutOrNull(5_000) {
                runInterruptible(Dispatchers.IO) { manager.templateCountForFolders(preferredPaths) }
            } ?: 0
            ScanStateHolder.appendLine(
                "[INFO] Perkiraan jumlah file template di folder itu: $estimatedCount",
                "info"
            )
            if (preset != null) {
                ScanStateHolder.appendLine(
                    "[INFO] Jumlah template preset ${preset.label} yang akan dijalankan: $estimatedCount",
                    "info"
                )
                if (preset.files.isNotEmpty()) {
                    val names = preferredPaths.map { path ->
                        runCatching {
                            java.io.File(path).relativeTo(manager.templatesDir).path.replace('\\', '/')
                        }.getOrDefault(path)
                    }
                    ScanStateHolder.appendLine(
                        "[INFO] Preset ${preset.label}: ${names.size} file template spesifik akan dijalankan",
                        "info"
                    )
                    names.forEachIndexed { index, name ->
                        ScanStateHolder.appendLine("[INFO]   ${index + 1}. $name", "info")
                    }
                    if (names.size > 50) {
                        ScanStateHolder.appendLine(
                            "[WARN] Preset ${preset.label} belum sempit: ${names.size} template (> 50).",
                            "info"
                        )
                    }
                }
            }

            // Crawler DAST: cari URL berparameter sebelum Nuclei dijalankan.
            if (preset == TemplatePreset.DAST) {
                if (!dastAutoCrawl) {
                    ScanStateHolder.appendLine(
                        "[DAST] Cari parameter otomatis NONAKTIF, memakai target apa adanya (-u).",
                        "info"
                    )
                } else {
                    updateNotification("Mencari URL berparameter...", ongoing = true)
                    val discovery = withContext(Dispatchers.IO) {
                        DastCrawler.discover(
                            effectiveTarget,
                            localProxyUrl?.let { OkHttpDastFetcher(it) },
                            onLog = { line -> ScanStateHolder.appendLine(line, "info") }
                        )
                    }
                    if (discovery.alreadyParameterized) {
                        ScanStateHolder.appendLine(
                            "[DAST] Target sudah berparameter, crawler dilewati.",
                            "info"
                        )
                    } else {
                        ScanStateHolder.appendLine(
                            "[DAST] Total request crawler/verifikasi: ${discovery.requestsMade}.",
                            "info"
                        )
                        ScanStateHolder.appendLine(
                            "[DAST] Form POST dilewati: ${discovery.skippedPostForms} (hanya URL GET yang dikirim ke Nuclei).",
                            "info"
                        )
                    }
                    ScanStateHolder.appendLine(
                        "[DAST] URL berparameter ditemukan: ${discovery.urls.size}",
                        "info"
                    )
                    discovery.urls.forEachIndexed { index, url ->
                        ScanStateHolder.appendLine("[DAST] ${index + 1}. $url", "info")
                    }
                    if (discovery.urls.isNotEmpty()) {
                        val listFile = withContext(Dispatchers.IO) {
                            runCatching {
                                File(cacheDir, "dast-targets-${System.currentTimeMillis()}.txt").apply {
                                    writeText(discovery.urls.joinToString("\n"))
                                }
                            }.getOrNull()
                        }
                        if (listFile != null) {
                            dastListFile = listFile
                            executionCommand = CommandValidator.replaceTargetWithList(
                                executionCommand,
                                listFile.absolutePath
                            )
                            ScanStateHolder.appendLine(
                                "[DAST] Daftar target ditulis ke ${listFile.absolutePath}",
                                "info"
                            )
                        } else {
                            ScanStateHolder.appendLine(
                                "[WARN] Gagal menulis daftar target DAST; memakai target tunggal.",
                                "info"
                            )
                        }
                    }
                    logWaktu("Crawler DAST selesai")
                }
            }

            // Pertahankan path template sempit yang sudah ditentukan di atas.
            executionCommand = CommandValidator.ensureTemplatePaths(executionCommand, preferredPaths)
            if (localProxyUrl != null) {
                executionCommand = "$executionCommand -proxy $localProxyUrl"
            }
            // Pastikan -jsonl, -nc, -duc, -ni ada dan -stats tidak ikut.
            executionCommand = CommandValidator.ensureRequiredFlags(executionCommand)
            // Flag -insecure hanya dipakai bila binary mendukungnya. Build Nuclei baru
            // (mis. v3.11.1) menolak flag itu (exit 2) dan sudah menerima sertifikat
            // target tanpa verifikasi TLS secara default.
            if (CommandValidator.tokenize(executionCommand).any { it == "-insecure" }) {
                val insecureSupported = withContext(Dispatchers.IO) { manager.supportsInsecureFlag() }
                if (!insecureSupported) {
                    executionCommand = CommandValidator.removeFlag(executionCommand, "-insecure")
                    ScanStateHolder.appendLine(
                        "[WARN] Flag -insecure dilewati: binary Nuclei ini tidak mengenalnya. " +
                            "Nuclei tetap menerima sertifikat target tanpa verifikasi TLS (perilaku default).",
                        "info"
                    )
                }
            }
            ScanStateHolder.setCommand(executionCommand)
            ScanStateHolder.appendLine("[INFO] Target final: $effectiveTarget", "info")
            ScanStateHolder.appendLine("[INFO] Perintah Nuclei lengkap: $executionCommand", "info")
            ScanStateHolder.appendLine(
                "[INFO] Argumen: ${CommandValidator.tokenize(executionCommand).drop(1).joinToString(" ")}",
                "info"
            )
            logWaktu("Perintah Nuclei disusun")

            val verboseOutput = runCatching {
                CommandValidator.tokenize(executionCommand).any { it == "-v" || it == "-verbose" }
            }.getOrDefault(false)

            val findings = Collections.synchronizedList(mutableListOf<ParsedFinding>())
            val jsonCount = AtomicInteger(0)
            val requestErrors = AtomicInteger(0)
            val nucleiDurationMs = AtomicLong(0L)
            val firstJsonLogged = AtomicBoolean(false)
            val firstLogLogged = AtomicBoolean(false)
            val templatesLoadedLogged = AtomicBoolean(false)
            val firstErrorLogged = AtomicBoolean(false)
            val firstRequestError = AtomicReference<String?>(null)
            val sawIoTimeout = AtomicBoolean(false)
            val sawPortClosed = AtomicBoolean(false)
            val stdoutStats = StdoutStats()
            val requestLogCounter = AtomicInteger(0)
            val scanCompletedLogged = AtomicBoolean(false)
            val executedTemplates = AtomicInteger(0)
            val httpConnections = AtomicInteger(0)
            val templateVersion = AtomicReference("")
            var lastNotifiedCount = 0

            val outcome = withContext(Dispatchers.IO) {
                app.container.nucleiRunner.run(
                    command = executionCommand,
                    onProcessStarted = { logWaktu("Proses Nuclei dimulai (ProcessBuilder.start)") },
                    onProcessExit = { logWaktu("Proses Nuclei exit") },
                    onFirstLog = {
                        if (firstLogLogged.compareAndSet(false, true)) {
                            logWaktu("Baris pertama dari Nuclei")
                        }
                    },
                    onTemplatesLoaded = {
                        if (templatesLoadedLogged.compareAndSet(false, true)) {
                            logWaktu("Templates loaded / Executing diterima")
                        }
                    },
                    onScanCompleted = {
                        if (scanCompletedLogged.compareAndSet(false, true)) {
                            logWaktu("Scan completed diterima")
                        }
                    },
                    onForcedStop = {
                        ScanStateHolder.appendLine(
                            "[WARN] Proses tidak exit setelah scan selesai, dihentikan paksa.",
                            "info"
                        )
                    },
                    onLine = { line, isStderr ->
                        handleLine(
                            line = line,
                            isStderr = isStderr,
                            findings = findings,
                            jsonCount = jsonCount,
                            requestErrors = requestErrors,
                            rawJsonOutput = false,
                            verboseOutput = verboseOutput,
                            nucleiDurationMs = nucleiDurationMs,
                            firstRequestError = firstRequestError,
                            firstErrorLogged = firstErrorLogged,
                            sawIoTimeout = sawIoTimeout,
                            sawPortClosed = sawPortClosed,
                            stdoutStats = stdoutStats,
                            requestLogCounter = requestLogCounter,
                            executedTemplates = executedTemplates,
                            httpConnections = httpConnections,
                            templateVersion = templateVersion,
                            onFirstJson = {
                                if (firstJsonLogged.compareAndSet(false, true)) {
                                    logWaktu("Baris JSON pertama diterima")
                                }
                            },
                            onFinding = { _ ->
                                val size = findings.size
                                if (size - lastNotifiedCount >= 3) {
                                    lastNotifiedCount = size
                                    updateNotification("$size temuan sementara...", ongoing = true)
                                }
                            }
                        )
                    }
                )
            }

            val acceptedJson = jsonCount.get()
            val requestErrorCount = requestErrors.get()
            val effectiveExit = if (outcome.forcedStop) 0 else outcome.exitCode
            ScanStateHolder.appendLine("[INFO] Exit code: $effectiveExit", "info")
            ScanStateHolder.appendLine("[INFO] JSON diterima: $acceptedJson", "info")
            ScanStateHolder.appendLine("[INFO] Total error request: $requestErrorCount", "info")
            ScanStateHolder.appendLine(
                "[INFO] Statistik stdout: total_baris=${stdoutStats.total.get()}, " +
                    "diawali_{=${stdoutStats.brace.get()}, JSON_berhasil=${stdoutStats.parsed.get()}, " +
                    "JSON_gagal=${stdoutStats.failed.get()}",
                "info"
            )
            stdoutStats.firstFailedExample.get()?.let { example ->
                ScanStateHolder.appendLine(
                    "[WARN] Contoh baris JSON gagal diparsing: ${example.take(300)}",
                    "info"
                )
            }
            if (requestLogCounter.get() > 0) {
                ScanStateHolder.appendLine(
                    "[INFO] Log request verbose diringkas: ${requestLogCounter.get()} baris",
                    "info"
                )
            }
            if (outcome.lastStderr != null && effectiveExit != 0) {
                ScanStateHolder.appendLine("[STDERR] ${outcome.lastStderr}", "error", isError = true)
            }

            val stopped = outcome.stopped
            val failedByExit = !stopped && effectiveExit != 0
            val phase = when {
                stopped -> ScanPhase.CANCELLED
                failedByExit -> ScanPhase.FAILED
                else -> ScanPhase.COMPLETED
            }
            val firstError = firstRequestError.get().orEmpty()
            val portTimeout = RequestErrorDetector.isPortTimeout(firstError) ||
                (sawIoTimeout.get() && sawPortClosed.get())
            val httpConnectionCount = httpConnections.get()
            val dastFuzzingIdle = preset == TemplatePreset.DAST &&
                !stopped && !failedByExit && findings.isEmpty() &&
                httpConnectionCount < 20
            val warning = when {
                dastFuzzingIdle -> DastCrawler.FUZZING_NOT_RUNNING_MESSAGE
                !stopped && !failedByExit && findings.isEmpty() && requestErrorCount > 0 -> {
                    if (portTimeout) {
                        RequestErrorDetector.PORT_TIMEOUT_MESSAGE
                    } else {
                        "0 temuan, ada $requestErrorCount error request. Cek terminal / coba Tes Koneksi."
                    }
                }
                else -> null
            }
            val dbStatus = when {
                stopped -> "CANCELLED"
                failedByExit -> "FAILED"
                warning != null -> "WARNING"
                else -> "COMPLETED"
            }
            val target = effectiveTarget

            val saveResult = withContext(Dispatchers.IO) {
                runCatching {
                    app.container.repository.saveScan(
                        target = target,
                        prompt = prompt,
                        command = executionCommand,
                        createdAt = startedAt,
                        findingCount = findings.size,
                        status = dbStatus,
                        findings = findings.toList(),
                        presetId = preset?.id.orEmpty(),
                        durationMs = elapsed(),
                        executedTemplates = executedTemplates.get(),
                        httpConnections = httpConnectionCount,
                        templateVersion = templateVersion.get()
                    )
                }
            }
            val scanId = saveResult.getOrNull()
            val saveError = saveResult.exceptionOrNull()?.let {
                "Gagal menyimpan riwayat: ${it.message ?: it.javaClass.simpleName}"
            }
            logWaktu("Hasil tersimpan ke Room")
            val error = when {
                stopped -> null
                failedByExit -> outcome.error ?: "Nuclei keluar dengan kode $effectiveExit."
                else -> saveError
            }

            when {
                stopped -> {
                    ScanStateHolder.appendLine(
                        "[STOP] Pemindaian dibatalkan. ${findings.size} temuan tersimpan.",
                        "info"
                    )
                }
                error != null -> {
                    ScanStateHolder.appendLine("[ERROR] $error", "error", isError = true)
                }
                warning != null -> {
                    ScanStateHolder.appendLine("[WARN] $warning", "info")
                }
                else -> {
                    ScanStateHolder.appendLine(
                        "[SELESAI] Pemindaian selesai. ${findings.size} temuan disimpan.",
                        "info"
                    )
                }
            }

            if (httpConnectionCount > 0 || preset == TemplatePreset.DAST) {
                ScanStateHolder.appendLine("[INFO] HTTP connections: $httpConnectionCount", "info")
            }
            nucleiDurationMs.get().takeIf { it > 0L }?.let { duration ->
                ScanStateHolder.appendLine(
                    "[INFO] Durasi Nuclei: ${formatDurationPrecise(duration)}",
                    "info"
                )
            }
            ScanStateHolder.appendLine(
                "[INFO] Durasi total aplikasi: ${formatDurationPrecise(elapsed())}",
                "info"
            )
            logWaktu("Total aplikasi")
            ScanStateHolder.finish(
                phase = phase,
                scanId = scanId,
                findingCount = findings.size,
                exitCode = effectiveExit,
                error = error,
                warning = warning,
                jsonCount = acceptedJson,
                lastStderr = outcome.lastStderr,
                hasRequestErrors = requestErrorCount > 0,
                requestErrorCount = requestErrorCount,
                nucleiDurationMs = nucleiDurationMs.get().takeIf { it > 0L },
                executedTemplates = executedTemplates.get().takeIf { it > 0 },
                httpConnections = httpConnectionCount.takeIf { it > 0 }
            )

            val notificationText = when {
                stopped -> "Dibatalkan: ${findings.size} temuan"
                failedByExit -> "Gagal: ${(error ?: "exit $effectiveExit").take(80)}"
                warning == DastCrawler.FUZZING_NOT_RUNNING_MESSAGE -> "Selesai: 0 temuan, fuzzing sepertinya tidak berjalan"
                warning != null -> "Selesai: 0 temuan, $requestErrorCount error request"
                else -> "Selesai: ${findings.size} temuan ditemukan"
            }
            finishNotification(notificationText)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = "Terjadi kesalahan tak terduga: ${e.message ?: e.javaClass.simpleName}"
            ScanStateHolder.appendLine("[ERROR] $message", "error", isError = true)
            ScanStateHolder.fail(message)
            finishNotification("Gagal: ${message.take(80)}")
        } finally {
            dastListFile?.let { file -> runCatching { file.delete() } }
            dnsProxy?.close()
            scanJob = null
            stopSelf()
        }
    }

    private suspend fun executeTest() {
        val startedAt = System.currentTimeMillis()
        fun elapsed(): Long = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
        fun logWaktu(stage: String) {
            val line = "[WAKTU] $stage: ${elapsed()}ms"
            ScanStateHolder.appendLine(line, "info")
            android.util.Log.i("NucDroidTiming", line)
        }
        try {
            ScanStateHolder.start("", "Tes Koneksi", isTest = true)
            logWaktu("Tombol scan ditekan")
            ScanStateHolder.appendLine("[INFO] NucDroid memulai Tes Koneksi...", "info")
            updateNotification("Menjalankan Tes Koneksi...", ongoing = true)

            val manager = app.container.nucleiManager
            val templatesPath = manager.templatesDir.absolutePath
            ScanStateHolder.appendLine("[INFO] HOME: ${NucleiPaths.homeDir(this).absolutePath}", "info")
            ScanStateHolder.appendLine("[INFO] Template dir: $templatesPath", "info")
            ScanStateHolder.setProxyActive(false)
            ScanStateHolder.appendLine(
                "[INFO] Resolver DNS lokal NONAKTIF untuk Tes Koneksi (memakai DNS sistem).",
                "info"
            )

            val binary = manager.resolveBinary()
            if (binary == null) {
                val message = "Binary nuclei tidak ditemukan di perangkat."
                ScanStateHolder.appendLine("[ERROR] $message", "error", isError = true)
                logWaktu("Total aplikasi")
                ScanStateHolder.finish(
                    phase = ScanPhase.FAILED,
                    scanId = null,
                    findingCount = 0,
                    exitCode = null,
                    error = message,
                    testSucceeded = false
                )
                finishNotification("Tes koneksi gagal: binary tidak ada")
                return
            }

            // Cek path standar langsung; pencarian rekursif hanya bila file tidak ada.
            val template = withTimeoutOrNull(5_000) {
                runInterruptible(Dispatchers.IO) {
                    NucleiPaths.migrateLegacy(this@ScanService)
                    manager.findTechDetectTemplate()
                }
            }
            logWaktu("Validasi target selesai")
            logWaktu("Resolver/proxy siap atau dilewati")
            if (template == null) {
                val message = "Template tech-detect.yaml tidak ditemukan"
                ScanStateHolder.appendLine("[ERROR] $message", "error", isError = true)
                logWaktu("Total aplikasi")
                ScanStateHolder.finish(
                    phase = ScanPhase.FAILED,
                    scanId = null,
                    findingCount = 0,
                    exitCode = null,
                    error = message,
                    testSucceeded = false
                )
                finishNotification("Tes koneksi gagal: template tidak ada")
                return
            }

            val templateCount = withTimeoutOrNull(5_000) {
                runInterruptible(Dispatchers.IO) { manager.cachedTemplateCount() }
            } ?: 0
            ScanStateHolder.appendLine("[INFO] Folder template: ${template.absolutePath}", "info")
            ScanStateHolder.appendLine("[INFO] Perkiraan jumlah file template di folder itu: 1", "info")
            ScanStateHolder.appendLine("[INFO] Template (cache): $templateCount", "info")
            logWaktu("Cek update selesai atau dilewati")

            val display = CommandValidator.ensureRequiredFlags(NucleiTestCommand.display(template))
            ScanStateHolder.setCommand(display)
            ScanStateHolder.appendLine("[INFO] Template: ${template.absolutePath}", "info")
            ScanStateHolder.appendLine("[INFO] Perintah Nuclei lengkap: $display", "info")
            logWaktu("Perintah Nuclei disusun")

            val findings = Collections.synchronizedList(mutableListOf<ParsedFinding>())
            val jsonCount = AtomicInteger(0)
            val requestErrors = AtomicInteger(0)
            val nucleiDurationMs = AtomicLong(0L)
            val firstJsonLogged = AtomicBoolean(false)
            val firstLogLogged = AtomicBoolean(false)
            val templatesLoadedLogged = AtomicBoolean(false)
            val firstErrorLogged = AtomicBoolean(false)
            val firstRequestError = AtomicReference<String?>(null)
            val sawIoTimeout = AtomicBoolean(false)
            val sawPortClosed = AtomicBoolean(false)
            val stdoutStats = StdoutStats()
            val requestLogCounter = AtomicInteger(0)
            val scanCompletedLogged = AtomicBoolean(false)
            val executedTemplates = AtomicInteger(0)
            val httpConnections = AtomicInteger(0)
            val templateVersion = AtomicReference("")

            val outcome = withContext(Dispatchers.IO) {
                app.container.nucleiRunner.runTest(
                    template = template,
                    onProcessStarted = { logWaktu("Proses Nuclei dimulai (ProcessBuilder.start)") },
                    onProcessExit = { logWaktu("Proses Nuclei exit") },
                    onFirstLog = {
                        if (firstLogLogged.compareAndSet(false, true)) {
                            logWaktu("Baris pertama dari Nuclei")
                        }
                    },
                    onTemplatesLoaded = {
                        if (templatesLoadedLogged.compareAndSet(false, true)) {
                            logWaktu("Templates loaded / Executing diterima")
                        }
                    },
                    onScanCompleted = {
                        if (scanCompletedLogged.compareAndSet(false, true)) {
                            logWaktu("Scan completed diterima")
                        }
                    },
                    onForcedStop = {
                        ScanStateHolder.appendLine(
                            "[WARN] Proses tidak exit setelah scan selesai, dihentikan paksa.",
                            "info"
                        )
                    },
                    onLine = { line, isStderr ->
                        handleLine(
                            line = line,
                            isStderr = isStderr,
                            findings = findings,
                            jsonCount = jsonCount,
                            requestErrors = requestErrors,
                            rawJsonOutput = true,
                            verboseOutput = true,
                            nucleiDurationMs = nucleiDurationMs,
                            firstRequestError = firstRequestError,
                            firstErrorLogged = firstErrorLogged,
                            sawIoTimeout = sawIoTimeout,
                            sawPortClosed = sawPortClosed,
                            stdoutStats = stdoutStats,
                            requestLogCounter = requestLogCounter,
                            executedTemplates = executedTemplates,
                            httpConnections = httpConnections,
                            templateVersion = templateVersion,
                            onFirstJson = {
                                if (firstJsonLogged.compareAndSet(false, true)) {
                                    logWaktu("Baris JSON pertama diterima")
                                }
                            },
                            onFinding = { }
                        )
                    }
                )
            }

            val acceptedJson = jsonCount.get()
            val requestErrorCount = requestErrors.get()
            val effectiveExit = if (outcome.forcedStop) 0 else outcome.exitCode
            ScanStateHolder.appendLine("[INFO] Exit code: $effectiveExit", "info")
            ScanStateHolder.appendLine("[INFO] JSON diterima: $acceptedJson", "info")
            ScanStateHolder.appendLine("[INFO] Total error request: $requestErrorCount", "info")
            ScanStateHolder.appendLine(
                "[INFO] Statistik stdout: total_baris=${stdoutStats.total.get()}, " +
                    "diawali_{=${stdoutStats.brace.get()}, JSON_berhasil=${stdoutStats.parsed.get()}, " +
                    "JSON_gagal=${stdoutStats.failed.get()}",
                "info"
            )
            stdoutStats.firstFailedExample.get()?.let { example ->
                ScanStateHolder.appendLine(
                    "[WARN] Contoh baris JSON gagal diparsing: ${example.take(300)}",
                    "info"
                )
            }
            if (requestLogCounter.get() > 0) {
                ScanStateHolder.appendLine(
                    "[INFO] Log request verbose diringkas: ${requestLogCounter.get()} baris",
                    "info"
                )
            }

            val success = !outcome.stopped && effectiveExit == 0 && acceptedJson >= 1
            val stderrDetail = outcome.lastStderr?.takeIf { it.isNotBlank() }
            val detail = when {
                success -> null
                outcome.stopped -> "Tes koneksi dibatalkan."
                effectiveExit != 0 -> outcome.error
                    ?: stderrDetail
                    ?: "Nuclei keluar dengan kode $effectiveExit."
                else -> buildString {
                    append("Nuclei tidak mengeluarkan JSON yang valid (0 temuan). ")
                    append("Periksa koneksi internet/DNS.")
                    if (!stderrDetail.isNullOrBlank()) {
                        append(" Stderr terakhir: ")
                        append(stderrDetail.take(300))
                    }
                }
            }

            val saveResult = withContext(Dispatchers.IO) {
                runCatching {
                    app.container.repository.saveScan(
                        target = NucleiTestCommand.TARGET,
                        prompt = "Tes Koneksi",
                        command = display,
                        createdAt = startedAt,
                        findingCount = findings.size,
                        status = if (success) "COMPLETED" else "FAILED",
                        findings = findings.toList(),
                        presetId = "",
                        durationMs = elapsed(),
                        executedTemplates = executedTemplates.get(),
                        httpConnections = httpConnections.get(),
                        templateVersion = templateVersion.get()
                    )
                }
            }
            val scanId = saveResult.getOrNull()
            logWaktu("Hasil tersimpan ke Room")
            nucleiDurationMs.get().takeIf { it > 0L }?.let { duration ->
                ScanStateHolder.appendLine(
                    "[INFO] Durasi Nuclei: ${formatDurationPrecise(duration)}",
                    "info"
                )
            }
            ScanStateHolder.appendLine(
                "[INFO] Durasi total aplikasi: ${formatDurationPrecise(elapsed())}",
                "info"
            )

            if (success) {
                ScanStateHolder.appendLine(
                    "[INFO] TES BERHASIL: Nuclei, DNS, internet, dan parser normal.",
                    "info"
                )
                logWaktu("Total aplikasi")
                ScanStateHolder.finish(
                    phase = ScanPhase.COMPLETED,
                    scanId = scanId,
                    findingCount = findings.size,
                    exitCode = effectiveExit,
                    error = null,
                    jsonCount = acceptedJson,
                    lastStderr = outcome.lastStderr,
                    testSucceeded = true,
                    nucleiDurationMs = nucleiDurationMs.get().takeIf { it > 0L }
                )
                finishNotification("Tes koneksi berhasil: ${findings.size} temuan")
            } else {
                val message = detail ?: "Tes koneksi gagal."
                ScanStateHolder.appendLine("[ERROR] TES GAGAL: $message", "error", isError = true)
                logWaktu("Total aplikasi")
                ScanStateHolder.finish(
                    phase = ScanPhase.FAILED,
                    scanId = scanId,
                    findingCount = findings.size,
                    exitCode = effectiveExit,
                    error = message,
                    jsonCount = acceptedJson,
                    lastStderr = outcome.lastStderr,
                    testSucceeded = false,
                    nucleiDurationMs = nucleiDurationMs.get().takeIf { it > 0L }
                )
                finishNotification("Tes koneksi gagal: ${message.take(70)}")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = "Terjadi kesalahan tak terduga: ${e.message ?: e.javaClass.simpleName}"
            ScanStateHolder.appendLine("[ERROR] $message", "error", isError = true)
            ScanStateHolder.fail(message)
            ScanStateHolder.finish(
                phase = ScanPhase.FAILED,
                scanId = null,
                findingCount = 0,
                exitCode = null,
                error = message,
                testSucceeded = false
            )
            finishNotification("Tes koneksi gagal: ${message.take(70)}")
        } finally {
            scanJob = null
            stopSelf()
        }
    }

    private fun handleLine(
        line: String,
        isStderr: Boolean,
        findings: MutableList<ParsedFinding>,
        jsonCount: AtomicInteger,
        requestErrors: AtomicInteger,
        rawJsonOutput: Boolean,
        verboseOutput: Boolean,
        nucleiDurationMs: AtomicLong,
        firstRequestError: AtomicReference<String?>,
        firstErrorLogged: AtomicBoolean,
        sawIoTimeout: AtomicBoolean,
        sawPortClosed: AtomicBoolean,
        stdoutStats: StdoutStats,
        requestLogCounter: AtomicInteger,
        executedTemplates: AtomicInteger,
        httpConnections: AtomicInteger,
        templateVersion: AtomicReference<String>,
        onFirstJson: () -> Unit,
        onFinding: (ParsedFinding) -> Unit
    ) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return
        if (!isStderr) stdoutStats.total.incrementAndGet()

        // Baris verbose request berulang diringkas menjadi hitungan agar terminal
        // tidak penuh dan baris penting/JSON tidak terbuang.
        if (!isStderr && trimmed.contains("Sent HTTP request", ignoreCase = true)) {
            val count = requestLogCounter.incrementAndGet()
            if (count == 1 || count % 100 == 0) {
                ScanStateHolder.appendLine(
                    "[INFO] Log request diringkas: $count baris (contoh: ${trimmed.take(160)})",
                    "info"
                )
            }
            return
        }

        if (trimmed.contains("Scan completed in", ignoreCase = true)) {
            NucleiOutputParser.parseNucleiDurationMs(trimmed)?.let { nucleiDurationMs.set(it) }
        }

        // Bukti jumlah template yang benar-benar dieksekusi (penting saat 0 temuan).
        NucleiOutputParser.parseExecutedTemplates(trimmed)?.let { count ->
            if (executedTemplates.compareAndSet(0, count)) {
                ScanStateHolder.appendLine("[INFO] Template dieksekusi: $count", "info")
            }
        }

        NucleiOutputParser.parseHttpConnections(trimmed)?.let { count ->
            httpConnections.set(count)
        }

        NucleiOutputParser.parseTemplatesVersion(trimmed)?.let { version ->
            templateVersion.compareAndSet("", version)
        }

        val isRequestError = RequestErrorDetector.contains(trimmed)
        if (isRequestError) {
            requestErrors.incrementAndGet()
            firstRequestError.compareAndSet(null, trimmed)
            val lower = trimmed.lowercase()
            if (lower.contains("i/o timeout")) sawIoTimeout.set(true)
            if (lower.contains("port closed or filtered")) sawPortClosed.set(true)
        }

        if (isStderr) {
            val isErr = trimmed.startsWith("[FTL]") ||
                trimmed.startsWith("[ERR]") ||
                trimmed.contains("[FTL]") ||
                trimmed.contains("[ERR]")
            if (isRequestError) {
                // Ringkasan error pertama saja; ratusan error identik dihitung lalu diringkas.
                if (verboseOutput || firstErrorLogged.compareAndSet(false, true)) {
                    ScanStateHolder.appendLine("[STDERR] $line", "error", isError = true)
                }
                return
            }
            if (verboseOutput || isErr || isImportantLog(trimmed) ||
                trimmed.contains("no templates provided", ignoreCase = true)
            ) {
                ScanStateHolder.appendLine("[STDERR] $line", if (isErr) "error" else null, isError = isErr)
            }
            return
        }

        if (trimmed.startsWith("{")) {
            stdoutStats.brace.incrementAndGet()
            val obj = NucleiOutputParser.parseJsonObject(trimmed)
            if (obj != null) {
                stdoutStats.parsed.incrementAndGet()
                jsonCount.incrementAndGet()
                if (jsonCount.get() == 1) onFirstJson()
                ScanStateHolder.setJsonCount(jsonCount.get())
                val finding = NucleiOutputParser.parseFinding(trimmed)
                if (finding != null) {
                    findings.add(finding)
                    ScanStateHolder.setFindingCount(findings.size)
                    ScanStateHolder.setLastFinding(finding.templateName.ifBlank { finding.templateId })
                    ScanStateHolder.appendLine(
                        if (rawJsonOutput) trimmed else NucleiOutputParser.formatTerminalLine(finding),
                        finding.severity
                    )
                    onFinding(finding)
                } else {
                    ScanStateHolder.appendLine(line, "info")
                }
                return
            } else {
                // Jangan buang baris JSON yang gagal diparsing: catat dan tampilkan contohnya.
                stdoutStats.failed.incrementAndGet()
                stdoutStats.firstFailedExample.compareAndSet(null, trimmed.take(300))
                ScanStateHolder.appendLine(
                    "[WARN] Baris JSON gagal diparsing (total ${stdoutStats.failed.get()}): ${trimmed.take(300)}",
                    "info"
                )
                return
            }
        }

        if (isRequestError) {
            if (verboseOutput || firstErrorLogged.compareAndSet(false, true)) {
                ScanStateHolder.appendLine(line, "error", isError = true)
            }
            return
        }

        if (!verboseOutput && !isImportantLog(trimmed)) {
            return
        }

        val severity = NucleiOutputParser.severityOf(line)
        ScanStateHolder.appendLine(line, severity, isError = severity == "error")
    }

    private fun isImportantLog(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.startsWith("[INF]") || trimmed.startsWith("[WRN]") ||
            trimmed.startsWith("[FTL]") || trimmed.startsWith("[ERR]")
        ) return true
        val lower = trimmed.lowercase()
        return lower.contains("templates loaded") ||
            lower.contains("executing") ||
            lower.contains("targets loaded") ||
            lower.contains("scan completed") ||
            lower.contains("http connections") ||
            lower.contains("no templates provided")
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.scan_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.scan_channel_description)
                setShowBadge(false)
            }
            notificationManager?.createNotificationChannel(channel)
        }
    }

    private fun contentIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun stopIntent(): PendingIntent {
        val intent = Intent(this, ScanService::class.java).setAction(ACTION_STOP)
        return PendingIntent.getService(
            this,
            1,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildNotification(text: String, ongoing: Boolean): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_nuclei)
            .setContentTitle("NucDroid Scan")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(contentIntent())
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .apply {
                if (ongoing) {
                    addAction(0, "STOP", stopIntent())
                }
            }
            .build()
    }

    private fun startForegroundNotification(text: String) {
        val notification = buildNotification(text, ongoing = true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(text: String, ongoing: Boolean) {
        notificationManager?.notify(NOTIFICATION_ID, buildNotification(text, ongoing))
    }

    private fun finishNotification(text: String) {
        val notification = buildNotification(text, ongoing = false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        notificationManager?.notify(NOTIFICATION_ID, notification)
    }

    companion object {
        private const val CHANNEL_ID = "nucdroid_scan"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.nucdroid.app.action.START_SCAN"
        const val ACTION_STOP = "com.nucdroid.app.action.STOP_SCAN"
        const val EXTRA_COMMAND = "extra_command"
        const val EXTRA_PROMPT = "extra_prompt"
        const val EXTRA_MODE = "extra_mode"
        const val EXTRA_PRESET = "extra_preset"
        const val EXTRA_DAST_CRAWL = "extra_dast_crawl"
        const val MODE_SCAN = "scan"
        const val MODE_TEST = "test"
        const val WARNING_REQUEST_ERRORS =
            "0 temuan, tapi ada error request. Cek terminal / coba Tes Koneksi."

        fun start(
            context: Context,
            command: String,
            prompt: String,
            presetId: String? = null,
            dastAutoCrawl: Boolean = true
        ) {
            val intent = Intent(context, ScanService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_COMMAND, command)
                putExtra(EXTRA_PROMPT, prompt)
                putExtra(EXTRA_MODE, MODE_SCAN)
                putExtra(EXTRA_DAST_CRAWL, dastAutoCrawl)
                if (!presetId.isNullOrBlank()) putExtra(EXTRA_PRESET, presetId)
            }
            startService(context, intent)
        }

        fun startTest(context: Context) {
            val intent = Intent(context, ScanService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_MODE, MODE_TEST)
            }
            startService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, ScanService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }

        private fun startService(context: Context, intent: Intent) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
