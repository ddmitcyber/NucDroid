package com.nucdroid.app.nuclei

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Menyimpan state scan yang dipakai bersama antara foreground service dan UI.
 *
 * Baris terminal dikumpulkan lalu di-flush maksimal setiap 80ms supaya mode -v
 * (yang menghasilkan ribuan baris log) tidak memicu recomposition per baris.
 */
object ScanStateHolder {

    private const val MAX_TERMINAL_LINES = 2000
    private const val FLUSH_INTERVAL_MS = 80L

    private val lineIds = AtomicLong(1L)
    private val lock = Any()
    private val _state = MutableStateFlow(ScanState())
    val state: StateFlow<ScanState> = _state.asStateFlow()

    private val pending = ArrayDeque<TerminalLine>()
    private val scheduler: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "nucdroid-terminal-flush").apply { isDaemon = true }
        }
    private var lastFlushAt = 0L
    private var flushScheduled = false

    @Synchronized
    fun start(command: String, prompt: String, isTest: Boolean = false, presetId: String? = null) {
        synchronized(lock) {
            pending.clear()
            lastFlushAt = 0L
            flushScheduled = false
            _state.value = ScanState(
                phase = ScanPhase.RUNNING,
                running = true,
                isTest = isTest,
                command = command,
                prompt = prompt,
                presetId = presetId,
                terminalLines = emptyList(),
                lineCount = 0,
                startedAt = System.currentTimeMillis()
            )
        }
    }

    fun appendLine(text: String, severity: String? = null, isError: Boolean = false) {
        val line = TerminalLine(
            id = lineIds.getAndIncrement(),
            text = text,
            severity = severity,
            isError = isError
        )
        synchronized(lock) {
            pending.addLast(line)
            val now = System.currentTimeMillis()
            if (now - lastFlushAt >= FLUSH_INTERVAL_MS) {
                flushLocked()
            } else if (!flushScheduled) {
                flushScheduled = true
                scheduler.schedule(
                    {
                        synchronized(lock) { flushLocked() }
                    },
                    FLUSH_INTERVAL_MS,
                    TimeUnit.MILLISECONDS
                )
            }
        }
    }

    private fun flushLocked() {
        flushScheduled = false
        if (pending.isEmpty()) return
        val old = _state.value
        val incoming = pending.size
        val merged = ArrayList<TerminalLine>(old.terminalLines.size + incoming)
        merged.addAll(old.terminalLines)
        while (pending.isNotEmpty()) {
            merged.add(pending.removeFirst())
        }
        val capped = if (merged.size > MAX_TERMINAL_LINES) {
            // Buang baris log berulang (non-penting) lebih dulu supaya [INFO],
            // [WAKTU], baris JSON temuan, dan ringkasan tidak ikut terbuang.
            val overflow = merged.size - MAX_TERMINAL_LINES
            var toDrop = overflow
            val kept = ArrayList<TerminalLine>(MAX_TERMINAL_LINES)
            for (line in merged) {
                if (toDrop > 0 && !isImportantLine(line.text)) {
                    toDrop--
                    continue
                }
                kept.add(line)
            }
            if (kept.size > MAX_TERMINAL_LINES) {
                kept.subList(kept.size - MAX_TERMINAL_LINES, kept.size).toList()
            } else {
                kept
            }
        } else {
            merged
        }
        _state.value = old.copy(
            terminalLines = capped,
            lineCount = old.lineCount + incoming
        )
        lastFlushAt = System.currentTimeMillis()
    }

    private fun isImportantLine(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.startsWith("{")) return true
        if (text.contains("[WAKTU]")) return true
        val upper = trimmed.uppercase()
        if (upper.startsWith("[INFO]") || upper.startsWith("[INF]") ||
            upper.startsWith("[WARN]") || upper.startsWith("[WRN]") ||
            upper.startsWith("[ERROR]") || upper.startsWith("[ERR]") ||
            upper.startsWith("[STDERR]") || upper.startsWith("[FTL]") ||
            upper.startsWith("[SELESAI]") || upper.startsWith("[STOP]") ||
            upper.startsWith("[DAST]") || upper.startsWith("[DAST-CRAWL]")
        ) return true
        val lower = trimmed.lowercase()
        return lower.contains("templates loaded") ||
            lower.contains("executing") ||
            lower.contains("scan completed") ||
            lower.contains("no templates provided") ||
            lower.contains("http connections")
    }

    @Synchronized
    fun setCommand(command: String) {
        synchronized(lock) {
            flushLocked()
            _state.value = _state.value.copy(command = command)
        }
    }

    @Synchronized
    fun setFindingCount(count: Int) {
        synchronized(lock) {
            flushLocked()
            _state.value = _state.value.copy(findingCount = count)
        }
    }

    @Synchronized
    fun setLastFinding(templateName: String) {
        synchronized(lock) {
            flushLocked()
            _state.value = _state.value.copy(
                lastFindingName = templateName,
                lastFindingAt = System.currentTimeMillis()
            )
        }
    }

    @Synchronized
    fun setJsonCount(count: Int) {
        synchronized(lock) {
            _state.value = _state.value.copy(jsonCount = count)
        }
    }

    @Synchronized
    fun setProxyActive(active: Boolean) {
        synchronized(lock) {
            _state.value = _state.value.copy(proxyActive = active)
        }
    }

    @Synchronized
    fun setLastStderr(line: String) {
        synchronized(lock) {
            _state.value = _state.value.copy(lastStderr = line)
        }
    }

    @Synchronized
    fun noteRequestError() {
        synchronized(lock) {
            val old = _state.value
            _state.value = old.copy(
                hasRequestErrors = true,
                requestErrorCount = old.requestErrorCount + 1
            )
        }
    }

    @Synchronized
    fun finish(
        phase: ScanPhase,
        scanId: Long?,
        findingCount: Int,
        exitCode: Int?,
        error: String?,
        warning: String? = null,
        jsonCount: Int? = null,
        lastStderr: String? = null,
        testSucceeded: Boolean? = null,
        hasRequestErrors: Boolean = false,
        requestErrorCount: Int = 0,
        nucleiDurationMs: Long? = null,
        executedTemplates: Int? = null,
        httpConnections: Int? = null
    ) {
        synchronized(lock) {
            flushLocked()
            val old = _state.value
            _state.value = old.copy(
                phase = phase,
                running = false,
                scanId = scanId,
                findingCount = findingCount,
                exitCode = exitCode,
                error = error,
                warning = warning,
                jsonCount = jsonCount ?: old.jsonCount,
                lastStderr = lastStderr ?: old.lastStderr,
                testSucceeded = testSucceeded,
                hasRequestErrors = hasRequestErrors,
                requestErrorCount = requestErrorCount,
                nucleiDurationMs = nucleiDurationMs ?: old.nucleiDurationMs,
                executedTemplates = executedTemplates ?: old.executedTemplates,
                httpConnections = httpConnections ?: old.httpConnections,
                finishedAt = System.currentTimeMillis()
            )
        }
    }

    @Synchronized
    fun fail(message: String) {
        synchronized(lock) {
            val line = TerminalLine(
                id = lineIds.getAndIncrement(),
                text = "[ERROR] $message",
                severity = "error",
                isError = true
            )
            pending.addLast(line)
            flushLocked()
            val old = _state.value
            _state.value = old.copy(
                phase = ScanPhase.FAILED,
                running = false,
                error = message,
                finishedAt = System.currentTimeMillis()
            )
        }
    }
}
