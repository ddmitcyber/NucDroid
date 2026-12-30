package com.nucdroid.app.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nucdroid.app.AppContainer
import com.nucdroid.app.data.ScanDraft
import com.nucdroid.app.data.local.ScanEntity
import com.nucdroid.app.report.ReportData
import com.nucdroid.app.report.ReportExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HistoryViewModel(private val container: AppContainer) : ViewModel() {

    val scans: StateFlow<List<ScanEntity>> = container.repository.observeScans()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun deleteScan(scanId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            container.repository.deleteScan(scanId)
        }
    }

    fun rescan(scan: ScanEntity, onReady: () -> Unit) {
        container.scanDraft.value = ScanDraft(command = scan.command, prompt = scan.prompt)
        onReady()
    }

    fun openResults(scanId: Long, onReady: () -> Unit) {
        container.resultsScanRequest.value = scanId
        onReady()
    }

    /** Memuat temuan + analisis satu sesi untuk laporan export. */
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
}
