package com.nucdroid.app.ai

import com.nucdroid.app.data.NucleiSettings

object CommandValidator {

    private val REQUIRED_FLAGS = listOf("-jsonl", "-silent", "-nc", "-duc")
    private val FORBIDDEN_FLAGS = setOf("-update-templates", "-ut", "-version", "-h", "-help", "-o", "-output")
    private val FORBIDDEN_PATTERNS = listOf(";", "&&", "||", "|", "`", "$(", "$", ">", "<", "&", "\n", "\r", "\u0000")

    fun tokenize(input: String): List<String> {
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var quote: Char? = null
        var escaped = false

        for (ch in input) {
            when {
                escaped -> {
                    current.append(ch)
                    escaped = false
                }
                ch == '\\' -> {
                    escaped = true
                }
                quote != null -> {
                    if (ch == quote) quote = null else current.append(ch)
                }
                ch == '"' || ch == '\'' -> {
                    quote = ch
                }
                ch.isWhitespace() -> {
                    if (current.isNotEmpty()) {
                        tokens.add(current.toString())
                        current.clear()
                    }
                }
                else -> current.append(ch)
            }
        }
        if (escaped) current.append('\\')
        if (quote != null) throw IllegalArgumentException("Tanda kutip pada perintah tidak ditutup.")
        if (current.isNotEmpty()) tokens.add(current.toString())
        return tokens
    }

    fun validate(raw: String): PreparedCommand {
        val input = raw.trim()
        if (input.isEmpty()) return PreparedCommand(false, error = "Perintah masih kosong.")

        val forbidden = FORBIDDEN_PATTERNS.firstOrNull { input.contains(it) }
        if (forbidden != null) {
            val shown = when (forbidden) {
                "\n" -> "baris baru"
                "\r" -> "carriage return"
                else -> "'$forbidden'"
            }
            return PreparedCommand(false, error = "Perintah ditolak: mengandung operator atau karakter terlarang ($shown).")
        }

        val tokens = try {
            tokenize(input)
        } catch (e: Exception) {
            return PreparedCommand(false, error = e.message ?: "Perintah tidak dapat dibaca.")
        }

        if (tokens.isEmpty() || tokens.first() != "nuclei") {
            return PreparedCommand(false, error = "Perintah harus diawali dengan 'nuclei'.")
        }

        val forbiddenFlag = tokens.firstOrNull { token ->
            // -H adalah flag header HTTP; -h adalah help. Pemeriksaan harus case-sensitive untuk H.
            token != "-H" && token.lowercase() in FORBIDDEN_FLAGS
        }
        if (forbiddenFlag != null) {
            return PreparedCommand(false, error = "Flag $forbiddenFlag tidak diizinkan pada mode scan.")
        }

        val hasTarget = tokens.any { it == "-u" || it == "-target" || it == "-l" || it == "-list" }
        if (!hasTarget) {
            return PreparedCommand(false, error = "Target belum ada. Sertakan -u https://contoh.com.")
        }

        val missing = REQUIRED_FLAGS.filter { it !in tokens }
        val command = if (missing.isEmpty()) input else "$input ${missing.joinToString(" ")}"
        return PreparedCommand(
            valid = true,
            command = command,
            target = extractTarget(command)
        )
    }

    fun applyDefaults(command: String, settings: NucleiSettings): String {
        val tokens = runCatching { tokenize(command) }.getOrElse { return command }
        val suffix = mutableListOf<String>()

        if ("-rl" !in tokens && "-rate-limit" !in tokens) {
            suffix.add("-rl")
            suffix.add(settings.rateLimit.toString())
        }
        if ("-c" !in tokens && "-concurrency" !in tokens) {
            suffix.add("-c")
            suffix.add(settings.concurrency.toString())
        }
        if ("-timeout" !in tokens) {
            suffix.add("-timeout")
            suffix.add(settings.timeout.toString())
        }
        if ("-retries" !in tokens) {
            suffix.add("-retries")
            suffix.add(settings.retries.toString())
        }
        if (("-proxy" !in tokens && "-p" !in tokens && tokens.none { it.startsWith("-proxy=") }) && settings.proxy.isNotBlank()) {
            suffix.add("-proxy")
            suffix.add(quoteArg(settings.proxy.trim()))
        }

        settings.headers.lines()
            .map { it.trim() }
            .filter { it.contains(":") }
            .forEach { header ->
                val name = header.substringBefore(":").trim()
                val value = header.substringAfter(":").trim()
                if (name.isNotEmpty() && value.isNotEmpty()) {
                    suffix.add("-H")
                    suffix.add(quoteArg("$name: $value"))
                }
            }

        if (suffix.isEmpty()) return command
        return command + " " + suffix.joinToString(" ")
    }

    fun prepare(raw: String, settings: NucleiSettings): PreparedCommand {
        val validated = validate(raw)
        if (!validated.valid) return validated
        val withDefaults = applyDefaults(validated.command, settings)
        val revalidated = validate(withDefaults)
        return if (revalidated.valid) revalidated else validated
    }

    fun prepareManual(targetRaw: String, flagsRaw: String, settings: NucleiSettings): PreparedCommand {
        val flags = flagsRaw.trim()
        val target = normalizeTarget(targetRaw)
        val base = if (flags.startsWith("nuclei ") || flags == "nuclei") {
            flags
        } else {
            if (target.isBlank()) {
                return PreparedCommand(false, error = "Masukkan target terlebih dahulu, misalnya https://example.com.")
            }
            "nuclei -u ${quoteArg(target)}${if (flags.isBlank()) "" else " $flags"}"
        }

        val validated = validate(base)
        if (!validated.valid) return validated
        val withDefaults = applyDefaults(validated.command, settings)
        return validate(withDefaults)
    }

    fun extractTarget(command: String): String {
        val tokens = runCatching { tokenize(command) }.getOrElse { return "-" }
        val index = tokens.indexOfFirst { it == "-u" || it == "-target" }
        if (index >= 0 && index + 1 < tokens.size) {
            val value = tokens[index + 1]
            if (!value.startsWith("-")) return value
        }
        return "-"
    }

    fun normalizeTarget(raw: String): String {
        val value = raw.trim()
        if (value.isEmpty()) return ""
        return if (value.contains("://")) value else "https://$value"
    }

    fun quoteArg(value: String): String {
        if (value.isNotEmpty() && value.all { it.isLetterOrDigit() || it in "._-:/?=@,+%" }) return value
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }
}
