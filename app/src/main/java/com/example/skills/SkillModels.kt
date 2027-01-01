package com.example.skills

import kotlinx.serialization.Serializable

enum class SkillParamType(val jsonTypeName: String) {
    STRING("string"),
    INTEGER("integer"),
    NUMBER("number"),
    BOOLEAN("boolean");

    companion object {
        fun fromRaw(raw: String): SkillParamType {
            return when (raw.trim().lowercase()) {
                "int", "integer" -> INTEGER
                "num", "number", "float", "double" -> NUMBER
                "bool", "boolean" -> BOOLEAN
                else -> STRING
            }
        }
    }
}

@Serializable
data class SkillParamSpec(
    val name: String,
    val type: SkillParamType = SkillParamType.STRING,
    val required: Boolean = true,
    val description: String = ""
)

@Serializable
data class SkillDefinition(
    val id: String,
    val folderName: String,
    val name: String,
    val displayName: String,
    val description: String,
    val triggers: List<String>,
    val tool: String,
    val params: List<SkillParamSpec>,
    val instructions: String,
    val requiresSummary: Boolean = false,
    val customGbnf: String? = null,
    val enabled: Boolean = true,
    val isBuiltIn: Boolean = false,
    val skillDirPath: String = ""
)

enum class SkillMatchSource(val arabicLabel: String) {
    MANUAL_BUTTON("زر المهارات"),
    TRIGGER_KEYWORD("كلمة مفتاحية")
}

data class SkillMatchResult(
    val skill: SkillDefinition,
    val matchedBy: SkillMatchSource,
    val matchedTrigger: String? = null
)

@Serializable
data class SkillExecutionCardData(
    val skillId: String,
    val skillName: String,
    val tool: String,
    val matchSource: String,
    val matchedTrigger: String? = null,
    val paramsJson: String,
    val success: Boolean,
    val output: String,
    val summary: String? = null,
    val errorMessage: String? = null,
    val durationMs: Long = 0L,
    val producedFiles: List<String> = emptyList()
)
