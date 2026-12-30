package com.nucdroid.app

import com.nucdroid.app.ai.AiClient
import com.nucdroid.app.ai.CommandValidator
import com.nucdroid.app.ai.FindingAnalysisPrompt
import com.nucdroid.app.ai.NucleiKnowledge
import com.nucdroid.app.ai.PromptCommandParser
import com.nucdroid.app.data.AiSettings
import com.nucdroid.app.data.local.FindingAnalysisEntity
import com.nucdroid.app.data.local.FindingEntity
import com.nucdroid.app.data.local.ScanEntity
import com.nucdroid.app.report.ReportData
import com.nucdroid.app.report.ReportExporter
import com.nucdroid.app.report.ReportFormat
import com.nucdroid.app.report.ReportGenerator
import com.nucdroid.app.data.NucleiSettings
import com.nucdroid.app.ui.components.MarkdownBlock
import com.nucdroid.app.ui.components.SimpleMarkdown
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import com.nucdroid.app.nuclei.DastCrawler
import com.nucdroid.app.nuclei.DastHttpFetcher
import com.nucdroid.app.nuclei.DastHttpResponse
import com.nucdroid.app.nuclei.LocalDnsProxy
import com.nucdroid.app.nuclei.NucleiOutputParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

class CoreLogicTest {

    private val settings = NucleiSettings()
    private val templatesPath = "/data/user/0/com.nucdroid.app/files/home/nuclei-templates"

    @Test
    fun validatorRejectsShellOperatorsAndOtherCommands() {
        val badCommands = listOf(
            "nuclei -u https://example.com; rm -rf /",
            "nuclei -u https://example.com && id",
            "nuclei -u https://example.com | cat",
            "nuclei -u https://example.com `id`",
            "nuclei -u https://example.com \$(id)",
            "curl https://example.com",
            "rm -rf /",
            "nuclei -u https://example.com -o hasil.txt"
        )
        badCommands.forEach { command ->
            val result = CommandValidator.validate(command)
            assertFalse("Seharusnya ditolak: $command", result.valid)
        }
    }

    @Test
    fun validatorAddsRequiredFlagsAndDefaults() {
        val result = CommandValidator.prepare(
            "nuclei -u https://example.com -tags xss,sqli",
            settings,
            templatesPath
        )
        assertTrue(result.error ?: "", result.valid)
        assertTrue(result.command.contains("-jsonl"))
        assertFalse(result.command.contains(" -v "))
        assertFalse(result.command.contains("-silent"))
        assertTrue(result.command.contains("-nc"))
        assertTrue(result.command.contains("-duc"))
        assertTrue(result.command.contains("-ni"))
        assertTrue(result.command.contains("-severity info,low,medium,high,critical"))
        assertTrue(result.command.contains("-rl 50"))
        assertTrue(result.command.contains("-c 25"))
        assertTrue(result.command.contains("-timeout 10"))
        assertTrue(result.command, result.command.contains("-t $templatesPath"))
        assertEquals("https://example.com", result.target)
    }

    @Test
    fun validatorStripsSilentAndDefaultsTargetToHttp() {
        val result = CommandValidator.prepare(
            "nuclei -u example.com -tags xss -silent",
            settings,
            templatesPath
        )
        assertTrue(result.error ?: "", result.valid)
        assertFalse(result.command.contains("-silent"))
        assertFalse(result.command.contains(" -v "))
        assertTrue(result.command.contains("-ni"))
        assertTrue(result.command.contains("-u http://example.com"))
        assertEquals("http://example.com", result.target)
    }

    @Test
    fun testConnectionCommandIsExact() {
        val template = java.io.File("/tmp/templates/http/technologies/tech-detect.yaml")
        val tokens = com.nucdroid.app.nuclei.NucleiTestCommand.buildTokens(template)
        assertEquals(
            listOf(
                "nuclei", "-u", "https://example.com", "-t", template.absolutePath,
                "-jsonl", "-v", "-nc", "-duc", "-ni", "-no-stdin", "-timeout", "10", "-retries", "1"
            ),
            tokens
        )
        listOf("-silent", "-proxy", "-tags", "-severity").forEach { forbidden ->
            assertFalse("Tidak boleh ada $forbidden", tokens.contains(forbidden))
        }
    }

    @Test
    fun requestErrorDetectorMatchesRealNucleiWarnings() {
        assertTrue(
            com.nucdroid.app.nuclei.RequestErrorDetector.contains(
                "[WRN] [CVE-2022-34049] Could not execute request for http://x: cause=\"no address found for host\""
            )
        )
        assertTrue(
            com.nucdroid.app.nuclei.RequestErrorDetector.contains(
                "Get \"http://x\": dial tcp: connect: connection refused"
            )
        )
        assertFalse(
            com.nucdroid.app.nuclei.RequestErrorDetector.contains(
                "[INF] Templates loaded for current scan: 100"
            )
        )
    }

    @Test
    fun validatorAlwaysReplacesTemplateFlagWithAbsolutePath() {
        val result = CommandValidator.prepare(
            "nuclei -u https://example.com -t http/cves -tags cve",
            settings,
            templatesPath
        )
        assertTrue(result.error ?: "", result.valid)
        assertTrue(result.command, result.command.startsWith("nuclei -t $templatesPath -u https://example.com"))
        assertFalse(result.command.contains("-t http/cves"))
        assertEquals(1, CommandValidator.tokenize(result.command).count { it == "-t" })

        val args = CommandValidator.ensureTemplatePathArgs(
            CommandValidator.tokenize("nuclei -u https://example.com -jsonl"),
            templatesPath
        )
        assertEquals("nuclei", args.first())
        assertEquals("-t", args[1])
        assertEquals(templatesPath, args[2])
    }

    @Test
    fun validatorKeepsExplicitRateLimitAndAddsCustomHeaders() {
        val custom = NucleiSettings(
            rateLimit = 50,
            concurrency = 25,
            timeout = 10,
            retries = 1,
            proxy = "http://127.0.0.1:8080",
            headers = "User-Agent: NucDroid\nX-Scope: authorized"
        )
        val result = CommandValidator.prepare(
            "nuclei -u https://example.com -rl 10 -c 10 -tags cve",
            custom,
            templatesPath
        )
        assertTrue(result.error ?: "", result.valid)
        assertTrue(result.command.contains("-rl 10"))
        assertFalse(result.command.contains("-rl 50"))
        assertTrue(result.command.contains("-c 10"))
        assertTrue(result.command, result.command.contains("-proxy http://127.0.0.1:8080"))
        assertTrue(result.command, result.command.contains("-H \"User-Agent: NucDroid\""))
        assertTrue(result.command, result.command.contains("-H \"X-Scope: authorized\""))
    }

    @Test
    fun manualModeBuildsCommandFromTargetAndFlags() {
        val result = CommandValidator.prepareManual(
            "example.com",
            "-tags xss -severity high,critical",
            settings,
            templatesPath
        )
        assertTrue(result.error ?: "", result.valid)
        assertTrue(result.command.startsWith("nuclei -t $templatesPath -u http://example.com -tags xss -severity high,critical"))
        assertTrue(result.command.contains("-jsonl"))
        assertEquals("http://example.com", result.target)
    }

    @Test
    fun parserAcceptsJsonAndFencedJson() {
        val raw = "{\"command\":\"nuclei -u https://example.com -tags xss -jsonl -v -nc -duc\",\"explanation\":\"Scan XSS\",\"risk\":\"medium\"}"
        val parsed = PromptCommandParser.parse(raw).getOrThrow()
        assertTrue(parsed.command.startsWith("nuclei "))
        assertEquals("Scan XSS", parsed.explanation)
        assertEquals("medium", parsed.risk)

        val fenced = "```json\n$raw\n```"
        assertEquals(parsed.command, PromptCommandParser.parse(fenced).getOrThrow().command)
    }

    @Test
    fun parserHandlesMissingTargetAndRejectsGarbage() {
        val emptyCommand = PromptCommandParser.parse(
            "{\"command\":\"\",\"explanation\":\"Target belum jelas\",\"risk\":\"low\"}"
        ).getOrThrow()
        assertEquals("", emptyCommand.command)
        assertTrue(PromptCommandParser.parse("maaf saya tidak bisa").isFailure)
    }

    @Test
    fun nucleiOutputParserExtractsFinding() {
        val line = """{"template-id":"xss-reflected","info":{"name":"Reflected XSS","severity":"high","description":"Pantulan input","reference":["https://docs.example.com/xss"]},"matched-at":"https://example.com/?q=1","extracted-results":["<script>alert(1)</script>"],"curl-command":"curl 'https://example.com/?q=1'","timestamp":"2026-12-30T10:00:00Z"}"""
        val finding = NucleiOutputParser.parseFinding(line)
        assertNotNull(finding)
        assertEquals("xss-reflected", finding!!.templateId)
        assertEquals("Reflected XSS", finding.templateName)
        assertEquals("high", finding.severity)
        assertEquals("https://example.com/?q=1", finding.matchedAt)
        assertTrue(finding.extracted.contains("script"))
        assertTrue(finding.reference.contains("docs.example.com"))
        assertTrue(NucleiOutputParser.formatTerminalLine(finding).contains("[HIGH]"))
        assertEquals("critical", NucleiOutputParser.severityOf("[CRITICAL] test"))
    }

    @Test
    fun parserExtractsNucleiScanDuration() {
        assertEquals(
            114L,
            NucleiOutputParser.parseNucleiDurationMs("[INF] Scan completed in 114.345307ms. 1 matches found.")
        )
        assertEquals(
            1500L,
            NucleiOutputParser.parseNucleiDurationMs("[INF] Scan completed in 1.5s. 0 matches found.")
        )
        assertEquals(
            0L,
            NucleiOutputParser.parseNucleiDurationMs("[INF] Scan completed in 500µs. 0 matches found.")
        )
        assertEquals(null, NucleiOutputParser.parseNucleiDurationMs("[INF] Templates loaded for current scan: 1"))
    }

    @Test
    fun parserReadsMinuteDurationFormats() {
        assertEquals(60_000L, NucleiOutputParser.parseNucleiDurationMs("[INF] Scan completed in 1m. 0 matches found."))
        assertEquals(90_000L, NucleiOutputParser.parseNucleiDurationMs("[INF] Scan completed in 1m30s. 0 matches found."))
        assertEquals(125_500L, NucleiOutputParser.parseNucleiDurationMs("[INF] Scan completed in 2m5.5s. 0 matches found."))
        assertEquals(10_100L, NucleiOutputParser.parseNucleiDurationMs("[INF] Scan completed in 10.1s. 0 matches found."))
        assertEquals(112L, NucleiOutputParser.parseNucleiDurationMs("[INF] Scan completed in 112ms. 0 matches found."))
    }

    @Test
    fun findingTimestampFormattedInDeviceTimezone() {
        val original = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Jakarta"))
            assertEquals(
                "30 Des 2026 • 13:17 WIB",
                com.nucdroid.app.ui.formatFindingTimestamp("2026-12-30T06:17:57.43465109Z")
            )
        } finally {
            java.util.TimeZone.setDefault(original)
        }
    }

    @Test
    fun findingsGroupedByTemplateAndMatchedAt() {
        val findings = listOf(
            findingEntity(1, "http-missing-security-headers", "HTTP Missing Security Headers", "info", "https://demo.testfire.net", "matcher: x-frame-options"),
            findingEntity(2, "http-missing-security-headers", "HTTP Missing Security Headers", "info", "https://demo.testfire.net", "matcher: content-security-policy"),
            findingEntity(3, "tech-detect", "Tech Detection", "info", "https://demo.testfire.net", ""),
            findingEntity(4, "xss", "XSS", "high", "https://demo.testfire.net/?q=1", "")
        )
        val groups = com.nucdroid.app.viewmodel.groupFindings(findings)
        assertEquals(3, groups.size)
        assertEquals("high", groups.first().severity)
        val headerGroup = groups.first { it.templateId == "http-missing-security-headers" }
        assertEquals(2, headerGroup.findings.size)
        assertEquals(listOf("x-frame-options", "content-security-policy"), headerGroup.matchers)
    }

    @Test
    fun quickPresetHasSevenSpecificTemplateFiles() {
        val preset = com.nucdroid.app.nuclei.TemplatePreset.QUICK
        assertEquals(7, preset.files.size)
        assertTrue(preset.files.contains("http/technologies/tech-detect.yaml"))
        assertTrue(preset.files.contains("http/misconfiguration/http-missing-security-headers.yaml"))
        assertTrue(preset.files.contains("http/exposures/configs/laravel-env.yaml"))
        assertTrue(preset.files.contains("http/exposures/configs/exposed-gitignore.yaml"))
        assertEquals("Cepat", preset.label)
        assertEquals("Kerentanan", com.nucdroid.app.nuclei.TemplatePreset.VULNERABILITIES.label)
        assertFalse(com.nucdroid.app.nuclei.TemplatePreset.VULNERABILITIES.flags.contains("info"))
    }

    @Test
    fun dastPresetUsesDastFlagLowRateLimitAndWarning() {
        val preset = com.nucdroid.app.nuclei.TemplatePreset.DAST
        assertEquals("dast", preset.id)
        assertEquals("DAST / Fuzzing (SQLi, XSS)", preset.label)
        assertTrue(preset.flags.contains("-dast"))
        assertTrue(preset.flags.contains("-rl 30"))
        assertTrue(preset.flags.contains("-c 10"))
        assertTrue(preset.flags.contains("-retries 0"))
        assertTrue(preset.flags.contains("-severity low,medium,high,critical"))
        assertFalse(preset.flags.contains("info"))
        assertEquals(listOf("http/fuzzing"), preset.folders)
        assertTrue(preset.companionFolders.contains("dast"))
        assertTrue(preset.fallbackFolderNames.containsAll(listOf("fuzzing", "dast")))
        val note = preset.note.orEmpty()
        assertTrue(note.contains("payload"))
        assertTrue(note.contains("izin"))
        assertEquals(
            com.nucdroid.app.nuclei.TemplatePreset.WarningLevel.WARN,
            preset.warningLevel
        )
    }

    @Test
    fun parserExtractsExecutedTemplateCount() {
        assertEquals(
            53,
            NucleiOutputParser.parseExecutedTemplates(
                "[INF] Executing 53 signed templates from projectdiscovery/nuclei-templates"
            )
        )
        assertEquals(
            910,
            NucleiOutputParser.parseExecutedTemplates("[INF] Executing 910 templates")
        )
        assertEquals(
            7,
            NucleiOutputParser.parseExecutedTemplates("[INF] Templates loaded for current scan: 7")
        )
        assertEquals(
            null,
            NucleiOutputParser.parseExecutedTemplates("[INF] Scan completed in 1.1s. 0 matches found.")
        )
    }

    @Test
    fun zeroFindingsExplanationDependsOnPreset() {
        val vuln = com.nucdroid.app.ui.zeroFindingsExplanation("vuln")
        assertTrue(vuln.contains("bukan berarti target aman"))
        assertTrue(vuln.contains("Coba preset DAST"))
        val cve = com.nucdroid.app.ui.zeroFindingsExplanation("cve")
        assertTrue(cve.contains("Coba preset DAST"))
        val dast = com.nucdroid.app.ui.zeroFindingsExplanation("dast")
        assertTrue(dast.contains("bukan berarti target aman"))
        assertTrue(dast.contains("Burp"))
        assertFalse(dast.contains("Coba preset DAST"))
    }

    @Test
    fun dastPresetCommandKeepsDastFlagAndNarrowPaths() {
        val preset = com.nucdroid.app.nuclei.TemplatePreset.DAST
        val prepared = CommandValidator.prepareManual(
            "https://demo.testfire.net",
            preset.flags,
            settings,
            templatesPath
        )
        assertTrue(prepared.error ?: "", prepared.valid)
        val fuzzing = "$templatesPath/http/fuzzing"
        val dast = "$templatesPath/dast"
        val command = CommandValidator.ensureTemplatePaths(prepared.command, listOf(fuzzing, dast))
        val tokens = CommandValidator.tokenize(command)
        assertTrue(tokens.contains("-dast"))
        assertEquals(2, tokens.count { it == "-t" })
        assertTrue(tokens.contains(fuzzing))
        assertTrue(tokens.contains(dast))
        assertTrue(tokens.contains("-rl"))
        assertEquals("30", tokens[tokens.indexOf("-rl") + 1])
        assertEquals("10", tokens[tokens.indexOf("-c") + 1])
        assertTrue(tokens.contains("-jsonl"))
        assertTrue(tokens.contains("-nc"))
        assertTrue(tokens.contains("-duc"))
        assertTrue(tokens.contains("-ni"))
        assertTrue(tokens.contains("-no-stdin"))
        assertFalse(command.contains("-severity info"))
    }

    @Test
    fun quickPresetCommandUsesOnlySevenTemplateFiles() {
        val preset = com.nucdroid.app.nuclei.TemplatePreset.QUICK
        val prepared = CommandValidator.prepareManual(
            "https://demo.testfire.net",
            preset.flags,
            settings,
            templatesPath
        )
        assertTrue(prepared.error ?: "", prepared.valid)
        val files = preset.files.map { "$templatesPath/$it" }
        val command = CommandValidator.ensureTemplatePaths(prepared.command, files)
        val tokens = CommandValidator.tokenize(command)
        assertEquals(7, tokens.count { it == "-t" })
        assertTrue(tokens.containsAll(files))
        assertFalse(tokens.contains("$templatesPath/http/technologies"))
        assertFalse(command.contains("-tags"))
    }

    @Test
    fun templateResolverKeepsExplicitTemplateFilesNarrow() {
        val root = java.nio.file.Files.createTempDirectory("nucdroid-files-narrow").toFile()
        try {
            val dir = java.io.File(root, "http/technologies").apply { mkdirs() }
            val file = java.io.File(dir, "tech-detect.yaml").apply { writeText("id: tech") }
            val command = "nuclei -u http://example.com -t ${file.absolutePath} -jsonl -nc -duc -ni"
            val paths = com.nucdroid.app.nuclei.NucleiManager.resolveTemplatePaths(root, command)
            assertEquals(listOf(file.absolutePath), paths)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun fallbackFolderSearchFindsFuzzingOrDast() {
        val root = java.nio.file.Files.createTempDirectory("nucdroid-fallback").toFile()
        try {
            java.io.File(root, "http/technologies").mkdirs()
            assertEquals(
                null,
                com.nucdroid.app.nuclei.NucleiManager.findFallbackFolderIn(
                    root,
                    listOf("fuzzing", "dast")
                )
            )
            val dast = java.io.File(root, "dast/vulnerabilities/sqli").apply { mkdirs() }
            val found = com.nucdroid.app.nuclei.NucleiManager.findFallbackFolderIn(
                root,
                listOf("fuzzing", "dast")
            )
            assertNotNull(found)
            assertEquals("dast", found!!.name)
            assertTrue(dast.isDirectory)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun presetFileResolutionFindsExactAndSimilarNames() {
        val root = java.nio.file.Files.createTempDirectory("nucdroid-files").toFile()
        try {
            val dir = java.io.File(root, "http/technologies").apply { mkdirs() }
            java.io.File(dir, "tech-detect.yaml").writeText("id: tech")
            java.io.File(dir, "waf-detect.yml").writeText("id: waf")
            val fuzzyDir = java.io.File(root, "http/exposures/backups").apply { mkdirs() }
            java.io.File(fuzzyDir, "zip-backup-files.yaml").writeText("id: backup")
            val exact = com.nucdroid.app.nuclei.NucleiManager.resolveFileIn(root, "http/technologies/tech-detect.yaml")
            assertNotNull(exact)
            assertEquals("tech-detect.yaml", exact!!.name)
            val yml = com.nucdroid.app.nuclei.NucleiManager.resolveFileIn(root, "http/technologies/waf-detect.yaml")
            assertNotNull(yml)
            assertEquals("waf-detect.yml", yml!!.name)
            val fuzzy = com.nucdroid.app.nuclei.NucleiManager.resolveFileIn(root, "http/exposures/backups/backup-files.yaml")
            assertNotNull(fuzzy)
            assertEquals("zip-backup-files.yaml", fuzzy!!.name)
            assertEquals(null, com.nucdroid.app.nuclei.NucleiManager.resolveFileIn(root, "http/technologies/tidak-ada-sama-sekali.yaml"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun validatorSupportsNarrowTemplatePathsAndKeepsThemInRunner() {
        val httpTech = "$templatesPath/http/technologies"
        val httpMisconfig = "$templatesPath/http/misconfiguration"
        val command = CommandValidator.ensureTemplatePaths(
            "nuclei -u http://example.com -tags tech,misconfig -t $templatesPath",
            listOf(httpTech, httpMisconfig)
        )
        val tokens = CommandValidator.tokenize(command)
        assertEquals(listOf("nuclei", "-t", httpTech, "-t", httpMisconfig), tokens.take(5))
        val args = CommandValidator.ensureTemplatePathArgs(tokens, templatesPath)
        assertEquals(tokens, args)
    }

    @Test
    fun templateResolverNarrowsQuickPresetToTagDirectories() {
        val root = java.nio.file.Files.createTempDirectory("nucdroid-templates").toFile()
        try {
            listOf("http/technologies", "http/misconfiguration", "http/exposures", "http/cves").forEach { rel ->
                java.io.File(root, rel).mkdirs()
            }
            val quick = "nuclei -u http://testphp.vulnweb.com -tags tech,misconfig,exposure -severity info,low,medium,high,critical -rl 50 -c 25 -timeout 10 -jsonl -v -nc -duc"
            val paths = com.nucdroid.app.nuclei.NucleiManager.resolveTemplatePaths(root, quick)
            assertEquals(
                listOf(
                    java.io.File(root, "http/technologies").absolutePath,
                    java.io.File(root, "http/misconfiguration").absolutePath,
                    java.io.File(root, "http/exposures").absolutePath
                ),
                paths
            )
            val dns = com.nucdroid.app.nuclei.NucleiManager.resolveTemplatePaths(root, "nuclei -u example.com -tags dns")
            assertEquals(listOf(root.absolutePath), dns)
            val httpType = com.nucdroid.app.nuclei.NucleiManager.resolveTemplatePaths(root, "nuclei -u example.com -type http")
            assertEquals(listOf(java.io.File(root, "http").absolutePath), httpType)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun quickPresetUsesNarrowFoldersWithoutTagsAndRetriesZero() {
        val preset = com.nucdroid.app.nuclei.TemplatePreset.QUICK
        assertEquals(
            listOf("http/technologies", "http/misconfiguration", "http/exposures"),
            preset.folders
        )
        assertFalse(preset.flags.contains("-tags"))
        assertTrue(preset.flags.contains("-retries 0"))
        assertTrue(preset.flags.contains("-timeout 10"))
        assertTrue(preset.flags.contains("info,low,medium,high,critical"))
        assertTrue(com.nucdroid.app.nuclei.TemplatePreset.CVE.note?.contains("lama") == true)
    }

    @Test
    fun quickPresetCommandHasNoTagsAndKeepsNarrowTemplatePaths() {
        val preset = com.nucdroid.app.nuclei.TemplatePreset.QUICK
        val prepared = CommandValidator.prepareManual(
            "testphp.vulnweb.com",
            preset.flags,
            settings,
            templatesPath
        )
        assertTrue(prepared.error ?: "", prepared.valid)
        assertFalse(prepared.command.contains("-tags"))
        assertTrue(prepared.command.contains("-ni"))
        assertTrue(prepared.command.contains("-retries 0"))
        assertTrue(prepared.command.contains("-u http://testphp.vulnweb.com"))

        val root = java.nio.file.Files.createTempDirectory("nucdroid-templates").toFile()
        try {
            listOf("http/technologies", "http/misconfiguration", "http/exposures", "http/cves").forEach { rel ->
                java.io.File(root, rel).mkdirs()
            }
            val tech = java.io.File(root, "http/technologies").absolutePath
            val misconfig = java.io.File(root, "http/misconfiguration").absolutePath
            val command = "nuclei -u http://testphp.vulnweb.com -t $tech -t $misconfig -severity info,low,medium,high,critical -jsonl -nc -duc -ni"
            assertEquals(
                listOf(tech, misconfig),
                com.nucdroid.app.nuclei.NucleiManager.resolveTemplatePaths(root, command)
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun portTimeoutErrorGetsHumanExplanation() {
        assertTrue(
            com.nucdroid.app.nuclei.RequestErrorDetector.isPortTimeout(
                "dial tcp 1.2.3.4:80: i/o timeout (port closed or filtered)"
            )
        )
        assertFalse(
            com.nucdroid.app.nuclei.RequestErrorDetector.isPortTimeout(
                "dial tcp 1.2.3.4:80: connection refused"
            )
        )
        assertTrue(
            com.nucdroid.app.nuclei.RequestErrorDetector.PORT_TIMEOUT_MESSAGE
                .startsWith("Target tidak menjawab di port ini")
        )
    }

    @Test
    fun targetCheckerReportsReachableStatusAndRefusedConnection() {
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val thread = thread(isDaemon = true) {
            runCatching {
                server.accept().use { socket ->
                    readHeader(socket.getInputStream())
                    val body = "ok"
                    val response = "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: text/plain\r\n" +
                        "Content-Length: ${body.length}\r\n" +
                        "Connection: close\r\n\r\n" +
                        body
                    socket.getOutputStream().write(response.toByteArray())
                    socket.getOutputStream().flush()
                }
            }
        }
        try {
            val ok = com.nucdroid.app.nuclei.TargetChecker.check("http://127.0.0.1:${server.localPort}/")
            assertTrue(ok.summary, ok.reachable)
            assertEquals(200, ok.statusCode)
            assertTrue(ok.elapsedMs >= 0L)
        } finally {
            server.close()
            thread.join(1000)
        }

        val closedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val refused = com.nucdroid.app.nuclei.TargetChecker.check("http://127.0.0.1:$closedPort/")
        assertFalse(refused.summary, refused.reachable)
        assertNotNull(refused.errorType)
        assertTrue(refused.summary.isNotBlank())
    }

    @Test
    fun knowledgeContainsAllRequiredFlagsAndTemplateCategories() {
        val prompt = NucleiKnowledge.DEFAULT_SYSTEM_PROMPT
        val flags = listOf(
            "-u", "-l", "-t", "-tags", "-severity", "-type", "-etags", "-eid", "-id",
            "-c", "-bs", "-rl", "-timeout", "-retries", "-H", "-proxy", "-fr", "-jsonl",
            "-o", "-silent", "-v", "-nc", "-stats", "-duc", "-ni", "-as", "-passive", "-headless"
        )
        flags.forEach { flag -> assertTrue("Flag $flag hilang", prompt.contains(flag)) }
        listOf(
            "http/cves", "http/vulnerabilities", "http/exposures", "http/misconfiguration",
            "http/default-logins", "http/takeovers", "dns", "ssl", "network"
        ).forEach { category -> assertTrue("Kategori $category hilang", prompt.contains(category)) }
        assertTrue(prompt.contains("-rl 50"))
        assertTrue(prompt.contains("-rl 10"))
        assertTrue(prompt.contains("-rl 150"))
        assertTrue(prompt.contains("-jsonl -nc -duc -ni"))
        assertTrue(prompt.contains("http/technologies"))
        assertTrue(prompt.contains("tanpa -tags"))
    }

    @Test
    fun localProxyForwardsHttpAndConnect() {
        val httpServer = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val httpThread = thread(isDaemon = true) {
            runCatching {
                httpServer.accept().use { socket ->
                    readHeader(socket.getInputStream())
                    val body = "hello-from-proxy"
                    val response = "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: text/plain\r\n" +
                        "Content-Length: ${body.length}\r\n" +
                        "Connection: close\r\n\r\n" +
                        body
                    socket.getOutputStream().write(response.toByteArray())
                    socket.getOutputStream().flush()
                }
            }
        }

        val echoServer = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val echoThread = thread(isDaemon = true) {
            runCatching {
                echoServer.accept().use { socket ->
                    socket.getInputStream().copyTo(socket.getOutputStream())
                }
            }
        }

        val proxy = LocalDnsProxy()
        val proxyPort = proxy.start()
        assertNotNull(proxyPort)
        try {
            val httpPort = httpServer.localPort
            Socket("127.0.0.1", proxyPort!!).use { socket ->
                socket.soTimeout = 5000
                val request = "GET http://127.0.0.1:$httpPort/hello HTTP/1.1\r\n" +
                    "Host: 127.0.0.1:$httpPort\r\n\r\n"
                socket.getOutputStream().write(request.toByteArray())
                socket.getOutputStream().flush()
                val response = socket.getInputStream().readBytes().toString(Charsets.UTF_8)
                assertTrue(response, response.contains("hello-from-proxy"))
            }

            Socket("127.0.0.1", proxyPort).use { socket ->
                socket.soTimeout = 5000
                val target = "127.0.0.1:${echoServer.localPort}"
                val request = "CONNECT $target HTTP/1.1\r\nHost: $target\r\n\r\n"
                socket.getOutputStream().write(request.toByteArray())
                socket.getOutputStream().flush()
                val header = readHeader(socket.getInputStream())
                assertTrue(header, header.startsWith("HTTP/1.1 200"))
                socket.getOutputStream().write("ping".toByteArray())
                socket.getOutputStream().flush()
                val echoed = ByteArray(4)
                var read = 0
                while (read < 4) {
                    val n = socket.getInputStream().read(echoed, read, 4 - read)
                    if (n < 0) break
                    read += n
                }
                assertEquals("ping", String(echoed, 0, read))
            }
        } finally {
            proxy.close()
            httpServer.close()
            httpThread.join(1000)
            echoServer.close()
            echoThread.join(1000)
        }
    }


    @Test
    fun ensureRequiredFlagsStripsStatsAndKeepsJsonlDucNi() {
        val command = "nuclei -u http://example.com -stats -sj -si 5 -t /tmp/x -jsonl"
        val fixed = CommandValidator.ensureRequiredFlags(command)
        val tokens = CommandValidator.tokenize(fixed)
        assertFalse(tokens.contains("-stats"))
        assertFalse(tokens.contains("-sj"))
        assertFalse(tokens.contains("-si"))
        assertFalse(tokens.contains("5"))
        assertTrue(tokens.contains("-jsonl"))
        assertTrue(tokens.contains("-nc"))
        assertTrue(tokens.contains("-duc"))
        assertTrue(tokens.contains("-ni"))
        assertTrue(tokens.contains("-no-stdin"))
    }

    @Test
    fun parserHandlesLeadingWhitespaceAndTruncatedJson() {
        val spaced = "   {\"template-id\":\"tech-detect\",\"info\":{\"name\":\"Tech\",\"severity\":\"info\"},\"matched-at\":\"http://example.com\"}"
        val parsed = NucleiOutputParser.parseJsonObject(spaced)
        assertNotNull(parsed)
        assertEquals("tech-detect", parsed!!.optString("template-id"))
        assertNotNull(NucleiOutputParser.parseFinding(spaced))

        // JSON terpotong (kurung kurawal penutup hilang) tetap diselamatkan.
        val truncated = "{\"template-id\":\"xss\",\"info\":{\"name\":\"XSS\",\"severity\":\"high\"}"
        val repaired = NucleiOutputParser.parseJsonObject(truncated)
        assertNotNull(repaired)
        assertEquals("xss", repaired!!.optString("template-id"))
    }

    @Test
    fun dastCrawlerFindsFormAndLinksFiltersDangerousAndCountsPostForms() {
        val mainHtml = """
            <html><body>
            <form method="get" action="/search.jsp">
              <input type="text" name="query" />
              <input type="hidden" name="lang" value="en" />
              <input type="submit" name="go" />
            </form>
            <a href="/index.jsp?content=personal.htm">a</a>
            <a href="/index.jsp?content=other.htm">b</a>
            <a href="/logout.jsp?x=1">c</a>
            <a href="/delete?id=1">d</a>
            <a href="https://evil.example/x?q=1">e</a>
            <a href="/about.jsp">f</a>
            <form method="post" action="/login.jsp">
              <input name="user" /><input name="pass" type="password" />
            </form>
            </body></html>
        """.trimIndent()
        val aboutHtml = """<html><body><form method="get" action="/feedback.jsp"><input name="id" /></form></body></html>"""
        val fetcher = FakeDastFetcher(
            mapOf(
                "https://demo.testfire.net/" to DastHttpResponse(200, mainHtml, null),
                "https://demo.testfire.net/about.jsp" to DastHttpResponse(200, aboutHtml, null)
            )
        )
        val result = DastCrawler.discover("https://demo.testfire.net/", fetcher)
        assertFalse(result.usedFallback)
        assertTrue(result.urls.contains("https://demo.testfire.net/search.jsp?query=test&lang=en"))
        assertTrue(result.urls.contains("https://demo.testfire.net/feedback.jsp?id=test"))
        assertEquals(1, result.urls.count { it.contains("index.jsp?content=") })
        assertTrue(result.urls.none { it.contains("logout") || it.contains("delete") })
        assertTrue(result.urls.none { it.contains("evil.example") })
        assertEquals(1, result.skippedPostForms)
        assertEquals(2, result.requestsMade)
    }

    @Test
    fun dastCrawlerFallsBackToVerifiedGuesses() {
        val fetcher = FakeDastFetcher(
            mapOf(
                "https://example.com/" to DastHttpResponse(200, "<html><body>Halo</body></html>", null),
                "https://example.com/search.jsp?query=test" to DastHttpResponse(200, "<html>ok</html>", null)
            ),
            missingStatus = 404
        )
        val logs = mutableListOf<String>()
        val result = DastCrawler.discover("https://example.com/", fetcher) { logs.add(it) }
        assertTrue(result.usedFallback)
        assertEquals(listOf("https://example.com/search.jsp?query=test"), result.urls)
        assertTrue(logs.any { it == "[DAST] Tebakan /search?q=test -> 404, dibuang" })
        assertTrue(logs.any { it == "[DAST] Tebakan /search.jsp?query=test -> 200, dipakai" })
        assertTrue(logs.any { it.startsWith("[DAST-CRAWL] Total halaman dikunjungi: 1") })
        assertEquals(1 + DastCrawler.GUESS_PATHS.size, result.requestsMade)
    }

    @Test
    fun dastCrawlerAllGuesses404UsesFirstThreeWithWarning() {
        val fetcher = FakeDastFetcher(
            mapOf("https://example.com/" to DastHttpResponse(200, "<html><body>Halo</body></html>", null)),
            missingStatus = 404
        )
        val logs = mutableListOf<String>()
        val result = DastCrawler.discover("https://example.com/", fetcher) { logs.add(it) }
        assertTrue(result.usedFallback)
        assertEquals(3, result.urls.size)
        assertEquals("https://example.com/search?q=test", result.urls.first())
        assertTrue(logs.any { it.contains("Target mungkin tidak punya halaman berparameter yang umum") })
        assertTrue(logs.any { it.contains("Tebakan /search.jsp?query=test -> 404, dibuang") })
    }

    @Test
    fun dastCrawlerParsesRobustFormsAndLogsDiagnostics() {
        val html = """
            <HTML><BODY>
            <FORM ACTION=search.jsp>
              <INPUT NAME=query>
            </FORM>
            <form action='../search.jsp' method='GET'>
              <input type='hidden' name='lang' value='id'>
              <input type='search' name='q'>
            </form>
            <form method="post" action="/submit.jsp"><input name="x"></form>
            <form><input type="text" name="page"></form>
            <a href="/logout.jsp">out</a>
            <a href="/style.css">css</a>
            <iframe src="/frame.jsp"></iframe>
            <meta http-equiv="refresh" content="0; url=/promo.jsp?ref=1">
            </BODY></HTML>
        """.trimIndent()
        val logs = mutableListOf<String>()
        val fetcher = FakeDastFetcher(
            mapOf("https://demo.testfire.net/app/index.jsp" to DastHttpResponse(200, html, null)),
            missingStatus = 404
        )
        val result = DastCrawler.discover("https://demo.testfire.net/app/index.jsp", fetcher) { logs.add(it) }
        assertFalse(result.usedFallback)
        assertTrue(result.urls.contains("https://demo.testfire.net/app/search.jsp?query=test"))
        assertTrue(result.urls.contains("https://demo.testfire.net/search.jsp?lang=id&q=test"))
        assertTrue(result.urls.contains("https://demo.testfire.net/app/index.jsp?page=test"))
        assertTrue(result.urls.contains("https://demo.testfire.net/promo.jsp?ref=1"))
        assertEquals(1, result.skippedPostForms)
        assertTrue(logs.any {
            it.startsWith(
                "[DAST-CRAWL] GET https://demo.testfire.net/app/index.jsp -> status 200, " +
                    "final URL https://demo.testfire.net/app/index.jsp, ukuran HTML"
            )
        })
        assertTrue(logs.any { it.contains("link ditemukan") && it.contains("form ditemukan 4") })
        assertTrue(logs.any { it.startsWith("[DAST-CRAWL] Total halaman dikunjungi:") })
    }

    @Test
    fun dastCrawlerLogsFetchErrorsInsteadOfSilentFallback() {
        val logs = mutableListOf<String>()
        val fetcher = object : DastHttpFetcher {
            override fun fetch(url: String): DastHttpResponse =
                DastHttpResponse(0, "", null, error = "Connection refused")
        }
        val result = DastCrawler.discover("https://down.example/", fetcher) { logs.add(it) }
        assertTrue(result.usedFallback)
        assertTrue(logs.any { it.contains("GAGAL: Connection refused") })
        assertTrue(logs.any { it.startsWith("[DAST] Crawler tidak menemukan parameter") })
    }

    @Test
    fun dastCrawlerSkipsWhenTargetAlreadyHasQuery() {
        val fetcher = FakeDastFetcher(emptyMap())
        val target = "https://demo.testfire.net/search.jsp?query=test"
        val result = DastCrawler.discover(target, fetcher)
        assertTrue(result.crawlerSkipped)
        assertTrue(result.alreadyParameterized)
        assertEquals(listOf(target), result.urls)
        assertTrue(fetcher.requested.isEmpty())
    }

    @Test
    fun dastCrawlerVisitsAtMostTenChildrenAndTotalRequestsMax25() {
        val links = (1..30).joinToString("") { "<a href=\"/page$it.jsp\">p</a>" }
        val pages = mutableMapOf<String, DastHttpResponse>()
        pages["https://example.com/"] = DastHttpResponse(200, "<html>$links</html>", null)
        (1..30).forEach { i ->
            pages["https://example.com/page$i.jsp"] = DastHttpResponse(200, "<html>ok</html>", null)
        }
        val fetcher = FakeDastFetcher(pages, missingStatus = 404)
        val result = DastCrawler.discover("https://example.com/", fetcher)
        assertEquals(DastCrawler.MAX_REQUESTS, result.requestsMade)
        assertEquals(11, result.visitedPages)
        assertEquals(25, fetcher.requested.size)
        assertTrue(fetcher.requested.contains("https://example.com/page10.jsp"))
        assertFalse(fetcher.requested.contains("https://example.com/page11.jsp"))
        assertTrue(result.usedFallback)
    }

    @Test
    fun parserReadsHttpConnectionsAndDastDetails() {
        assertEquals(
            112,
            NucleiOutputParser.parseHttpConnections(
                "[INF] HTTP connections: 112 total, 14 new, 98 reused (87.5%)"
            )
        )
        val raw = """{"template-id":"reflected-xss","matched-at":"https://demo.testfire.net/search.jsp?query=test'%22%3E%3C88045%3E","fuzzing_method":"GET","fuzzing_parameter":"query","is_fuzzing_result":true}"""
        val details = NucleiOutputParser.parseDastDetails(raw)
        assertTrue(details.isFuzzing)
        assertEquals("query", details.parameter)
        assertEquals("GET", details.method)
        assertEquals("test'%22%3E%3C88045%3E", details.payload)

        val withExtracted = """{"extracted-results":["<script>alert(1)</script>"],"fuzzing-parameter":"q","matched-at":"http://x/?q=1"}"""
        val extractedDetails = NucleiOutputParser.parseDastDetails(withExtracted)
        assertEquals("q", extractedDetails.parameter)
        assertEquals("<script>alert(1)</script>", extractedDetails.payload)
    }

    @Test
    fun validatorReplacesTargetWithListForDast() {
        val command = "nuclei -u https://demo.testfire.net -dast -t /tmp/t -severity low,medium,high,critical -jsonl -nc -duc -ni -timeout 10 -retries 0 -rl 30 -c 10 -no-stdin"
        val replaced = CommandValidator.replaceTargetWithList(command, "/cache/dast-targets.txt")
        val tokens = CommandValidator.tokenize(replaced)
        assertFalse(tokens.contains("-u"))
        assertTrue(tokens.contains("-l"))
        assertTrue(tokens.contains("/cache/dast-targets.txt"))
        assertTrue(tokens.contains("-dast"))
        assertTrue(tokens.contains("-t"))
        assertTrue(tokens.contains("-rl"))
        assertEquals("30", tokens[tokens.indexOf("-rl") + 1])
    }

    @Test
    fun dastCrawlerCountsFailedMainPageAsVisitedAndLogsCertificateIssue() {
        val logs = mutableListOf<String>()
        val fetcher = object : DastHttpFetcher {
            override fun fetch(url: String): DastHttpResponse =
                DastHttpResponse(0, "", null, error = "Connection refused", certIssue = "Unacceptable certificate: CN=Test CA")
        }
        val result = DastCrawler.discover("https://demo.testfire.net", fetcher) { logs.add(it) }
        assertEquals(1, result.visitedPages)
        assertTrue(result.usedFallback)
        assertTrue(logs.any { it == "[DAST-CRAWL] GET https://demo.testfire.net -> GAGAL: Connection refused" })
        assertTrue(logs.any { it == "[DAST-CRAWL] Sertifikat target bermasalah/tidak terpercaya, tetap dilanjutkan mode scanner." })
        assertTrue(logs.any { it.startsWith("[DAST-CRAWL] Total halaman dikunjungi: 1") })
    }

    @Test
    fun dastCrawlerKeepsGuessesOnNetworkErrorAndLogsSeparatelyFrom404() {
        val logs = mutableListOf<String>()
        val fetcher = object : DastHttpFetcher {
            override fun fetch(url: String): DastHttpResponse? {
                if (url == "https://example.com/") return DastHttpResponse(200, "<html><body>Halo</body></html>", null)
                if (url == "https://example.com/search?q=test") return DastHttpResponse(404, "", null)
                return DastHttpResponse(0, "", null, error = "timeout")
            }
        }
        val result = DastCrawler.discover("https://example.com/", fetcher) { logs.add(it) }
        assertTrue(result.usedFallback)
        assertTrue(result.urls.none { it.contains("/search?q=test") })
        assertTrue(result.urls.contains("https://example.com/search.jsp?query=test"))
        assertTrue(logs.any { it == "[DAST] Tebakan /search?q=test -> 404, dibuang" })
        assertTrue(logs.any { it.contains("Tebakan /search.jsp?query=test -> error jaringan (timeout), bukan 404, tidak dibuang") })
        assertTrue(logs.none { it.contains("search.jsp?query=test -> 404") })
    }

    @Test
    fun validatorCanStripUnsupportedInsecureFlag() {
        val command = "nuclei -u https://demo.testfire.net -dast -insecure -t /tmp/t -jsonl -nc -duc -ni"
        val stripped = CommandValidator.removeFlag(command, "-insecure")
        assertFalse(stripped.contains("-insecure"))
        assertTrue(stripped.contains("-dast"))
        assertTrue(stripped.contains("-u https://demo.testfire.net"))
    }

    @Test
    fun allPresetsIncludeInsecureFlag() {
        com.nucdroid.app.nuclei.TemplatePreset.entries.forEach { preset ->
            assertTrue("${preset.id} tanpa -insecure", preset.flags.contains("-insecure"))
        }
    }

    @Test
    fun targetCheckerReportsCertificateNoteForHttp() {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val thread = thread(start = true) {
            runCatching {
                server.accept().use { socket ->
                    readHeader(socket.getInputStream())
                    val response = "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok"
                    socket.getOutputStream().write(response.toByteArray())
                    socket.getOutputStream().flush()
                }
            }
        }
        try {
            val result = com.nucdroid.app.nuclei.TargetChecker.check("http://127.0.0.1:$port/")
            assertTrue(result.summary, result.reachable)
            assertNotNull(result.certificateNote)
            assertTrue(result.certificateNote!!.contains("HTTP tanpa TLS"))
        } finally {
            server.close()
            thread.join(1000)
        }
    }

    @Test
    fun analysisPromptContainsExactStructureAndFindingData() {
        val rawJson = """{"fuzzing-parameter":"query","fuzzing-payload":"<script>alert(1)</script>","is_fuzzing_result":true}"""
        val finding = com.nucdroid.app.data.local.FindingEntity(
            id = 7L,
            scanId = 1L,
            templateId = "reflected-xss",
            templateName = "Reflected XSS",
            severity = "medium",
            matchedAt = "https://demo.testfire.net/search.jsp?query=test",
            extracted = "",
            curl = "curl -X GET https://demo.testfire.net/search.jsp?query=%3Cscript%3Ealert(1)%3C/script%3E",
            description = "Cross-site scripting terdeteksi.",
            reference = "https://owasp.org/xss",
            timestamp = "2026-12-30T06:17:57Z",
            rawJson = rawJson
        )
        val prompt = FindingAnalysisPrompt.buildUserPrompt(finding)
        assertTrue(prompt.startsWith("Jelaskan temuan ini dengan struktur persis:"))
        listOf(
            "## Ringkasan",
            "## Dampak",
            "## Bukti dari Scan",
            "## Cara Reproduksi",
            "## Cara Memperbaiki",
            "## Kemungkinan False Positive"
        ).forEach { assertTrue("Struktur hilang: $it", prompt.contains(it)) }
        assertTrue(prompt.contains("- Template: reflected-xss"))
        assertTrue(prompt.contains("- Nama: Reflected XSS"))
        assertTrue(prompt.contains("- Severity: medium"))
        assertTrue(prompt.contains("- Target: demo.testfire.net"))
        assertTrue(prompt.contains("- URL terdampak: https://demo.testfire.net/search.jsp?query=test"))
        assertTrue(prompt.contains("- Parameter: query"))
        assertTrue(prompt.contains("- Payload: <script>alert(1)</script>"))
        assertTrue(prompt.contains("- Deskripsi template: Cross-site scripting terdeteksi."))
        assertTrue(prompt.contains("- Referensi: https://owasp.org/xss"))
        assertTrue(prompt.contains("Curl reproduksi dari Nuclei"))
        assertTrue(prompt.length <= FindingAnalysisPrompt.MAX_PROMPT_CHARS)
        assertEquals(
            "Kamu adalah analis keamanan aplikasi web. Jelaskan temuan scanner berikut dalam Bahasa Indonesia yang jelas untuk pemula yang sedang belajar pentest. Jangan mengarang bukti yang tidak ada di data. Kalau data tidak cukup untuk memastikan kerentanan, katakan terus terang dan jelaskan cara memastikannya. Hanya bahas target yang sudah diuji pengguna, jangan beri instruksi menyerang target lain.",
            FindingAnalysisPrompt.SYSTEM_PROMPT
        )
    }

    @Test
    fun analysisPromptSkipsEmptyFieldsAndTruncatesToLimit() {
        val finding = com.nucdroid.app.data.local.FindingEntity(
            id = 8L,
            scanId = 1L,
            templateId = "xss",
            templateName = "XSS",
            severity = "medium",
            matchedAt = "https://example.com/a",
            extracted = "",
            curl = "",
            description = "A".repeat(7000),
            reference = "",
            timestamp = "",
            rawJson = "{}"
        )
        val prompt = FindingAnalysisPrompt.buildUserPrompt(finding)
        assertTrue(prompt.length <= 4000)
        assertTrue(prompt.contains("..."))
        assertTrue(prompt.contains("- Template: xss"))
        assertFalse(prompt.contains("- Parameter:"))
        assertFalse(prompt.contains("- Payload:"))
        assertFalse(prompt.contains("- Referensi:"))
        assertFalse(prompt.contains("- Curl reproduksi"))
    }

    @Test
    fun simpleMarkdownParsesHeadingsBulletsBoldAndCode() {
        val blocks = SimpleMarkdown.parse(
            "## Ringkasan\nIni **penting** untuk dicek.\n- satu\n- dua\n```\ncurl https://example.com\n```\nPenutup."
        )
        assertEquals(6, blocks.size)
        assertEquals(MarkdownBlock.Heading("Ringkasan"), blocks[0])
        assertEquals(MarkdownBlock.Paragraph("Ini **penting** untuk dicek."), blocks[1])
        assertEquals(MarkdownBlock.Bullet("satu"), blocks[2])
        assertEquals(MarkdownBlock.Bullet("dua"), blocks[3])
        assertEquals(MarkdownBlock.Code("curl https://example.com"), blocks[4])
        assertEquals(MarkdownBlock.Paragraph("Penutup."), blocks[5])
        val bold = SimpleMarkdown.inlineBold("Ini **penting** sekali")
        assertEquals("Ini penting sekali", bold.text)
        assertTrue(bold.spanStyles.isNotEmpty())
    }

    @Test
    fun errorSanitizerRemovesApiKeyAndBearerToken() {
        val sanitized = AiClient.sanitize(
            "HTTP 401: key sk-rahasia123 ditolak, Authorization: Bearer sk-rahasia123",
            "sk-rahasia123"
        )
        assertFalse(sanitized.contains("sk-rahasia123"))
        assertTrue(sanitized.contains("***"))
    }

    @Test
    fun aiClientSendsOpenAiCompatibleRequestForTestConnection() {
        var path = ""
        var auth = ""
        var requestBody = ""
        val (server, serverThread) = startHttpServer(
            status = 200,
            responseBody = """{"choices":[{"message":{"role":"assistant","content":"OK"}}]}"""
        ) { requestPath, headers, body ->
            path = requestPath
            auth = headers["authorization"].orEmpty()
            requestBody = body
        }
        try {
            val client = AiClient()
            val settings = AiSettings(
                baseUrl = "http://127.0.0.1:${server.localPort}/v1",
                apiKey = "sk-test-secret",
                model = "gpt-4o-mini"
            )
            val result = runBlocking { client.testConnection(settings) }
            assertTrue(result.exceptionOrNull()?.message, result.isSuccess)
            assertEquals("OK", result.getOrNull())
            assertEquals("/v1/chat/completions", path)
            assertEquals("Bearer sk-test-secret", auth)
            val json = JSONObject(requestBody)
            assertEquals("gpt-4o-mini", json.getString("model"))
            assertEquals(false, json.getBoolean("stream"))
            val messages = json.getJSONArray("messages")
            assertEquals(2, messages.length())
            assertEquals("system", messages.getJSONObject(0).getString("role"))
            assertEquals("user", messages.getJSONObject(1).getString("role"))
            assertEquals("Balas dengan kata OK", messages.getJSONObject(1).getString("content"))
        } finally {
            server.close()
            serverThread.join(1000)
        }
    }

    @Test
    fun aiClientMapsErrorsAndNeverLeaksApiKey() {
        fun runWithResponse(status: Int, body: String): Result<String> {
            val (server, serverThread) = startHttpServer(status, body) { _, _, _ -> }
            return try {
                val client = AiClient()
                val settings = AiSettings(
                    baseUrl = "http://127.0.0.1:${server.localPort}/v1",
                    apiKey = "sk-test-secret",
                    model = "gpt-4o-mini"
                )
                runBlocking {
                    client.completeChat("system", "user", settings)
                }
            } finally {
                server.close()
                serverThread.join(1000)
            }
        }

        val unauthorized = runWithResponse(
            401,
            """{"error":{"message":"invalid key sk-test-secret"}}"""
        )
        assertEquals(
            "API Key ditolak server. Cek lagi di Settings.",
            unauthorized.exceptionOrNull()?.message
        )

        val notFound = runWithResponse(404, """{"error":{"message":"model not found"}}""")
        assertTrue(notFound.exceptionOrNull()?.message.orEmpty().contains("Model 'gpt-4o-mini'"))
        assertTrue(notFound.exceptionOrNull()?.message.orEmpty().contains("404"))

        val rateLimited = runWithResponse(429, """{"error":{"message":"too many"}}""")
        assertEquals(
            "Terlalu banyak request, tunggu sebentar.",
            rateLimited.exceptionOrNull()?.message
        )

        val invalidJson = runWithResponse(200, "bukan json sk-test-secret")
        val invalidMessage = invalidJson.exceptionOrNull()?.message.orEmpty()
        assertTrue(invalidMessage.contains("Respons AI bukan JSON valid"))
        assertTrue(invalidMessage.contains("bukan json"))
        assertFalse(invalidMessage.contains("sk-test-secret"))

        val ok = runWithResponse(
            200,
            """{"choices":[{"message":{"content":"## Ringkasan\nAman"}}]}"""
        )
        assertEquals("## Ringkasan\nAman", ok.getOrNull())
    }

    @Test
    fun simpleMarkdownSupportsItalicInlineCodeAndNumberedLists() {
        val blocks = SimpleMarkdown.parse(
            "Teks *miring* dan `kode` serta **tebal**.\n1. satu\n2. dua\n3. tiga"
        )
        assertEquals(4, blocks.size)
        assertEquals(MarkdownBlock.Paragraph("Teks *miring* dan `kode` serta **tebal**."), blocks[0])
        assertEquals(MarkdownBlock.Numbered(1, "satu"), blocks[1])
        assertEquals(MarkdownBlock.Numbered(2, "dua"), blocks[2])
        assertEquals(MarkdownBlock.Numbered(3, "tiga"), blocks[3])

        val inline = SimpleMarkdown.parseInline("Teks *miring* dan `kode` serta **tebal**.")
        assertEquals(
            listOf(
                com.nucdroid.app.ui.components.MarkdownInline.Text("Teks "),
                com.nucdroid.app.ui.components.MarkdownInline.Italic("miring"),
                com.nucdroid.app.ui.components.MarkdownInline.Text(" dan "),
                com.nucdroid.app.ui.components.MarkdownInline.Code("kode"),
                com.nucdroid.app.ui.components.MarkdownInline.Text(" serta "),
                com.nucdroid.app.ui.components.MarkdownInline.Bold("tebal"),
                com.nucdroid.app.ui.components.MarkdownInline.Text(".")
            ),
            inline
        )
        val annotated = SimpleMarkdown.inlineBold("Pakai `curl -X GET` untuk *uji* ini")
        assertEquals("Pakai curl -X GET untuk uji ini", annotated.text)
        assertFalse(annotated.text.contains("`"))
    }

    private fun sampleScan(
        findingCount: Int = 2,
        status: String = "COMPLETED"
    ) = ScanEntity(
        id = 1L,
        target = "https://demo.testfire.net",
        prompt = "Scan DAST",
        command = "nuclei -dast -H 'Cookie: session=rahasia' -u https://demo.testfire.net",
        createdAt = 1_798_000_000_000L,
        findingCount = findingCount,
        status = status,
        presetId = "dast",
        durationMs = 61_000L,
        executedTemplates = 27,
        httpConnections = 42,
        templateVersion = "10.4.1"
    )

    private fun sampleFinding(
        id: Long,
        templateId: String = "reflected-xss",
        templateName: String = "Reflected XSS",
        severity: String = "medium",
        matchedAt: String = "https://demo.testfire.net/search.jsp?query=test",
        extracted: String = "",
        rawJson: String = ""
    ) = FindingEntity(
        id = id,
        scanId = 1L,
        templateId = templateId,
        templateName = templateName,
        severity = severity,
        matchedAt = matchedAt,
        extracted = extracted,
        curl = "curl -H 'Cookie: session=rahasia' -H 'Authorization: Bearer tokensecret123' " +
            "'https://demo.testfire.net/search.jsp?query=%3Cscript%3Ealert(1)%3C/script%3E'",
        description = "Cross-site scripting terdeteksi.",
        reference = "https://owasp.org/www-community/attacks/xss/",
        timestamp = "2026-12-30T06:17:57.43465109Z",
        rawJson = rawJson.ifBlank {
            """{"template-id":"reflected-xss","info":{"name":"Reflected XSS","severity":"medium"},""" +
                """"matched-at":"https://demo.testfire.net/search.jsp?query=test",""" +
                """"fuzzing-parameter":"query","fuzzing-payload":"<script>alert(1)</script>",""" +
                """"request":"GET /search.jsp?query=test HTTP/1.1\r\nCookie: session=rahasia\r\n",""" +
                """"file":"/data/user/0/com.nucdroid.app/files/home/templates/xss.yaml"}"""
        }
    )

    private fun sampleReportData(
        scan: ScanEntity,
        findings: List<FindingEntity>,
        analyses: List<FindingAnalysisEntity>
    ) = ReportData(
        scan = scan,
        findings = findings,
        analyses = analyses.associateBy { it.findingId },
        generatedAt = 1_798_000_100_000L,
        appVersion = "1.0.12",
        apiKey = "sk-rahasia-12345"
    )

    @Test
    fun htmlReportEscapesPayloadsIncludesAnalysisAndHidesSecrets() {
        val findings = listOf(
            sampleFinding(1),
            sampleFinding(2, matchedAt = "https://demo.testfire.net/default.jsp?content=security.htm")
        )
        val analyses = listOf(
            FindingAnalysisEntity(
                findingId = 1,
                analysis = "## Ringkasan\nIni **penting** dan *miring* serta `kode`.\n" +
                    "1. satu\n2. dua\n```\n<script>alert(2)</script>\n```",
                model = "gpt-4o-mini",
                analyzedAt = 1_798_000_050_000L
            )
        )
        val data = sampleReportData(sampleScan(), findings, analyses)
        val html = ReportGenerator.generate(data, ReportFormat.HTML)

        assertTrue(html.startsWith("<!DOCTYPE html>"))
        assertTrue(html.contains("<meta name=\"viewport\""))
        assertTrue(html.contains("@media print"))
        assertTrue(html.contains("Laporan Pemindaian Keamanan"))
        assertTrue(html.contains("NucDroid"))
        assertTrue(html.contains("demo.testfire.net"))
        assertTrue(html.contains("DAST"))
        assertTrue(html.contains("10.4.1"))
        assertTrue(html.contains("42"))
        assertTrue(html.contains("1m 1s"))
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))
        assertFalse(html.contains("<script"))
        assertFalse(html.contains("<script>alert(1)</script>"))
        assertTrue(html.contains("&lt;script&gt;alert(2)&lt;/script&gt;"))
        assertTrue(html.contains("<strong>penting</strong>"))
        assertTrue(html.contains("<em>miring</em>"))
        assertTrue(html.contains("<code>kode</code>"))
        assertTrue(html.contains("<ol>"))
        assertTrue(html.contains("<li>satu</li>"))
        assertTrue(html.contains("Analisis AI belum dibuat untuk temuan ini."))
        assertTrue(html.contains("gpt-4o-mini"))
        assertTrue(html.contains("Catatan"))
        assertTrue(html.contains("izin tertulis"))
        assertFalse(html.contains("sk-rahasia-12345"))
        assertFalse(html.contains("session=rahasia"))
        assertFalse(html.contains("Cookie: session"))
        assertFalse(html.contains("tokensecret123"))
        assertFalse(html.contains("/data/user/0"))
    }

    @Test
    fun markdownAndJsonReportsAreCompleteAndSafe() {
        val findings = listOf(
            sampleFinding(1),
            sampleFinding(2, matchedAt = "https://demo.testfire.net/default.jsp?content=security.htm")
        )
        val analyses = listOf(
            FindingAnalysisEntity(
                findingId = 1,
                analysis = "## Ringkasan\nAnalisis lengkap dengan `payload` dan *catatan*.",
                model = "gpt-4o-mini",
                analyzedAt = 1_798_000_050_000L
            )
        )
        val data = sampleReportData(sampleScan(), findings, analyses)

        val md = ReportGenerator.generate(data, ReportFormat.MARKDOWN)
        assertTrue(md.startsWith("# Laporan Pemindaian Keamanan"))
        assertTrue(md.contains("## Informasi Scan"))
        assertTrue(md.contains("| MEDIUM | 2 |"))
        assertTrue(md.contains("### 1. [MEDIUM] Reflected XSS"))
        assertTrue(md.contains("```"))
        assertTrue(md.contains("Analisis lengkap dengan `payload` dan *catatan*."))
        assertTrue(md.contains("Analisis AI belum dibuat untuk temuan ini."))
        assertFalse(md.contains("sk-rahasia-12345"))
        assertFalse(md.contains("session=rahasia"))
        assertFalse(md.contains("/data/user/0"))

        val jsonText = ReportGenerator.generate(data, ReportFormat.JSON)
        assertTrue(jsonText.contains("\n  \"metadata\""))
        val root = JSONObject(jsonText)
        assertEquals("NucDroid", root.getJSONObject("metadata").getString("application"))
        assertEquals("https://demo.testfire.net", root.getJSONObject("metadata").getString("target"))
        assertEquals("10.4.1", root.getJSONObject("metadata").getString("template_version"))
        assertEquals(2, root.getJSONObject("severity_summary").getInt("medium"))
        val array = root.getJSONArray("findings")
        assertEquals(2, array.length())
        val first = array.getJSONObject(0)
        assertEquals("reflected-xss", first.getString("template_id"))
        assertEquals("query", first.getString("parameter"))
        assertEquals("<script>alert(1)</script>", first.getString("payload"))
        assertEquals("gpt-4o-mini", first.getJSONObject("ai_analysis").getString("model"))
        assertTrue(first.getJSONObject("ai_analysis").getString("content").contains("Ringkasan"))
        assertFalse(first.has("ai_analysis") && array.getJSONObject(1).has("ai_analysis"))
        val raw = first.getJSONObject("nuclei_raw")
        assertEquals("reflected-xss", raw.getString("template-id"))
        assertTrue(raw.getString("request").contains("Cookie: [REDACTED]"))
        assertEquals("[path internal disembunyikan]", raw.getString("file"))
        assertFalse(jsonText.contains("sk-rahasia-12345"))
        assertFalse(jsonText.contains("session=rahasia"))
        assertFalse(jsonText.contains("tokensecret123"))
    }

    @Test
    fun reportGroupsMatchersAndHandlesZeroFindings() {
        val grouped = listOf(
            sampleFinding(
                1,
                templateId = "http-missing-security-headers",
                templateName = "HTTP Missing Security Headers",
                severity = "info",
                matchedAt = "https://demo.testfire.net/",
                extracted = "matcher: content-security-policy"
            ),
            sampleFinding(
                2,
                templateId = "http-missing-security-headers",
                templateName = "HTTP Missing Security Headers",
                severity = "info",
                matchedAt = "https://demo.testfire.net/",
                extracted = "matcher: x-frame-options"
            )
        )
        val groupedHtml = ReportGenerator.generate(
            sampleReportData(sampleScan(findingCount = 2), grouped, emptyList()),
            ReportFormat.HTML
        )
        assertTrue(groupedHtml.contains("Matcher (2):"))
        assertTrue(groupedHtml.contains("content-security-policy"))
        assertTrue(groupedHtml.contains("x-frame-options"))

        val zero = sampleReportData(sampleScan(findingCount = 0, status = "COMPLETED"), emptyList(), emptyList())
        val zeroHtml = ReportGenerator.generate(zero, ReportFormat.HTML)
        assertTrue(zeroHtml.contains("Tidak ada temuan"))
        assertTrue(zeroHtml.contains("bukan berarti target aman"))
        assertTrue(zeroHtml.contains("| <span class=\"badge sev-medium\">MEDIUM</span></td><td>0</td>") || zeroHtml.contains("MEDIUM</span></td><td>0"))

        val zeroJson = JSONObject(ReportGenerator.generate(zero, ReportFormat.JSON))
        assertEquals(0, zeroJson.getJSONArray("findings").length())
        assertTrue(zeroJson.getString("note").contains("bukan berarti target aman"))

        val zeroMd = ReportGenerator.generate(zero, ReportFormat.MARKDOWN)
        assertTrue(zeroMd.contains("Tidak ada temuan"))
        assertTrue(zeroMd.contains("bukan berarti target aman"))
    }

    @Test
    fun reportFileNameFollowsHostAndTimestampPattern() {
        val calendar = java.util.Calendar.getInstance()
        calendar.set(2026, java.util.Calendar.DECEMBER, 30, 15, 1, 0)
        calendar.set(java.util.Calendar.MILLISECOND, 0)
        val scan = sampleScan()
        assertEquals(
            "NucDroid_demo.testfire.net_20261230_1501.html",
            ReportGenerator.defaultFileName(scan, ReportFormat.HTML, calendar.timeInMillis)
        )
        assertEquals(
            "NucDroid_demo.testfire.net_20261230_1501.md",
            ReportGenerator.defaultFileName(scan, ReportFormat.MARKDOWN, calendar.timeInMillis)
        )
        assertEquals(
            "NucDroid_demo.testfire.net_20261230_1501.json",
            ReportGenerator.defaultFileName(scan, ReportFormat.JSON, calendar.timeInMillis)
        )
        assertEquals(
            "NucDroid_example.com_20261230_1501.html",
            ReportGenerator.defaultFileName(
                scan.copy(target = "https://example.com:8443/path"),
                ReportFormat.HTML,
                calendar.timeInMillis
            )
        )
    }

    @Test
    fun reportGeneratorRefusesContentContainingApiKey() {
        val finding = sampleFinding(1, rawJson = """{"x":"sk-rahasia-12345"}""")
        val data = sampleReportData(sampleScan(), listOf(finding), emptyList())
        // Sanitizer mengganti API key lebih dulu sehingga laporan tetap aman.
        val html = ReportGenerator.generate(data, ReportFormat.HTML)
        assertFalse(html.contains("sk-rahasia-12345"))
        assertTrue(html.contains("[REDACTED]"))
    }

    @Test
    fun htmlReportStartsWithDoctypeHasPreviewAndIsNotLegacyText() {
        val findings = listOf(
            sampleFinding(1),
            sampleFinding(2, matchedAt = "https://demo.testfire.net/default.jsp?content=security.htm")
        )
        val analyses = listOf(
            FindingAnalysisEntity(
                findingId = 1,
                analysis = "## Ringkasan\nTemuan XSS tercermin pada parameter `query`.\n\n" +
                    "## Dampak\nPenyerang dapat menjalankan *script*.\n\n" +
                    "## Kemungkinan False Positive\nPerlu verifikasi manual.",
                model = "gpt-4o-mini",
                analyzedAt = 1_798_000_050_000L
            )
        )
        val data = sampleReportData(sampleScan(), findings, analyses)

        val html = ReportExporter.generateContent(data, ReportFormat.HTML)
        val firstFive = html.lines().take(5)
        println("FIRST_FIVE_LINES_BEGIN\n" + firstFive.joinToString("\n") + "\nFIRST_FIVE_LINES_END")
        assertEquals("<!DOCTYPE html>", firstFive[0])
        assertEquals("<html lang=\"id\">", firstFive[1])
        assertEquals("<head>", firstFive[2])
        assertEquals("<meta charset=\"utf-8\">", firstFive[3])
        assertEquals(
            "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">",
            firstFive[4]
        )
        assertTrue(html.contains("Laporan Pemindaian Keamanan"))
        assertTrue(html.contains("Informasi Scan"))
        assertTrue(html.contains("Ringkasan Severity"))
        assertTrue(html.contains("Reflected XSS"))
        assertTrue(html.contains("Kesimpulan") || html.contains("Temuan XSS tercermin"))
        assertTrue(html.contains("Kemungkinan False Positive"))
        assertTrue(html.contains("Catatan"))
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))
        assertFalse(html.startsWith("Template :"))
        assertEquals(html, ReportExporter.previewHtml(data))

        // Fungsi share teks lama tetap ada untuk detail temuan, tetapi isinya
        // tidak boleh lolos sebagai laporan HTML.
        val legacy = com.nucdroid.app.data.ExportUtils.findingDetailText(findings[0])
        assertTrue(legacy.startsWith("Template :"))
        var rejected = false
        try {
            ReportExporter.validateContent(legacy, ReportFormat.HTML)
        } catch (e: IllegalStateException) {
            rejected = true
        }
        assertTrue("Teks detail lama harus ditolak sebagai laporan HTML", rejected)

        assertEquals("text/html", ReportFormat.HTML.mimeType)
        assertEquals("html", ReportFormat.HTML.extension)
        assertEquals("text/markdown", ReportFormat.MARKDOWN.mimeType)
        assertEquals("md", ReportFormat.MARKDOWN.extension)
        assertEquals("application/json", ReportFormat.JSON.mimeType)
        assertEquals("json", ReportFormat.JSON.extension)
        ReportExporter.validateContent(
            ReportExporter.generateContent(data, ReportFormat.MARKDOWN),
            ReportFormat.MARKDOWN
        )
        ReportExporter.validateContent(
            ReportExporter.generateContent(data, ReportFormat.JSON),
            ReportFormat.JSON
        )
    }

    private fun startHttpServer(
        status: Int,
        responseBody: String,
        onRequest: (path: String, headers: Map<String, String>, body: String) -> Unit
    ): Pair<ServerSocket, Thread> {
        val server = ServerSocket(0)
        val worker = thread {
            try {
                server.accept().use { socket ->
                    val input = socket.getInputStream()
                    val rawHeaders = readHeader(input)
                    val lines = rawHeaders.split("\r\n")
                    val path = lines.firstOrNull().orEmpty().split(" ").getOrNull(1).orEmpty()
                    val headers = lines.drop(1)
                        .filter { it.contains(":") }
                        .associate { line ->
                            line.substringBefore(":").trim().lowercase() to
                                line.substringAfter(":").trim()
                        }
                    val length = headers["content-length"]?.toIntOrNull() ?: 0
                    val bodyBytes = ByteArray(length)
                    var read = 0
                    while (read < length) {
                        val chunk = input.read(bodyBytes, read, length - read)
                        if (chunk < 0) break
                        read += chunk
                    }
                    val body = String(bodyBytes, 0, read, Charsets.UTF_8)
                    onRequest(path, headers, body)
                    val responseBytes = responseBody.toByteArray(Charsets.UTF_8)
                    val reason = when (status) {
                        200 -> "OK"
                        401 -> "Unauthorized"
                        404 -> "Not Found"
                        429 -> "Too Many Requests"
                        else -> "Error"
                    }
                    val head = "HTTP/1.1 $status $reason\r\n" +
                        "Content-Type: application/json\r\n" +
                        "Content-Length: ${responseBytes.size}\r\n" +
                        "Connection: close\r\n\r\n"
                    val output = socket.getOutputStream()
                    output.write(head.toByteArray(Charsets.US_ASCII))
                    output.write(responseBytes)
                    output.flush()
                }
            } catch (_: Exception) {
            }
        }
        return server to worker
    }

    private class FakeDastFetcher(
        private val pages: Map<String, DastHttpResponse>,
        private val missingStatus: Int? = null
    ) : DastHttpFetcher {
        val requested = mutableListOf<String>()
        override fun fetch(url: String): DastHttpResponse? {
            requested.add(url)
            return pages[url] ?: missingStatus?.let { DastHttpResponse(it, "", null) }
        }
    }

    private fun readHeader(input: InputStream): String {
        val output = StringBuilder()
        var p1 = -1
        var p2 = -1
        var p3 = -1
        while (true) {
            val current = input.read()
            if (current < 0) break
            output.append(current.toChar())
            if (p3 == 13 && p2 == 10 && p1 == 13 && current == 10) break
            p3 = p2
            p2 = p1
            p1 = current
        }
        return output.toString()
    }

    private fun findingEntity(
        id: Long,
        templateId: String,
        templateName: String,
        severity: String,
        matchedAt: String,
        extracted: String
    ) = com.nucdroid.app.data.local.FindingEntity(
        id = id,
        scanId = 1L,
        templateId = templateId,
        templateName = templateName,
        severity = severity,
        matchedAt = matchedAt,
        extracted = extracted,
        curl = "",
        description = "",
        reference = "",
        timestamp = "2026-12-30T06:17:57.43465109Z",
        rawJson = "{}"
    )
}
