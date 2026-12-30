package com.nucdroid.app.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nucdroid.app.AppContainer
import com.nucdroid.app.data.ScanDraft
import com.nucdroid.app.data.local.ScanEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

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
}
