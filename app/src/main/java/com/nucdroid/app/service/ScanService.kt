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
import com.nucdroid.app.nuclei.LocalDnsProxy
import com.nucdroid.app.nuclei.NucleiOutputParser
import com.nucdroid.app.nuclei.NucleiPaths
import com.nucdroid.app.nuclei.NucleiTestCommand
import com.nucdroid.app.nuclei.RequestErrorDetector
import com.nucdroid.app.nuclei.ScanPhase
import com.nucdroid.app.nuclei.ScanStateHolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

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
                    startForegroundNotification(
                        if (mode == MODE_TEST) "Menjalankan Tes Koneksi..." else "Memulai pemindaian..."
                    )
                    scanJob = serviceScope.launch {
                        if (mode == MODE_TEST) executeTest() else executeScan(command, prompt)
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

    private suspend fun executeScan(command: String, prompt: String) {
        val startedAt = System.currentTimeMillis()
        fun elapsed(): Long = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
        fun logWaktu(stage: String) {
            val line = "[WAKTU] $stage: ${elapsed()}ms"
            ScanStateHolder.appendLine(line, "info")
            android.util.Log.i("NucDroidTiming", line)
        }
        var dnsProxy: LocalDnsProxy? = null
        try {
            ScanStateHolder.start(command, prompt, isTest = false)
            ScanStateHolder.appendLine("[WAKTU] Mulai: 0ms", "info")
            android.util.Log.i("NucDroidTiming", "[WAKTU] Mulai: 0ms")
            ScanStateHolder.appendLine("[INFO] NucDroid memulai pemindaian...", "info")
            ScanStateHolder.appendLine("$ $command", "info")
            updateNotification("Memulai pemindaian...", ongoing = true)

            val manager = app.container.nucleiManager
            val settings = app.container.settingsStore.settings.value
            val useLocalDns = settings.nuclei.useLocalDns
            val templatesPath = manager.templatesDir.absolutePath
            ScanStateHolder.appendLine("[INFO] HOME: ${NucleiPaths.homeDir(this).absolutePath}", "info")
            ScanStateHolder.appendLine("[INFO] Template dir: $templatesPath", "info")

            withContext(Dispatchers.IO) { NucleiPaths.migrateLegacy(this@ScanService) }

            // Tentukan path template final lebih awal (preset memakai subfolder sempit).
            var preferredPaths = manager.resolveTemplatePaths(CommandValidator.normalize(command))
            var executionCommand = CommandValidator.ensureTemplatePaths(
                CommandValidator.ensureTemplatePath(CommandValidator.normalize(command), templatesPath),
                preferredPaths
            )
            ScanStateHolder.appendLine("[INFO] Path template: ${preferredPaths.joinToString(", ")}", "info")
            logWaktu("Path template ditemukan")

            // Jumlah template dari cache: tidak ada walk rekursif 14.955 file setiap scan.
            var templateCount = withContext(Dispatchers.IO) { manager.cachedTemplateCount() }
            ScanStateHolder.appendLine("[INFO] Template (cache): $templateCount", "info")
            logWaktu("Jumlah template dihitung")

            if (templateCount == 0) {
                ScanStateHolder.appendLine("[INFO] Mengunduh template Nuclei...", "info")
                updateNotification("Mengunduh template Nuclei...", ongoing = true)
                val updateExit = withContext(Dispatchers.IO) {
                    manager.updateTemplates({ line ->
                        if (line.isNotBlank()) {
                            val severity = NucleiOutputParser.severityOf(line)
                            ScanStateHolder.appendLine(line, severity, isError = severity == "error")
                        }
                    }, useLocalDns)
                }
                templateCount = withContext(Dispatchers.IO) { manager.refreshTemplateCount() }
                ScanStateHolder.appendLine("[INFO] Template (cache): $templateCount", "info")
                if (templateCount == 0) {
                    val message = "Template Nuclei belum tersedia. Unduhan template gagal (exit $updateExit). " +
                        "Periksa koneksi internet lalu tekan Download / Update Template di tab Templates."
                    ScanStateHolder.appendLine("[ERROR] $message", "error", isError = true)
                    logWaktu("Total aplikasi")
                    ScanStateHolder.finish(
                        phase = ScanPhase.FAILED,
                        scanId = null,
                        findingCount = 0,
                        exitCode = updateExit,
                        error = message
                    )
                    finishNotification("Gagal: template belum tersedia")
                    return
                }
                ScanStateHolder.appendLine("[INFO] Template siap. Melanjutkan pemindaian...", "info")
                updateNotification("Menjalankan pemindaian Nuclei...", ongoing = true)
                // Folder template baru tersedia: hitung ulang path sempit tanpa walk rekursif.
                preferredPaths = manager.resolveTemplatePaths(CommandValidator.normalize(command))
                executionCommand = CommandValidator.ensureTemplatePaths(
                    CommandValidator.ensureTemplatePath(CommandValidator.normalize(command), templatesPath),
                    preferredPaths
                )
                ScanStateHolder.appendLine("[INFO] Path template: ${preferredPaths.joinToString(", ")}", "info")
            }

            val hasProxyFlag = runCatching {
                CommandValidator.tokenize(executionCommand).any {
                    it == "-proxy" || it == "-p" || it.startsWith("-proxy=")
                }
            }.getOrDefault(false)

            if (useLocalDns && !hasProxyFlag) {
                val proxy = LocalDnsProxy()
                val proxyPort = proxy.start()
                if (proxyPort != null) {
                    dnsProxy = proxy
                    executionCommand = "$executionCommand -proxy http://127.0.0.1:$proxyPort"
                    ScanStateHolder.setProxyActive(true)
                    ScanStateHolder.appendLine(
                        "[INFO] Resolver DNS lokal AKTIF di 127.0.0.1:$proxyPort untuk koneksi HTTP/HTTPS.",
                        "info"
                    )
                } else {
                    proxy.close()
                    ScanStateHolder.setProxyActive(false)
                    ScanStateHolder.appendLine(
                        "[WARN] Resolver DNS lokal gagal dimulai. Scan memakai DNS sistem.",
                        "info"
                    )
                }
            } else if (hasProxyFlag) {
                ScanStateHolder.setProxyActive(true)
                ScanStateHolder.appendLine("[INFO] Proxy eksplisit pada perintah dipakai.", "info")
            } else {
                ScanStateHolder.setProxyActive(false)
                ScanStateHolder.appendLine(
                    "[INFO] Resolver DNS lokal NONAKTIF. Scan memakai DNS sistem.",
                    "info"
                )
            }

            // Pertahankan path template sempit yang sudah ditentukan di atas.
            executionCommand = CommandValidator.ensureTemplatePaths(executionCommand, preferredPaths)
            ScanStateHolder.setCommand(executionCommand)
            ScanStateHolder.appendLine("[INFO] Target final: ${CommandValidator.extractTarget(executionCommand)}", "info")
            ScanStateHolder.appendLine("[INFO] Perintah: $executionCommand", "info")

            val findings = Collections.synchronizedList(mutableListOf<ParsedFinding>())
            val jsonCount = AtomicInteger(0)
            val requestErrors = AtomicInteger(0)
            val nucleiDurationMs = AtomicLong(0L)
            val firstJsonLogged = AtomicBoolean(false)
            var lastNotifiedCount = 0

            val outcome = withContext(Dispatchers.IO) {
                app.container.nucleiRunner.run(
                    command = executionCommand,
                    onProcessStarted = { logWaktu("Proses Nuclei dimulai") },
                    onProcessExit = { logWaktu("Proses Nuclei exit") },
                    onLine = { line, isStderr ->
                        handleLine(
                            line = line,
                            isStderr = isStderr,
                            findings = findings,
                            jsonCount = jsonCount,
                            requestErrors = requestErrors,
                            rawJsonOutput = false,
                            nucleiDurationMs = nucleiDurationMs,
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
            ScanStateHolder.appendLine("[INFO] Exit code: ${outcome.exitCode}", "info")
            ScanStateHolder.appendLine("[INFO] JSON diterima: $acceptedJson", "info")
            if (outcome.lastStderr != null && outcome.exitCode != 0) {
                ScanStateHolder.appendLine("[STDERR] ${outcome.lastStderr}", "error", isError = true)
            }

            val stopped = outcome.stopped
            val failedByExit = !stopped && outcome.exitCode != 0
            val phase = when {
                stopped -> ScanPhase.CANCELLED
                failedByExit -> ScanPhase.FAILED
                else -> ScanPhase.COMPLETED
            }
            val warning = if (!stopped && !failedByExit && findings.isEmpty() && requestErrorCount > 0) {
                WARNING_REQUEST_ERRORS
            } else {
                null
            }
            val dbStatus = when {
                stopped -> "CANCELLED"
                failedByExit -> "FAILED"
                warning != null -> "WARNING"
                else -> "COMPLETED"
            }
            val target = CommandValidator.extractTarget(executionCommand)

            val saveResult = withContext(Dispatchers.IO) {
                runCatching {
                    app.container.repository.saveScan(
                        target = target,
                        prompt = prompt,
                        command = executionCommand,
                        createdAt = startedAt,
                        findingCount = findings.size,
                        status = dbStatus,
                        findings = findings.toList()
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
                failedByExit -> outcome.error ?: "Nuclei keluar dengan kode ${outcome.exitCode}."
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

            logWaktu("Total aplikasi")
            ScanStateHolder.finish(
                phase = phase,
                scanId = scanId,
                findingCount = findings.size,
                exitCode = outcome.exitCode,
                error = error,
                warning = warning,
                jsonCount = acceptedJson,
                lastStderr = outcome.lastStderr,
                hasRequestErrors = requestErrorCount > 0,
                requestErrorCount = requestErrorCount,
                nucleiDurationMs = nucleiDurationMs.get().takeIf { it > 0L }
            )

            val notificationText = when {
                stopped -> "Dibatalkan: ${findings.size} temuan"
                failedByExit -> "Gagal: ${(error ?: "exit ${outcome.exitCode}").take(80)}"
                warning != null -> "Selesai: 0 temuan, ada error request"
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
            ScanStateHolder.appendLine("[WAKTU] Mulai: 0ms", "info")
            android.util.Log.i("NucDroidTiming", "[WAKTU] Mulai: 0ms")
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
            val template = withContext(Dispatchers.IO) {
                NucleiPaths.migrateLegacy(this@ScanService)
                manager.findTechDetectTemplate()
            }
            logWaktu("Path template ditemukan")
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

            val templateCount = withContext(Dispatchers.IO) { manager.cachedTemplateCount() }
            ScanStateHolder.appendLine("[INFO] Template (cache): $templateCount", "info")
            logWaktu("Jumlah template dihitung")

            val display = NucleiTestCommand.display(template)
            ScanStateHolder.setCommand(display)
            ScanStateHolder.appendLine("[INFO] Template: ${template.absolutePath}", "info")
            ScanStateHolder.appendLine("[INFO] Perintah: $display", "info")

            val findings = Collections.synchronizedList(mutableListOf<ParsedFinding>())
            val jsonCount = AtomicInteger(0)
            val requestErrors = AtomicInteger(0)
            val nucleiDurationMs = AtomicLong(0L)
            val firstJsonLogged = AtomicBoolean(false)

            val outcome = withContext(Dispatchers.IO) {
                app.container.nucleiRunner.runTest(
                    template = template,
                    onProcessStarted = { logWaktu("Proses Nuclei dimulai") },
                    onProcessExit = { logWaktu("Proses Nuclei exit") },
                    onLine = { line, isStderr ->
                        handleLine(
                            line = line,
                            isStderr = isStderr,
                            findings = findings,
                            jsonCount = jsonCount,
                            requestErrors = requestErrors,
                            rawJsonOutput = true,
                            nucleiDurationMs = nucleiDurationMs,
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
            ScanStateHolder.appendLine("[INFO] Exit code: ${outcome.exitCode}", "info")
            ScanStateHolder.appendLine("[INFO] JSON diterima: $acceptedJson", "info")

            val success = !outcome.stopped && outcome.exitCode == 0 && acceptedJson >= 1
            val stderrDetail = outcome.lastStderr?.takeIf { it.isNotBlank() }
            val detail = when {
                success -> null
                outcome.stopped -> "Tes koneksi dibatalkan."
                outcome.exitCode != 0 -> outcome.error
                    ?: stderrDetail
                    ?: "Nuclei keluar dengan kode ${outcome.exitCode}."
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
                        findings = findings.toList()
                    )
                }
            }
            val scanId = saveResult.getOrNull()
            logWaktu("Hasil tersimpan ke Room")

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
                    exitCode = outcome.exitCode,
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
                    exitCode = outcome.exitCode,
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
        nucleiDurationMs: AtomicLong,
        onFirstJson: () -> Unit,
        onFinding: (ParsedFinding) -> Unit
    ) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return

        if (trimmed.contains("Scan completed in", ignoreCase = true)) {
            NucleiOutputParser.parseNucleiDurationMs(trimmed)?.let { nucleiDurationMs.set(it) }
        }

        if (isStderr) {
            val isErr = trimmed.startsWith("[FTL]") ||
                trimmed.startsWith("[ERR]") ||
                trimmed.contains("[FTL]") ||
                trimmed.contains("[ERR]")
            ScanStateHolder.appendLine("[STDERR] $line", if (isErr) "error" else null, isError = isErr)
            if (RequestErrorDetector.contains(trimmed)) {
                requestErrors.incrementAndGet()
            }
            return
        }

        if (trimmed.startsWith("{")) {
            val obj = NucleiOutputParser.parseJsonObject(trimmed)
            if (obj != null) {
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
            }
        }

        val severity = NucleiOutputParser.severityOf(line)
        ScanStateHolder.appendLine(line, severity, isError = severity == "error")
        if (RequestErrorDetector.contains(line)) {
            requestErrors.incrementAndGet()
        }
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
        const val MODE_SCAN = "scan"
        const val MODE_TEST = "test"
        const val WARNING_REQUEST_ERRORS =
            "0 temuan, tapi ada error request. Cek terminal / coba Tes Koneksi."

        fun start(context: Context, command: String, prompt: String) {
            val intent = Intent(context, ScanService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_COMMAND, command)
                putExtra(EXTRA_PROMPT, prompt)
                putExtra(EXTRA_MODE, MODE_SCAN)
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
