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
    val error: String? = null
)

data class TerminalLine(
    val id: Long,
    val text: String,
    val severity: String? = null,
    val isError: Boolean = false
)

enum class ScanPhase {
    IDLE, RUNNING, COMPLETED, STOPPED, FAILED
}

data class ScanState(
    val phase: ScanPhase = ScanPhase.IDLE,
    val running: Boolean = false,
    val command: String = "",
    val prompt: String = "",
    val terminalLines: List<TerminalLine> = emptyList(),
    val findingCount: Int = 0,
    val scanId: Long? = null,
    val error: String? = null,
    val startedAt: Long = 0L,
    val finishedAt: Long? = null,
    val exitCode: Int? = null
)
