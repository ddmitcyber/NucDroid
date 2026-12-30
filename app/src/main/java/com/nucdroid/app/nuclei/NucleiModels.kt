package com.nucdroid.app.nuclei

data class NucleiStatus(
    val checked: Boolean = false,
    val ready: Boolean = false,
    val version: String? = null,
    val templateCount: Int = 0,
    val binaryPath: String? = null,
    val source: String = "",
    val message: String? = null
)

data class UpdateProgress(
    val active: Boolean = false,
    val percent: Int = 0,
    val message: String = "",
    val error: String? = null
)

data class TemplateCategory(
    val name: String,
    val path: String,
    val count: Int
)

data class TemplateFile(
    val name: String,
    val relativePath: String,
    val sizeBytes: Long
)

data class RunOutcome(
    val exitCode: Int,
    val stopped: Boolean,
    val error: String? = null,
    val lastStderr: String? = null,
    val forcedStop: Boolean = false
)

data class TerminalLine(
    val id: Long,
    val text: String,
    val severity: String? = null,
    val isError: Boolean = false
)

enum class ScanPhase {
    IDLE, RUNNING, COMPLETED, CANCELLED, FAILED
}

data class ScanState(
    val phase: ScanPhase = ScanPhase.IDLE,
    val running: Boolean = false,
    val isTest: Boolean = false,
    val command: String = "",
    val prompt: String = "",
    val presetId: String? = null,
    val terminalLines: List<TerminalLine> = emptyList(),
    val lineCount: Int = 0,
    val findingCount: Int = 0,
    val jsonCount: Int = 0,
    val scanId: Long? = null,
    val error: String? = null,
    val warning: String? = null,
    val hasRequestErrors: Boolean = false,
    val requestErrorCount: Int = 0,
    val lastStderr: String? = null,
    val testSucceeded: Boolean? = null,
    val lastFindingName: String? = null,
    val lastFindingAt: Long = 0L,
    val proxyActive: Boolean? = null,
    val startedAt: Long = 0L,
    val finishedAt: Long? = null,
    val exitCode: Int? = null,
    val nucleiDurationMs: Long? = null,
    val executedTemplates: Int? = null,
    val httpConnections: Int? = null
)
