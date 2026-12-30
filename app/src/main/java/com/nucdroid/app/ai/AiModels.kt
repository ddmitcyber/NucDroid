package com.nucdroid.app.ai

data class AiCommandResult(
    val command: String,
    val explanation: String,
    val risk: String
)

data class PreparedCommand(
    val valid: Boolean,
    val command: String = "",
    val target: String = "",
    val error: String? = null
)
