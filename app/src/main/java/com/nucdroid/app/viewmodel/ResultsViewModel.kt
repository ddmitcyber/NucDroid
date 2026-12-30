package com.nucdroid.app.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nucdroid.app.AppContainer
import com.nucdroid.app.ai.NucleiKnowledge
import com.nucdroid.app.data.local.FindingEntity
import com.nucdroid.app.data.local.ScanEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AnalysisState(
    val text: String = "",
    val isAnalyzing: Boolean = false,
    val error: String? = null,
    val title: String = ""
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
    val analysis: AnalysisState = AnalysisState(),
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

private val SEVERITY_ORDER = listOf("critical", "high", "medium", "low", "info")

class ResultsViewModel(private val container: AppContainer) : ViewModel() {

    private val allFindings = container.repository.observeAllFindings()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val scans = container.repository.observeScans()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** null = sesi terakhir (default), [ALL_SCANS] = semua temuan, >0 = id scan tertentu. */
    private val _filter = MutableStateFlow<Long?>(null)
    private val _severity = MutableStateFlow<String?>(null)
    private val _query = MutableStateFlow("")
    private val _selected = MutableStateFlow<FindingEntity?>(null)
    private val _analysis = MutableStateFlow(AnalysisState())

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

    val ui: StateFlow<ResultsUiState> = combine(
        scopeData,
        _severity,
        _query,
        _selected,
        _analysis
    ) { scope, severity, query, selected, analysis ->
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
            analysis = analysis,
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

    fun analyzeFindings(findings: List<FindingEntity>, title: String) {
        if (findings.isEmpty()) {
            _analysis.value = AnalysisState(error = "Tidak ada temuan untuk dianalisis.", title = title)
            return
        }
        if (_analysis.value.isAnalyzing) return
        _analysis.value = AnalysisState(isAnalyzing = true, title = title)
        viewModelScope.launch {
            val prompt = buildAnalysisPrompt(findings)
            val result = container.aiClient.chatText(
                systemPrompt = NucleiKnowledge.ANALYSIS_SYSTEM_PROMPT,
                userPrompt = prompt
            ) { delta ->
                _analysis.update { it.copy(text = it.text + delta) }
            }
            result.fold(
                onSuccess = {
                    _analysis.update { it.copy(isAnalyzing = false) }
                },
                onFailure = { error ->
                    _analysis.update {
                        it.copy(
                            isAnalyzing = false,
                            error = error.message ?: "Analisis AI gagal."
                        )
                    }
                }
            )
        }
    }

    fun closeAnalysis() {
        if (_analysis.value.isAnalyzing) return
        _analysis.value = AnalysisState()
    }

    private fun buildAnalysisPrompt(findings: List<FindingEntity>): String {
        val counts = findings.groupingBy { it.severity.lowercase() }.eachCount()
        val summary = listOf("critical", "high", "medium", "low", "info")
            .joinToString(", ") { "$it=${counts[it] ?: 0}" }
        val builder = StringBuilder()
        builder.append("Analisis hasil pemindaian Nuclei berikut.\n")
        builder.append("Total temuan: ${findings.size}\n")
        builder.append("Distribusi severity: $summary\n\n")
        builder.append("Daftar temuan (maksimal 60):\n")
        findings.take(60).forEachIndexed { index, finding ->
            builder.append("${index + 1}. [${finding.severity.uppercase()}] ${finding.templateName} (${finding.templateId})\n")
            builder.append("   Matched: ${finding.matchedAt}\n")
            if (finding.extracted.isNotBlank()) {
                builder.append("   Extracted: ${finding.extracted.take(300).replace("\n", " | ")}\n")
            }
            if (finding.description.isNotBlank()) {
                builder.append("   Deskripsi: ${finding.description.take(300).replace("\n", " ")}\n")
            }
        }
        builder.append("\nBerikan ringkasan, dampak, prioritas, dan rekomendasi perbaikan yang dapat langsung dilakukan.")
        return builder.toString()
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
