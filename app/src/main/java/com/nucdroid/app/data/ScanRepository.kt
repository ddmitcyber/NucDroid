package com.nucdroid.app.data

import com.nucdroid.app.data.local.FindingAnalysisEntity
import com.nucdroid.app.data.local.FindingEntity
import com.nucdroid.app.data.local.ScanDao
import com.nucdroid.app.data.local.ScanEntity
import com.nucdroid.app.data.local.ParsedFinding
import kotlinx.coroutines.flow.Flow

class ScanRepository(private val dao: ScanDao) {

    fun observeScans(): Flow<List<ScanEntity>> = dao.observeScans()

    fun observeAllFindings(): Flow<List<FindingEntity>> = dao.observeAllFindings()

    fun observeFindingsForScan(scanId: Long): Flow<List<FindingEntity>> =
        dao.observeFindingsForScan(scanId)

    suspend fun saveScan(
        target: String,
        prompt: String,
        command: String,
        createdAt: Long,
        findingCount: Int,
        status: String,
        findings: List<ParsedFinding>
    ): Long {
        val scan = ScanEntity(
            target = target.ifBlank { "-" },
            prompt = prompt.ifBlank { "Mode manual" },
            command = command,
            createdAt = createdAt,
            findingCount = findingCount,
            status = status
        )
        return dao.insertScanWithFindings(scan, findings)
    }

    suspend fun deleteScan(scanId: Long) = dao.deleteScan(scanId)

    fun observeAnalyses(): Flow<List<FindingAnalysisEntity>> = dao.observeAnalyses()

    suspend fun getAnalysis(findingId: Long): FindingAnalysisEntity? = dao.getAnalysis(findingId)

    suspend fun saveAnalysis(analysis: FindingAnalysisEntity) = dao.upsertAnalysis(analysis)
}
