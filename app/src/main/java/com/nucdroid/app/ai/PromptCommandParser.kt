package com.nucdroid.app.ai

import org.json.JSONArray
import org.json.JSONObject

object PromptCommandParser {

    fun parse(raw: String): Result<AiCommandResult> {
        val cleaned = stripCodeFence(raw.trim())
        if (cleaned.isBlank()) {
            return Result.failure(IllegalArgumentException("AI mengembalikan respons kosong."))
        }

        val jsonText = extractJsonObject(cleaned)
        if (jsonText != null) {
            runCatching {
                val obj = JSONObject(jsonText)
                val command = readCommand(obj.opt("command"))
                val explanation = obj.optString("explanation", "").trim()
                val riskRaw = obj.optString("risk", "low").trim().lowercase()
                val risk = if (riskRaw in setOf("low", "medium", "high")) riskRaw else "medium"
                if (command.isBlank() && explanation.isBlank()) {
                    throw IllegalArgumentException("AI tidak memberikan perintah maupun penjelasan.")
                }
                AiCommandResult(command = command, explanation = explanation, risk = risk)
            }.fold(
                onSuccess = { return Result.success(it) },
                onFailure = { error ->
                    return Result.failure(
                        IllegalArgumentException("JSON dari AI tidak valid: ${error.message ?: "format salah"}")
                    )
                }
            )
        }

        // Fallback yang toleran untuk model yang mengabaikan kontrak JSON.
        val plainCommand = cleaned.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("nuclei ") || it == "nuclei" }
        if (plainCommand != null) {
            return Result.success(
                AiCommandResult(
                    command = plainCommand,
                    explanation = "Perintah dibuat oleh AI.",
                    risk = "medium"
                )
            )
        }

        return Result.failure(
            IllegalArgumentException("AI tidak mengembalikan JSON yang valid. Coba Generate Command lagi.")
        )
    }

    private fun stripCodeFence(input: String): String {
        if (!input.startsWith("```")) return input
        val lines = input.lines().toMutableList()
        if (lines.isNotEmpty() && lines.first().trim().startsWith("```")) lines.removeAt(0)
        if (lines.isNotEmpty() && lines.last().trim() == "```") lines.removeAt(lines.lastIndex)
        return lines.joinToString("\n").trim()
    }

    private fun extractJsonObject(input: String): String? {
        val start = input.indexOf('{')
        val end = input.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return input.substring(start, end + 1)
    }

    private fun readCommand(value: Any?): String {
        return when (value) {
            null -> ""
            is JSONArray -> (0 until value.length()).joinToString(" ") { value.optString(it) }
            is JSONObject -> value.optString("command", "")
            else -> value.toString()
        }.trim()
    }
}
