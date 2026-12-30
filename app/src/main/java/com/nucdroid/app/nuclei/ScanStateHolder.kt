package com.nucdroid.app.nuclei

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

object ScanStateHolder {

    private const val MAX_TERMINAL_LINES = 2500
    private val lineIds = AtomicLong(1L)
    private val _state = MutableStateFlow(ScanState())
    val state: StateFlow<ScanState> = _state.asStateFlow()

    @Synchronized
    fun start(command: String, prompt: String) {
        _state.value = ScanState(
            phase = ScanPhase.RUNNING,
            running = true,
            command = command,
            prompt = prompt,
            terminalLines = emptyList(),
            startedAt = System.currentTimeMillis()
        )
    }

    @Synchronized
    fun appendLine(text: String, severity: String? = null, isError: Boolean = false) {
        val old = _state.value
        val line = TerminalLine(
            id = lineIds.getAndIncrement(),
            text = text,
            severity = severity,
            isError = isError
        )
        val lines = (old.terminalLines + line).let {
            if (it.size > MAX_TERMINAL_LINES) it.takeLast(MAX_TERMINAL_LINES) else it
        }
        _state.value = old.copy(terminalLines = lines)
    }

    @Synchronized
    fun setCommand(command: String) {
        _state.value = _state.value.copy(command = command)
    }

    @Synchronized
    fun setFindingCount(count: Int) {
        _state.value = _state.value.copy(findingCount = count)
    }

    @Synchronized
    fun finish(
        phase: ScanPhase,
        scanId: Long?,
        findingCount: Int,
        exitCode: Int?,
        error: String?
    ) {
        _state.value = _state.value.copy(
            phase = phase,
            running = false,
            scanId = scanId,
            findingCount = findingCount,
            exitCode = exitCode,
            error = error,
            finishedAt = System.currentTimeMillis()
        )
    }

    @Synchronized
    fun fail(message: String) {
        val old = _state.value
        val line = TerminalLine(
            id = lineIds.getAndIncrement(),
            text = "[ERROR] $message",
            severity = "error",
            isError = true
        )
        _state.value = old.copy(
            phase = ScanPhase.FAILED,
            running = false,
            error = message,
            terminalLines = (old.terminalLines + line).takeLast(MAX_TERMINAL_LINES),
            finishedAt = System.currentTimeMillis()
        )
    }
}
