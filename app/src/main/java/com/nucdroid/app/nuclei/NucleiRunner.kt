package com.nucdroid.app.nuclei

import com.nucdroid.app.ai.CommandValidator
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class NucleiRunner(
    private val manager: NucleiManager
) {
    @Volatile
    private var currentProcess: Process? = null
    private val stopRequested = AtomicBoolean(false)

    fun run(command: String, onLine: (String) -> Unit): RunOutcome {
        stopRequested.set(false)

        val tokens = try {
            CommandValidator.tokenize(command)
        } catch (e: Exception) {
            return RunOutcome(-1, false, "Perintah tidak valid: ${e.message}")
        }
        if (tokens.isEmpty() || tokens.first() != "nuclei") {
            return RunOutcome(-1, false, "Perintah harus diawali nuclei.")
        }

        val templatesPath = manager.templatesDir.absolutePath
        if (manager.countTemplates() == 0) {
            return RunOutcome(
                -1,
                false,
                "Template Nuclei belum tersedia di $templatesPath. Buka tab Templates lalu tekan Download / Update Template."
            )
        }

        val binary = manager.resolveBinary()
            ?: return RunOutcome(-1, false, "Binary nuclei tidak ditemukan di perangkat.")

        // Pengaman terakhir: apa pun isi perintah, args selalu memakai -t absolut.
        val finalTokens = CommandValidator.ensureTemplatePathArgs(tokens, templatesPath)
        val args = listOf(binary.absolutePath) + finalTokens.drop(1)

        val process = try {
            val builder = manager.processBuilder(args)
            builder.redirectErrorStream(true)
            builder.start()
        } catch (e: Exception) {
            return RunOutcome(-1, false, "Gagal menjalankan nuclei: ${e.message ?: e.javaClass.simpleName}")
        }

        currentProcess = process
        if (stopRequested.get()) process.destroy()

        var readError: String? = null
        var noTemplatesError = false
        try {
            process.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.contains("no templates provided for scan", ignoreCase = true)) {
                        noTemplatesError = true
                    }
                    runCatching { onLine(line) }
                }
            }
        } catch (e: Exception) {
            if (!stopRequested.get()) {
                readError = e.message ?: e.javaClass.simpleName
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

        val stopped = stopRequested.get()
        val error = when {
            stopped -> null
            readError != null -> readError
            noTemplatesError -> NO_MATCHING_TEMPLATES_MESSAGE
            exit != 0 -> "Nuclei keluar dengan kode $exit."
            else -> null
        }
        return RunOutcome(exit, stopped, error)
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
                if (!process.waitFor(1500, TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly()
                }
            } catch (_: Exception) {
            }
        }.start()
    }

    companion object {
        const val NO_MATCHING_TEMPLATES_MESSAGE =
            "Template ada, tapi tidak ada yang cocok dengan filter tags/severity yang dipilih. Coba longgarkan filter."
    }
}
