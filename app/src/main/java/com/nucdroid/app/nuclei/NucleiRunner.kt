package com.nucdroid.app.nuclei

import android.content.Context
import com.nucdroid.app.ai.CommandValidator
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class NucleiRunner(
    context: Context,
    private val manager: NucleiManager
) {
    private val appContext = context.applicationContext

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

        val binary = manager.resolveBinary()
            ?: return RunOutcome(-1, false, "Binary nuclei tidak ditemukan di perangkat.")
        val caBundle = manager.ensureCaBundle()

        val args = listOf(binary.absolutePath) + tokens.drop(1)
        val process = try {
            val builder = ProcessBuilder(args)
            builder.directory(appContext.filesDir)
            val env = builder.environment()
            env["HOME"] = appContext.filesDir.absolutePath
            env["TMPDIR"] = appContext.cacheDir.absolutePath
            env["XDG_CONFIG_HOME"] = File(appContext.filesDir, ".config").apply { mkdirs() }.absolutePath
            env["XDG_CACHE_HOME"] = appContext.cacheDir.absolutePath
            env["TERM"] = "dumb"
            if (caBundle != null) {
                env["SSL_CERT_FILE"] = caBundle.absolutePath
            }
            builder.redirectErrorStream(true)
            builder.start()
        } catch (e: Exception) {
            return RunOutcome(-1, false, "Gagal menjalankan nuclei: ${e.message ?: e.javaClass.simpleName}")
        }

        currentProcess = process
        if (stopRequested.get()) process.destroy()

        var readError: String? = null
        try {
            process.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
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
}
