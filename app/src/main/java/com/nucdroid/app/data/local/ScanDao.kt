package com.nucdroid.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface ScanDao {

    @Query("SELECT * FROM scans ORDER BY createdAt DESC")
    fun observeScans(): Flow<List<ScanEntity>>

    @Query(
        "SELECT * FROM findings ORDER BY " +
            "CASE LOWER(severity) " +
            "WHEN 'critical' THEN 0 WHEN 'high' THEN 1 WHEN 'medium' THEN 2 " +
            "WHEN 'low' THEN 3 WHEN 'info' THEN 4 ELSE 5 END, id DESC"
    )
    fun observeAllFindings(): Flow<List<FindingEntity>>

    @Query(
        "SELECT * FROM findings WHERE scanId = :scanId ORDER BY " +
            "CASE LOWER(severity) " +
            "WHEN 'critical' THEN 0 WHEN 'high' THEN 1 WHEN 'medium' THEN 2 " +
            "WHEN 'low' THEN 3 WHEN 'info' THEN 4 ELSE 5 END, id DESC"
    )
    fun observeFindingsForScan(scanId: Long): Flow<List<FindingEntity>>

    @Insert
    suspend fun insertScan(scan: ScanEntity): Long

    @Insert
    suspend fun insertFindings(findings: List<FindingEntity>)

    @Query("DELETE FROM scans WHERE id = :scanId")
    suspend fun deleteScan(scanId: Long)

    @Query("SELECT COUNT(*) FROM findings WHERE scanId = :scanId")
    suspend fun countFindings(scanId: Long): Int

    @Query(
        "SELECT * FROM findings WHERE scanId = :scanId ORDER BY " +
            "CASE LOWER(severity) " +
            "WHEN 'critical' THEN 0 WHEN 'high' THEN 1 WHEN 'medium' THEN 2 " +
            "WHEN 'low' THEN 3 WHEN 'info' THEN 4 ELSE 5 END, id DESC"
    )
    suspend fun getFindingsForScan(scanId: Long): List<FindingEntity>

    @Query(
        "SELECT a.* FROM finding_analyses a " +
            "INNER JOIN findings f ON f.id = a.findingId WHERE f.scanId = :scanId"
    )
    suspend fun getAnalysesForScan(scanId: Long): List<FindingAnalysisEntity>

    @Query("SELECT * FROM finding_analyses")
    fun observeAnalyses(): Flow<List<FindingAnalysisEntity>>

    @Query("SELECT * FROM finding_analyses WHERE findingId = :findingId LIMIT 1")
    suspend fun getAnalysis(findingId: Long): FindingAnalysisEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAnalysis(analysis: FindingAnalysisEntity)

    @Query("DELETE FROM finding_analyses WHERE findingId = :findingId")
    suspend fun deleteAnalysis(findingId: Long)

    @Transaction
    suspend fun insertScanWithFindings(scan: ScanEntity, findings: List<ParsedFinding>): Long {
        val scanId = insertScan(scan)
        if (findings.isNotEmpty()) {
            insertFindings(
                findings.map { finding ->
                    FindingEntity(
                        scanId = scanId,
                        templateId = finding.templateId,
                        templateName = finding.templateName,
                        severity = finding.severity,
                        matchedAt = finding.matchedAt,
                        extracted = finding.extracted,
                        curl = finding.curl,
                        description = finding.description,
                        reference = finding.reference,
                        timestamp = finding.timestamp,
                        rawJson = finding.rawJson
                    )
                }
            )
        }
        return scanId
    }
}
