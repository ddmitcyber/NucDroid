package com.nucdroid.app.ai

import com.nucdroid.app.data.NucleiSettings

object CommandValidator {

    // -v sengaja tidak ditambahkan otomatis: hanya untuk Tes Koneksi / mode debug.
    private val REQUIRED_FLAGS = listOf("-jsonl", "-nc", "-duc", "-ni", "-no-stdin")
    private val STRIP_FLAGS = setOf("-silent", "-stats", "-sj", "-stats-json", "-hps", "-http-stats")
    private val STRIP_FLAG_WITH_VALUE = setOf("-si", "-stats-interval")
    private val TEMPLATE_FLAGS = setOf("-t", "-template", "-templates")
    private val FORBIDDEN_FLAGS = setOf("-update-templates", "-ut", "-version", "-h", "-help", "-o", "-output")
    private val FORBIDDEN_PATTERNS = listOf(";", "&&", "||", "|", "`", "$(", "$", ">", "<", "&", "\n", "\r", "\u0000")

    const val DEFAULT_SEVERITY = "info,low,medium,high,critical"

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

        val normalized = normalizeTargetTokens(normalizeTokens(tokens))
        val command = joinTokens(normalized)
        return PreparedCommand(
            valid = true,
            command = command,
            target = extractTarget(command)
        )
    }

    /** Membuang -silent, memastikan -jsonl -nc -duc -ni, dan menormalkan target tanpa skema. */
    fun normalize(command: String): String {
        val tokens = runCatching { tokenize(command) }.getOrNull() ?: return command
        if (tokens.isEmpty() || tokens.first() != "nuclei") return command
        return joinTokens(normalizeTargetTokens(normalizeTokens(tokens)))
    }

    private fun normalizeTokens(tokens: List<String>): List<String> {
        val output = mutableListOf<String>()
        var index = 0
        while (index < tokens.size) {
            val lower = tokens[index].lowercase()
            when {
                lower in STRIP_FLAGS -> index += 1
                lower in STRIP_FLAG_WITH_VALUE -> {
                    index += if (index + 1 < tokens.size && !tokens[index + 1].startsWith("-")) 2 else 1
                }
                else -> {
                    output.add(tokens[index])
                    index += 1
                }
            }
        }
        REQUIRED_FLAGS.forEach { flag ->
            if (flag !in output) output.add(flag)
        }
        return output
    }

    /**
     * Pengaman terakhir sebelum ProcessBuilder.start(): pastikan -jsonl, -nc,
     * -duc, -ni, -no-stdin selalu ada dan flag -stats (yang menahan proses) dibuang.
     * -no-stdin wajib: tanpa itu Nuclei mendeteksi stdin pipe terbuka sebagai input
     * dan menunggu InputReadTimeout 3 menit (180 detik) sebelum scan dimulai.
     */
    fun ensureRequiredFlags(command: String): String {
        val tokens = runCatching { tokenize(command) }.getOrNull() ?: return command
        if (tokens.isEmpty() || tokens.first() != "nuclei") return command
        return joinTokens(normalizeTokens(tokens))
    }

    /** Membuang satu flag (tanpa nilai) dari perintah, mis. -insecure yang tidak didukung binary. */
    fun removeFlag(command: String, flag: String): String {
        val tokens = runCatching { tokenize(command) }.getOrNull() ?: return command
        if (tokens.isEmpty() || tokens.first() != "nuclei") return command
        return joinTokens(tokens.filterNot { it.equals(flag, ignoreCase = true) })
    }

    fun ensureRequiredFlagArgs(tokens: List<String>): List<String> {
        if (tokens.isEmpty() || tokens.first() != "nuclei") return tokens
        return normalizeTokens(tokens)
    }

    private fun normalizeTargetTokens(tokens: List<String>): List<String> {
        val output = mutableListOf<String>()
        var index = 0
        while (index < tokens.size) {
            val token = tokens[index]
            if ((token == "-u" || token == "-target") && index + 1 < tokens.size) {
                output.add(token)
                output.add(normalizeTarget(tokens[index + 1]))
                index += 2
            } else {
                output.add(token)
                index += 1
            }
        }
        return output
    }

    private fun joinTokens(tokens: List<String>): String =
        tokens.joinToString(" ") { quoteArg(it) }

    fun applyDefaults(command: String, settings: NucleiSettings): String {
        val tokens = runCatching { tokenize(command) }.getOrElse { return command }
        val suffix = mutableListOf<String>()

        if ("-severity" !in tokens && "-s" !in tokens) {
            suffix.add("-severity")
            suffix.add(DEFAULT_SEVERITY)
        }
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

    fun prepare(raw: String, settings: NucleiSettings, templatesPath: String): PreparedCommand {
        val validated = validate(raw)
        if (!validated.valid) return validated
        val withDefaults = applyDefaults(validated.command, settings)
        val withTemplate = ensureTemplatePath(withDefaults, templatesPath)
        val revalidated = validate(withTemplate)
        return if (revalidated.valid) revalidated else validate(ensureTemplatePath(validated.command, templatesPath))
    }

    fun prepareManual(
        targetRaw: String,
        flagsRaw: String,
        settings: NucleiSettings,
        templatesPath: String
    ): PreparedCommand {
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
        return validate(ensureTemplatePath(withDefaults, templatesPath))
    }

    /**
     * Memastikan perintah selalu memakai -t dengan path template absolut milik
     * aplikasi. Flag -t/-template/-templates yang sudah ada (misalnya dari AI
     * atau hasil edit manual) dibuang lalu diganti path absolut.
     */
    fun ensureTemplatePath(command: String, templatesPath: String): String {
        if (templatesPath.isBlank()) return command
        val tokens = runCatching { tokenize(command) }.getOrNull() ?: return command
        if (tokens.isEmpty() || tokens.first() != "nuclei") return command
        return rebuildWithTemplate(tokens, templatesPath)
    }

    /** Mengganti target -u/-target dengan daftar URL -l (dipakai crawler DAST). */
    fun replaceTargetWithList(command: String, listPath: String): String {
        if (listPath.isBlank()) return command
        val tokens = runCatching { tokenize(command) }.getOrNull() ?: return command
        if (tokens.isEmpty() || tokens.first() != "nuclei") return command
        val output = mutableListOf<String>()
        var index = 0
        while (index < tokens.size) {
            val token = tokens[index]
            val lower = token.lowercase()
            when {
                (lower == "-u" || lower == "-target") && index + 1 < tokens.size -> index += 2
                lower == "-l" || lower == "-list" -> {
                    index += if (index + 1 < tokens.size && !tokens[index + 1].startsWith("-")) 2 else 1
                }
                else -> {
                    output.add(token)
                    index += 1
                }
            }
        }
        output.add("-l")
        output.add(listPath)
        return output.joinToString(" ") { quoteArg(it) }
    }

    /** Versi list untuk ProcessBuilder, dipakai NucleiRunner sebagai pengaman terakhir. */
    fun ensureTemplatePathArgs(tokens: List<String>, templatesPath: String): List<String> {
        if (templatesPath.isBlank()) return tokens
        if (tokens.isEmpty() || tokens.first() != "nuclei") return tokens
        // Jika command sudah membawa -t yang valid di bawah folder template aplikasi
        // (mis. subfolder sempit hasil preset), pertahankan agar tidak dilebarkan ke root.
        val existing = extractTemplatePaths(tokens)
        val root = templatesPath.trimEnd('/')
        if (existing.isNotEmpty() && existing.all { it == root || it.startsWith("$root/") }) {
            return tokens
        }
        return tokenize(rebuildWithTemplate(tokens, listOf(templatesPath)))
    }

    /** Memastikan command memakai -t untuk satu atau beberapa path template absolut. */
    fun ensureTemplatePaths(command: String, templatePaths: List<String>): String {
        val paths = templatePaths.filter { it.isNotBlank() }
        if (paths.isEmpty()) return command
        val tokens = runCatching { tokenize(command) }.getOrNull() ?: return command
        if (tokens.isEmpty() || tokens.first() != "nuclei") return command
        return rebuildWithTemplate(tokens, paths)
    }

    private fun extractTemplatePaths(tokens: List<String>): List<String> {
        val paths = mutableListOf<String>()
        var index = 1
        while (index < tokens.size) {
            val lower = tokens[index].lowercase()
            when {
                lower in TEMPLATE_FLAGS -> {
                    if (index + 1 < tokens.size && !tokens[index + 1].startsWith("-")) {
                        paths.add(tokens[index + 1])
                        index += 2
                    } else {
                        index += 1
                    }
                }
                lower.startsWith("-t=") ||
                    lower.startsWith("-template=") ||
                    lower.startsWith("-templates=") -> {
                    paths.add(tokens[index].substringAfter('='))
                    index += 1
                }
                else -> index += 1
            }
        }
        return paths
    }

    private fun rebuildWithTemplate(tokens: List<String>, templatePaths: List<String>): String {
        val output = mutableListOf("nuclei")
        templatePaths.forEach { path ->
            output.add("-t")
            output.add(quoteArg(path))
        }
        var index = 1
        while (index < tokens.size) {
            val token = tokens[index]
            val lower = token.lowercase()
            when {
                lower in TEMPLATE_FLAGS -> {
                    // Buang flag beserta nilainya bila ada.
                    index += if (index + 1 < tokens.size && !tokens[index + 1].startsWith("-")) 2 else 1
                }
                lower.startsWith("-t=") ||
                    lower.startsWith("-template=") ||
                    lower.startsWith("-templates=") -> {
                    index += 1
                }
                else -> {
                    output.add(quoteArg(token))
                    index += 1
                }
            }
        }
        return output.joinToString(" ")
    }

    private fun rebuildWithTemplate(tokens: List<String>, templatesPath: String): String =
        rebuildWithTemplate(tokens, listOf(templatesPath))

    fun extractTarget(command: String): String {
        val tokens = runCatching { tokenize(command) }.getOrElse { return "-" }
        val index = tokens.indexOfFirst { it == "-u" || it == "-target" }
        if (index >= 0 && index + 1 < tokens.size) {
            val value = tokens[index + 1]
            if (!value.startsWith("-")) return normalizeTarget(value)
        }
        return "-"
    }

    /** Target tanpa skema memakai http:// (bukan https://). */
    fun normalizeTarget(raw: String): String {
        val value = raw.trim()
        if (value.isEmpty()) return ""
        return if (value.contains("://")) value else "http://$value"
    }

    fun quoteArg(value: String): String {
        if (value.isNotEmpty() && value.all { it.isLetterOrDigit() || it in "._-:/?=@,+%" }) return value
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }
}
