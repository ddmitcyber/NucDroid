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
                    ScanStateHolder.appendLine("[STOP] Menghentikan pemindaian...", "info")
                    updateNotification("Menghentikan pemindaian...", ongoing = true)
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
                    startForegroundNotification("Memulai pemindaian...")
                    scanJob = serviceScope.launch {
                        executeScan(command, prompt)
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
        var dnsProxy: LocalDnsProxy? = null
        try {
            ScanStateHolder.start(command, prompt)
            ScanStateHolder.appendLine("[INFO] NucDroid memulai pemindaian...", "info")
            ScanStateHolder.appendLine("$ $command", "info")
            updateNotification("Memulai pemindaian...", ongoing = true)

            val manager = app.container.nucleiManager
            val templatesPath = manager.templatesDir.absolutePath
            ScanStateHolder.appendLine("[INFO] HOME: ${NucleiPaths.homeDir(this).absolutePath}", "info")
            ScanStateHolder.appendLine("[INFO] Template dir: $templatesPath", "info")

            var templateCount = withContext(Dispatchers.IO) {
                NucleiPaths.migrateLegacy(this@ScanService)
                manager.countTemplates()
            }
            ScanStateHolder.appendLine("[INFO] Jumlah template ditemukan: $templateCount", "info")

            if (templateCount == 0) {
                ScanStateHolder.appendLine("[INFO] Mengunduh template Nuclei...", "info")
                updateNotification("Mengunduh template Nuclei...", ongoing = true)
                val updateExit = withContext(Dispatchers.IO) {
                    manager.updateTemplates { line ->
                        if (line.isNotBlank()) {
                            val severity = NucleiOutputParser.severityOf(line)
                            ScanStateHolder.appendLine(line, severity, isError = severity == "error")
                        }
                    }
                }
                templateCount = withContext(Dispatchers.IO) { manager.countTemplates() }
                ScanStateHolder.appendLine("[INFO] Jumlah template ditemukan: $templateCount", "info")
                if (templateCount == 0) {
                    val message = "Template Nuclei belum tersedia. Unduhan template gagal (exit $updateExit). " +
                        "Periksa koneksi internet lalu tekan Download / Update Template di tab Templates."
                    ScanStateHolder.appendLine("[ERROR] $message", "error", isError = true)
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
            }

            var executionCommand = CommandValidator.ensureTemplatePath(command, templatesPath)
            val hasProxyFlag = runCatching {
                CommandValidator.tokenize(executionCommand).any {
                    it == "-proxy" || it == "-p" || it.startsWith("-proxy=")
                }
            }.getOrDefault(false)
            if (!hasProxyFlag) {
                val proxy = LocalDnsProxy()
                val proxyPort = proxy.start()
                if (proxyPort != null) {
                    dnsProxy = proxy
                    executionCommand = "$executionCommand -proxy http://127.0.0.1:$proxyPort"
                    ScanStateHolder.appendLine(
                        "[INFO] Resolver DNS lokal aktif di 127.0.0.1:$proxyPort untuk koneksi HTTP/HTTPS.",
                        null
                    )
                } else {
                    proxy.close()
                }
            }
            executionCommand = CommandValidator.ensureTemplatePath(executionCommand, templatesPath)
            ScanStateHolder.setCommand(executionCommand)
            ScanStateHolder.appendLine("[INFO] Perintah: $executionCommand", "info")

            val findings = mutableListOf<ParsedFinding>()
            var lastNotifiedCount = 0

            val outcome = withContext(Dispatchers.IO) {
                app.container.nucleiRunner.run(executionCommand) { line ->
                    val finding = NucleiOutputParser.parseFinding(line)
                    if (finding != null) {
                        findings.add(finding)
                        ScanStateHolder.setFindingCount(findings.size)
                        ScanStateHolder.appendLine(
                            NucleiOutputParser.formatTerminalLine(finding),
                            finding.severity
                        )
                        if (findings.size - lastNotifiedCount >= 3) {
                            lastNotifiedCount = findings.size
                            updateNotification("${findings.size} temuan sementara...", ongoing = true)
                        }
                    } else {
                        val severity = NucleiOutputParser.severityOf(line)
                        ScanStateHolder.appendLine(
                            line,
                            severity,
                            isError = severity == "error"
                        )
                    }
                }
            }

            val finalStatus = when {
                outcome.stopped -> "STOPPED"
                outcome.error == null && outcome.exitCode == 0 -> "COMPLETED"
                else -> "FAILED"
            }
            val phase = when (finalStatus) {
                "STOPPED" -> ScanPhase.STOPPED
                "COMPLETED" -> ScanPhase.COMPLETED
                else -> ScanPhase.FAILED
            }
            val target = CommandValidator.extractTarget(command)

            val saveResult = withContext(Dispatchers.IO) {
                runCatching {
                    app.container.repository.saveScan(
                        target = target,
                        prompt = prompt,
                        command = command,
                        createdAt = startedAt,
                        findingCount = findings.size,
                        status = finalStatus,
                        findings = findings
                    )
                }
            }
            val scanId = saveResult.getOrNull()
            val saveError = saveResult.exceptionOrNull()?.let {
                "Gagal menyimpan riwayat: ${it.message ?: it.javaClass.simpleName}"
            }
            val error = outcome.error ?: saveError

            when {
                outcome.stopped -> {
                    ScanStateHolder.appendLine(
                        "[STOP] Pemindaian dihentikan. ${findings.size} temuan tersimpan.",
                        "info"
                    )
                }
                error == null -> {
                    ScanStateHolder.appendLine(
                        "[SELESAI] Pemindaian selesai. ${findings.size} temuan disimpan.",
                        "info"
                    )
                }
                else -> {
                    ScanStateHolder.appendLine("[ERROR] $error", "error", isError = true)
                }
            }

            ScanStateHolder.finish(
                phase = phase,
                scanId = scanId,
                findingCount = findings.size,
                exitCode = outcome.exitCode,
                error = error
            )

            val notificationText = when {
                outcome.stopped -> "Dihentikan: ${findings.size} temuan"
                error == null -> "Selesai: ${findings.size} temuan ditemukan"
                else -> "Gagal: ${error.take(80)}"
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

        fun start(context: Context, command: String, prompt: String) {
            val intent = Intent(context, ScanService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_COMMAND, command)
                putExtra(EXTRA_PROMPT, prompt)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, ScanService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
