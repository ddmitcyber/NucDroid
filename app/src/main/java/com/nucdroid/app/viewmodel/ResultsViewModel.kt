package com.nucdroid.app.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nucdroid.app.AppContainer
import com.nucdroid.app.ai.NucleiKnowledge
import com.nucdroid.app.data.local.FindingEntity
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

data class ResultsUiState(
    val all: List<FindingEntity> = emptyList(),
    val filtered: List<FindingEntity> = emptyList(),
    val severity: String? = null,
    val query: String = "",
    val selected: FindingEntity? = null,
    val analysis: AnalysisState = AnalysisState()
)

class ResultsViewModel(private val container: AppContainer) : ViewModel() {

    private val allFindings = container.repository.observeAllFindings()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _severity = MutableStateFlow<String?>(null)
    private val _query = MutableStateFlow("")
    private val _selected = MutableStateFlow<FindingEntity?>(null)
    private val _analysis = MutableStateFlow(AnalysisState())

    val ui: StateFlow<ResultsUiState> = combine(
        allFindings,
        _severity,
        _query,
        _selected,
        _analysis
    ) { all, severity, query, selected, analysis ->
        val needle = query.trim().lowercase()
        val filtered = all.filter { finding ->
            val matchesSeverity = severity == null || finding.severity.equals(severity, ignoreCase = true)
            val matchesQuery = needle.isBlank() ||
                finding.templateName.lowercase().contains(needle) ||
                finding.templateId.lowercase().contains(needle) ||
                finding.matchedAt.lowercase().contains(needle) ||
                finding.severity.lowercase().contains(needle) ||
                finding.extracted.lowercase().contains(needle)
            matchesSeverity && matchesQuery
        }
        ResultsUiState(
            all = all,
            filtered = filtered,
            severity = severity,
            query = query,
            selected = selected,
            analysis = analysis
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ResultsUiState())

    fun setSeverity(severity: String?) {
        _severity.value = severity
    }

    fun setQuery(query: String) {
        _query.value = query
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
}
