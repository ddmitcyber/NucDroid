package com.nucdroid.app.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nucdroid.app.AppContainer
import com.nucdroid.app.ai.FindingAnalysisPrompt
import com.nucdroid.app.data.local.FindingAnalysisEntity
import com.nucdroid.app.data.local.FindingEntity
import com.nucdroid.app.data.local.ScanEntity
import com.nucdroid.app.report.ReportData
import com.nucdroid.app.report.ReportExporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class FindingAnalysisRun(
    val findingId: Long? = null,
    val isAnalyzing: Boolean = false,
    val phase: String = "",
    val error: String? = null
)

data class BatchAiState(
    val isRunning: Boolean = false,
    val current: Int = 0,
    val total: Int = 0,
    val message: String? = null,
    val isError: Boolean = false
)

/** Satu kartu hasil: gabungan temuan dengan template-id + matched-at yang sama. */
data class FindingGroup(
    val key: String,
    val templateId: String,
    val templateName: String,
    val severity: String,
    val matchedAt: String,
    val findings: List<FindingEntity>,
    val matchers: List<String>,
    val latestId: Long,
    val timestamp: String
)

data class ResultsUiState(
    val all: List<FindingEntity> = emptyList(),
    val filtered: List<FindingEntity> = emptyList(),
    val groups: List<FindingGroup> = emptyList(),
    val severityCounts: Map<String, Int> = emptyMap(),
    val severity: String? = null,
    val query: String = "",
    val selected: FindingEntity? = null,
    val analyses: Map<Long, FindingAnalysisEntity> = emptyMap(),
    val analysisRun: FindingAnalysisRun = FindingAnalysisRun(),
    val batchState: BatchAiState = BatchAiState(),
    val noApiKeyFinding: FindingEntity? = null,
    val hasApiKey: Boolean = false,
    val scans: List<ScanEntity> = emptyList(),
    val filter: Long? = null,
    val activeScan: ScanEntity? = null,
    val showingAll: Boolean = false,
    val summary: String = "",
    val queryMatchedCount: Int = 0,
    val overallCount: Int = 0
)

private data class ScopeData(
    val all: List<FindingEntity>,
    val scans: List<ScanEntity>,
    val scoped: List<FindingEntity>,
    val activeScan: ScanEntity?,
    val showingAll: Boolean,
    val filter: Long?
)

private data class AiUiData(
    val analyses: Map<Long, FindingAnalysisEntity> = emptyMap(),
    val run: FindingAnalysisRun = FindingAnalysisRun(),
    val batch: BatchAiState = BatchAiState(),
    val noApiKeyFinding: FindingEntity? = null,
    val hasApiKey: Boolean = false
)

private val SEVERITY_ORDER = listOf("critical", "high", "medium", "low", "info")

private val ANALYSIS_PHASES = listOf(
    "Membaca temuan...",
    "Menganalisis dampak...",
    "Menyusun perbaikan..."
)

class ResultsViewModel(private val container: AppContainer) : ViewModel() {

    private val allFindings = container.repository.observeAllFindings()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val scans = container.repository.observeScans()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val analyses = container.repository.observeAnalyses()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** null = sesi terakhir (default), [ALL_SCANS] = semua temuan, >0 = id scan tertentu. */
    private val _filter = MutableStateFlow<Long?>(null)
    private val _severity = MutableStateFlow<String?>(null)
    private val _query = MutableStateFlow("")
    private val _selected = MutableStateFlow<FindingEntity?>(null)
    private val _analysisRun = MutableStateFlow(FindingAnalysisRun())
    private val _batchState = MutableStateFlow(BatchAiState())
    private val _noApiKeyFinding = MutableStateFlow<FindingEntity?>(null)

    private var singleJob: Job? = null
    private var batchJob: Job? = null
    private var phaseJob: Job? = null

    init {
        viewModelScope.launch {
            container.resultsScanRequest.collect { requested ->
                if (requested != null) {
                    _filter.value = requested
                    _severity.value = null
                    container.resultsScanRequest.value = null
                }
            }
        }
    }

    private val scopeData = combine(allFindings, scans, _filter) { all, scans, filter ->
        val latest = scans.maxByOrNull { it.createdAt } ?: scans.maxByOrNull { it.id }
        val showingAll = filter == ALL_SCANS
        val activeScan = when {
            showingAll -> null
            filter != null && filter > 0 -> scans.firstOrNull { it.id == filter } ?: latest
            else -> latest
        }
        val scoped = when {
            showingAll -> all
            activeScan != null -> all.filter { it.scanId == activeScan.id }
            else -> all
        }
        ScopeData(
            all = all,
            scans = scans,
            scoped = scoped,
            activeScan = activeScan,
            showingAll = showingAll,
            filter = filter
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        ScopeData(emptyList(), emptyList(), emptyList(), null, false, null)
    )

    private val aiData = combine(
        analyses,
        _analysisRun,
        _batchState,
        _noApiKeyFinding,
        container.settingsStore.settings
    ) { analysisList, run, batch, noKeyFinding, settings ->
        AiUiData(
            analyses = analysisList.associateBy { it.findingId },
            run = run,
            batch = batch,
            noApiKeyFinding = noKeyFinding,
            hasApiKey = settings.ai.apiKey.isNotBlank()
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AiUiData())

    val ui: StateFlow<ResultsUiState> = combine(
        scopeData,
        _severity,
        _query,
        _selected,
        aiData
    ) { scope, severity, query, selected, ai ->
        val needle = query.trim().lowercase()
        val queryMatched = scope.scoped.filter { finding ->
            needle.isBlank() ||
                finding.templateName.lowercase().contains(needle) ||
                finding.templateId.lowercase().contains(needle) ||
                finding.matchedAt.lowercase().contains(needle) ||
                finding.severity.lowercase().contains(needle) ||
                finding.extracted.lowercase().contains(needle)
        }
        val counts = SEVERITY_ORDER.associateWith { sev ->
            queryMatched.count { it.severity.equals(sev, ignoreCase = true) }
        }
        val filtered = queryMatched.filter { finding ->
            severity == null || finding.severity.equals(severity, ignoreCase = true)
        }
        val groups = groupFindings(filtered)
        val summary = buildSummary(filtered, groups)
        ResultsUiState(
            all = scope.scoped,
            filtered = filtered,
            groups = groups,
            severityCounts = counts,
            severity = severity,
            query = query,
            selected = selected,
            analyses = ai.analyses,
            analysisRun = ai.run,
            batchState = ai.batch,
            noApiKeyFinding = ai.noApiKeyFinding,
            hasApiKey = ai.hasApiKey,
            scans = scope.scans,
            filter = scope.filter,
            activeScan = scope.activeScan,
            showingAll = scope.showingAll,
            summary = summary,
            queryMatchedCount = queryMatched.size,
            overallCount = scope.all.size
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ResultsUiState())

    fun setSeverity(severity: String?) {
        _severity.value = severity
    }

    fun setQuery(query: String) {
        _query.value = query
    }

    fun showLatest() {
        _filter.value = null
    }

    fun showAll() {
        _filter.value = ALL_SCANS
    }

    fun showScan(scanId: Long) {
        _filter.value = scanId
    }

    fun selectFinding(finding: FindingEntity?) {
        _selected.value = finding
    }

    /** Tombol "Jelaskan dengan AI" / "Lihat Analisis AI" di kartu temuan. */
    fun explainFinding(finding: FindingEntity) {
        if (ui.value.analyses.containsKey(finding.id)) {
            selectFinding(finding)
            return
        }
        if (!ui.value.hasApiKey) {
            _noApiKeyFinding.value = finding
            return
        }
        selectFinding(finding)
        startSingleAnalysis(finding)
    }

    /** "Analisis Ulang" dari halaman detail; menimpa analisis lama. */
    fun reanalyzeFinding(finding: FindingEntity) {
        if (!ui.value.hasApiKey) {
            _noApiKeyFinding.value = finding
            return
        }
        startSingleAnalysis(finding)
    }

    fun dismissNoApiKey() {
        _noApiKeyFinding.value = null
    }

    private fun startSingleAnalysis(finding: FindingEntity) {
        if (_batchState.value.isRunning) return
        singleJob?.cancel()
        phaseJob?.cancel()
        _analysisRun.value = FindingAnalysisRun(
            findingId = finding.id,
            isAnalyzing = true,
            phase = ANALYSIS_PHASES.first()
        )
        startPhaseTicker(finding.id)
        singleJob = viewModelScope.launch {
            try {
                val result = container.aiClient.completeChat(
                    systemPrompt = FindingAnalysisPrompt.SYSTEM_PROMPT,
                    userPrompt = FindingAnalysisPrompt.buildUserPrompt(finding)
                )
                result.fold(
                    onSuccess = { text ->
                        saveAnalysis(finding.id, text)
                        _analysisRun.value = FindingAnalysisRun()
                    },
                    onFailure = { error ->
                        _analysisRun.value = FindingAnalysisRun(
                            findingId = finding.id,
                            error = error.message ?: "Analisis AI gagal."
                        )
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } finally {
                phaseJob?.cancel()
            }
        }
    }

    private fun startPhaseTicker(findingId: Long) {
        phaseJob?.cancel()
        phaseJob = viewModelScope.launch {
            var index = 0
            while (isActive) {
                delay(1500)
                index = (index + 1) % ANALYSIS_PHASES.size
                _analysisRun.update { run ->
                    if (run.findingId == findingId && run.isAnalyzing) {
                        run.copy(phase = ANALYSIS_PHASES[index])
                    } else {
                        run
                    }
                }
            }
        }
    }

    private suspend fun saveAnalysis(findingId: Long, text: String) {
        val model = container.settingsStore.settings.value.ai.model.trim().ifBlank { "unknown" }
        container.repository.saveAnalysis(
            FindingAnalysisEntity(
                findingId = findingId,
                analysis = text,
                model = model,
                analyzedAt = System.currentTimeMillis()
            )
        )
    }

    fun cancelAiWork() {
        singleJob?.cancel()
        singleJob = null
        batchJob?.cancel()
        batchJob = null
        phaseJob?.cancel()
        phaseJob = null
        _analysisRun.value = FindingAnalysisRun()
        _batchState.update { it.copy(isRunning = false, current = 0) }
    }

    /**
     * Analisis semua temuan severity medium ke atas di sesi terakhir secara
     * berurutan. Temuan yang sudah punya analisis dilewati.
     */
    fun analyzeAllWithAi() {
        if (_batchState.value.isRunning || _analysisRun.value.isAnalyzing) return
        val state = ui.value
        if (!state.hasApiKey) {
            _batchState.value = BatchAiState(
                message = "API Key AI belum diisi. Buka Settings untuk mengisinya.",
                isError = true
            )
            return
        }
        val eligible = state.all.filter { finding ->
            val sev = finding.severity.lowercase()
            (sev == "medium" || sev == "high" || sev == "critical") &&
                !state.analyses.containsKey(finding.id)
        }
        if (eligible.isEmpty()) {
            _batchState.value = BatchAiState(
                message = "Tidak ada temuan Medium ke atas yang belum dianalisis.",
                isError = false
            )
            return
        }
        singleJob?.cancel()
        phaseJob?.cancel()
        _batchState.value = BatchAiState(isRunning = true, current = 0, total = eligible.size)
        batchJob = viewModelScope.launch {
            try {
                for ((index, finding) in eligible.withIndex()) {
                    if (!isActive) break
                    if (ui.value.analyses.containsKey(finding.id)) continue
                    _batchState.update { it.copy(current = index + 1, total = eligible.size) }
                    _analysisRun.value = FindingAnalysisRun(
                        findingId = finding.id,
                        isAnalyzing = true,
                        phase = ANALYSIS_PHASES.first()
                    )
                    startPhaseTicker(finding.id)
                    val result = container.aiClient.completeChat(
                        systemPrompt = FindingAnalysisPrompt.SYSTEM_PROMPT,
                        userPrompt = FindingAnalysisPrompt.buildUserPrompt(finding)
                    )
                    phaseJob?.cancel()
                    var failure: Throwable? = null
                    result.fold(
                        onSuccess = { text -> saveAnalysis(finding.id, text) },
                        onFailure = { error -> failure = error }
                    )
                    _analysisRun.value = FindingAnalysisRun()
                    if (failure != null) {
                        _batchState.update {
                            it.copy(
                                isRunning = false,
                                message = "Analisis dihentikan pada ${finding.templateName}: ${failure?.message}",
                                isError = true
                            )
                        }
                        return@launch
                    }
                }
                _batchState.update {
                    it.copy(
                        isRunning = false,
                        current = 0,
                        message = "Selesai. ${eligible.size} temuan dianalisis.",
                        isError = false
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                phaseJob?.cancel()
                if (_batchState.value.isRunning) {
                    _batchState.update { it.copy(isRunning = false, current = 0) }
                }
            }
        }
    }

    /**
     * Memuat temuan + analisis satu sesi langsung dari Room untuk laporan
     * export/pratinjau, sehingga analisis AI yang tersimpan selalu ikut.
     */
    fun loadReportData(
        scan: ScanEntity,
        onLoaded: (ReportData) -> Unit,
        onError: (String) -> Unit = {}
    ) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val findings = container.repository.getFindingsForScan(scan.id)
                    val analyses = container.repository.getAnalysesForScan(scan.id)
                    ReportExporter.buildData(
                        context = container.appContext,
                        scan = scan,
                        findings = findings,
                        analyses = analyses
                    )
                }
            }
            result.fold(
                onSuccess = onLoaded,
                onFailure = { error -> onError(error.message ?: error.javaClass.simpleName) }
            )
        }
    }

    companion object {
        const val ALL_SCANS = -1L
    }
}

/** Label matcher untuk satu temuan: matcher-name atau extracted pertama. */
fun matcherLabel(finding: FindingEntity): String {
    val lines = finding.extracted.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val matcher = lines.firstOrNull { it.startsWith("matcher:", ignoreCase = true) }
        ?.substringAfter(":")?.trim()
    if (!matcher.isNullOrBlank()) return matcher
    return lines.firstOrNull()?.take(100).orEmpty()
}

/**
 * Menggabungkan temuan dengan template-id dan matched-at sama menjadi satu
 * grup. Data Room tidak diubah; pengelompokan hanya untuk tampilan.
 * Urutan: critical, high, medium, low, info, lalu terbaru.
 */
fun groupFindings(findings: List<FindingEntity>): List<FindingGroup> {
    val rank = mapOf("critical" to 0, "high" to 1, "medium" to 2, "low" to 3, "info" to 4)
    return findings
        .groupBy { "${it.templateId.ifBlank { it.templateName }}|${it.matchedAt}" }
        .map { (key, list) ->
            val sorted = list.sortedBy { it.id }
            val first = sorted.first()
            val severity = sorted.minByOrNull { rank[it.severity.lowercase()] ?: 5 }?.severity
                ?: first.severity
            val matchers = sorted.map { matcherLabel(it) }.filter { it.isNotBlank() }.distinct()
            val latest = sorted.maxByOrNull { it.id } ?: first
            FindingGroup(
                key = key,
                templateId = first.templateId,
                templateName = first.templateName,
                severity = severity,
                matchedAt = first.matchedAt,
                findings = sorted,
                matchers = matchers,
                latestId = latest.id,
                timestamp = latest.timestamp
            )
        }
        .sortedWith(
            compareBy<FindingGroup> { rank[it.severity.lowercase()] ?: 5 }
                .thenByDescending { it.latestId }
        )
}

private fun buildSummary(filtered: List<FindingEntity>, groups: List<FindingGroup>): String {
    val parts = mutableListOf("${filtered.size} temuan", "${groups.size} jenis")
    val severityText = SEVERITY_ORDER.mapNotNull { sev ->
        val count = filtered.count { it.severity.equals(sev, ignoreCase = true) }
        if (count > 0) "${sev.uppercase()} $count" else null
    }.joinToString(" • ")
    if (severityText.isNotBlank()) parts.add(severityText)
    return parts.joinToString(" • ")
}
