package com.nucdroid.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "scans")
data class ScanEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val target: String,
    val prompt: String,
    val command: String,
    val createdAt: Long,
    val findingCount: Int,
    val status: String,
    @ColumnInfo(defaultValue = "''")
    val presetId: String = "",
    @ColumnInfo(defaultValue = "0")
    val durationMs: Long = 0,
    @ColumnInfo(defaultValue = "0")
    val executedTemplates: Int = 0,
    @ColumnInfo(defaultValue = "0")
    val httpConnections: Int = 0,
    @ColumnInfo(defaultValue = "''")
    val templateVersion: String = ""
)

@Entity(
    tableName = "findings",
    foreignKeys = [
        ForeignKey(
            entity = ScanEntity::class,
            parentColumns = ["id"],
            childColumns = ["scanId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["scanId"]), Index(value = ["severity"])]
)
data class FindingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val scanId: Long,
    val templateId: String,
    val templateName: String,
    val severity: String,
    val matchedAt: String,
    val extracted: String,
    val curl: String,
    val description: String,
    val reference: String,
    val timestamp: String,
    val rawJson: String
)

@Entity(
    tableName = "finding_analyses",
    foreignKeys = [
        ForeignKey(
            entity = FindingEntity::class,
            parentColumns = ["id"],
            childColumns = ["findingId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["findingId"], unique = true)]
)
data class FindingAnalysisEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val findingId: Long,
    val analysis: String,
    val model: String,
    val analyzedAt: Long
)

data class ParsedFinding(
    val templateId: String,
    val templateName: String,
    val severity: String,
    val matchedAt: String,
    val extracted: String,
    val curl: String,
    val description: String,
    val reference: String,
    val timestamp: String,
    val rawJson: String
)
