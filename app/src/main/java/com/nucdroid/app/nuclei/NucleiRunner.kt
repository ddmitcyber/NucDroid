package com.nucdroid.app.nuclei

import com.nucdroid.app.ai.CommandValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class NucleiRunner(
    private val manager: NucleiManager
) {
    @Volatile
    private var currentProcess: Process? = null
    private val stopRequested = AtomicBoolean(false)

    /** Scan normal: selalu memakai -t folder template aplikasi. */
    suspend fun run(
        command: String,
        onProcessStarted: () -> Unit = {},
        onProcessExit: () -> Unit = {},
        onFirstLog: () -> Unit = {},
        onTemplatesLoaded: () -> Unit = {},
        onLine: (String, Boolean) -> Unit
    ): RunOutcome {
        val tokens = try {
            CommandValidator.tokenize(command)
        } catch (e: Exception) {
            return RunOutcome(-1, false, "Perintah tidak valid: ${e.message}")
        }
        if (tokens.isEmpty() || tokens.first() != "nuclei") {
            return RunOutcome(-1, false, "Perintah harus diawali nuclei.")
        }

        val templatesPath = manager.templatesDir.absolutePath
        if (manager.cachedTemplateCount() == 0) {
            return RunOutcome(
                -1,
                false,
                "Template Nuclei belum tersedia di $templatesPath. Buka tab Templates lalu tekan Download / Update Template."
            )
        }

        val finalTokens = CommandValidator.ensureTemplatePathArgs(tokens, templatesPath)
        return execute(
            finalTokens,
            onLine,
            onProcessStarted,
            onProcessExit,
            onFirstLog,
            onTemplatesLoaded
        )
    }

    /** Tes koneksi: argumen sudah final (memakai file tech-detect.yaml spesifik). */
    suspend fun runTest(
        template: File,
        onProcessStarted: () -> Unit = {},
        onProcessExit: () -> Unit = {},
        onFirstLog: () -> Unit = {},
        onTemplatesLoaded: () -> Unit = {},
        onLine: (String, Boolean) -> Unit
    ): RunOutcome {
        if (!template.isFile) {
            return RunOutcome(-1, false, "Template tech-detect.yaml tidak ditemukan")
        }
        return execute(
            NucleiTestCommand.buildTokens(template),
            onLine,
            onProcessStarted,
            onProcessExit,
            onFirstLog,
            onTemplatesLoaded
        )
    }

    private suspend fun execute(
        tokens: List<String>,
        onLine: (String, Boolean) -> Unit,
        onProcessStarted: () -> Unit,
        onProcessExit: () -> Unit,
        onFirstLog: () -> Unit = {},
        onTemplatesLoaded: () -> Unit = {}
    ): RunOutcome = withContext(Dispatchers.IO) {
        stopRequested.set(false)

        val binary = manager.resolveBinary()
            ?: return@withContext RunOutcome(-1, false, "Binary nuclei tidak ditemukan di perangkat.")

        val args = listOf(binary.absolutePath) + tokens.drop(1)
        val process = try {
            // stdout dan stderr dibaca terpisah, jadi redirectErrorStream harus OFF.
            manager.processBuilder(args).start()
        } catch (e: Exception) {
            return@withContext RunOutcome(-1, false, "Gagal menjalankan nuclei: ${e.message ?: e.javaClass.simpleName}")
        }

        currentProcess = process
        if (stopRequested.get()) process.destroy()
        onProcessStarted()

        val noTemplatesError = AtomicBoolean(false)
        val lastStderr = AtomicReference<String?>(null)
        val lastErrorStderr = AtomicReference<String?>(null)
        val readError = AtomicReference<String?>(null)
        val firstLogSeen = AtomicBoolean(false)
        val templatesLoadedSeen = AtomicBoolean(false)

        fun observeLine(line: String) {
            if (line.isBlank()) return
            if (firstLogSeen.compareAndSet(false, true)) {
                runCatching { onFirstLog() }
            }
            val lower = line.lowercase()
            if (lower.contains("templates loaded") || lower.contains("executing")) {
                if (templatesLoadedSeen.compareAndSet(false, true)) {
                    runCatching { onTemplatesLoaded() }
                }
            }
        }

        coroutineScope {
            // Dua coroutine terpisah: stdout dan stderr dibaca benar-benar paralel.
            val stdoutJob = launch {
                try {
                    process.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                        while (true) {
                            val line = reader.readLine() ?: break
                            observeLine(line)
                            runCatching { onLine(line, false) }
                        }
                    }
                } catch (e: Exception) {
                    if (!stopRequested.get()) {
                        readError.set(e.message ?: e.javaClass.simpleName)
                    }
                }
            }

            val stderrJob = launch {
                try {
                    process.errorStream.bufferedReader(Charsets.UTF_8).use { reader ->
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isNotBlank()) {
                                lastStderr.set(line.trim())
                                val upper = line.uppercase()
                                if (upper.contains("[FTL]") || upper.contains("[ERR]") || upper.contains("[ERROR]")) {
                                    lastErrorStderr.set(line.trim())
                                }
                            }
                            if (line.contains("no templates provided for scan", ignoreCase = true)) {
                                noTemplatesError.set(true)
                            }
                            observeLine(line)
                            runCatching { onLine(line, true) }
                        }
                    }
                } catch (e: Exception) {
                    if (!stopRequested.get() && readError.get() == null) {
                        readError.set(e.message ?: e.javaClass.simpleName)
                    }
                }
            }

            val exit = try {
                process.waitFor()
            } catch (e: InterruptedException) {
                process.destroyForcibly()
                Thread.currentThread().interrupt()
                -1
            } finally {
                currentProcess = null
            }
            onProcessExit()

            // Proses sudah exit; pembaca akan selesai saat EOF. Tidak ada timeout/delay tambahan.
            stdoutJob.join()
            stderrJob.join()

            val stopped = stopRequested.get()
            val stderrTail = (lastErrorStderr.get() ?: lastStderr.get())?.takeIf { it.isNotBlank() }
            val error = when {
                stopped -> null
                noTemplatesError.get() -> NO_MATCHING_TEMPLATES_MESSAGE
                readError.get() != null -> readError.get()
                exit != 0 -> stderrTail?.let { "Nuclei keluar dengan kode $exit: ${it.take(400)}" }
                    ?: "Nuclei keluar dengan kode $exit."
                else -> null
            }
            RunOutcome(exit, stopped, error, stderrTail)
        }
    }

    fun stop() {
        stopRequested.set(true)
        val process = currentProcess ?: return
        try {
            process.destroy()
        } catch (_: Exception) {
        }
        Thread {
            try {
                if (!process.waitFor(1200, TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly()
                }
            } catch (_: Exception) {
                runCatching { process.destroyForcibly() }
            }
        }.apply { isDaemon = true }.start()
    }

    companion object {
        const val NO_MATCHING_TEMPLATES_MESSAGE =
            "Template ada, tapi tidak ada yang cocok dengan filter tags/severity yang dipilih. Coba longgarkan filter."
    }
}
