package com.example.skills

object SkillGbnfGenerator {

    fun generateForSkill(skill: SkillDefinition): String {
        val custom = skill.customGbnf?.trim()
        if (!custom.isNullOrEmpty()) {
            return custom
        }
        return generateJsonObjectGrammar(skill.params)
    }

    fun generateJsonObjectGrammar(params: List<SkillParamSpec>): String {
        if (params.isEmpty()) {
            return GENERIC_JSON_OBJECT_GRAMMAR
        }
        val fieldsExpr = buildFieldsExpression(params)
        return """
            root ::= ws "{" ws $fieldsExpr ws "}" ws
            $BASE_JSON_TERMINALS
        """.trimIndent()
    }

    /**
     * Generates a single GBNF grammar for one step of the unified agent loop.
     * Constrained to valid JSON choosing either:
     * - {"action":"use_skill","skill":"<one enabled skill id>","args":{...matching params...}}
     * - {"action":"finish","answer":"..."}
     */
    fun generateAgentStepGrammar(
        enabledSkills: List<SkillDefinition>,
        includeFinish: Boolean = true
    ): String {
        val finishRule = """
            finish-tail ::= "\"finish\"" ws "," ws "\"answer\"" ws ":" ws string
        """.trimIndent()

        if (enabledSkills.isEmpty()) {
            return """
                root ::= ws "{" ws "\"action\"" ws ":" ws finish-tail ws "}" ws
                $finishRule
                $BASE_JSON_TERMINALS
            """.trimIndent()
        }

        val skillChoiceRules = StringBuilder()
        val skillArgsRules = StringBuilder()
        val choiceNames = mutableListOf<String>()

        enabledSkills.forEachIndexed { idx, skill ->
            val choiceRuleName = "skill-choice-$idx"
            val argsRuleName = "skill-args-$idx"
            choiceNames.add(choiceRuleName)

            val escapedSkillId = escapeGbnfLiteral(skill.id)
            skillChoiceRules.append(
                "$choiceRuleName ::= \"\\\"$escapedSkillId\\\"\" ws \",\" ws \"\\\"args\\\"\" ws \":\" ws $argsRuleName\n"
            )

            if (skill.params.isEmpty()) {
                skillArgsRules.append("$argsRuleName ::= generic-object\n")
            } else {
                val fieldsExpr = buildFieldsExpression(skill.params)
                skillArgsRules.append("$argsRuleName ::= \"{\" ws $fieldsExpr ws \"}\" ws\n")
            }
        }

        val actionAlternatives = buildList {
            if (includeFinish) add("finish-tail")
            add("use-skill-tail")
        }.joinToString(" | ")

        return buildString {
            append("root ::= ws \"{\" ws \"\\\"action\\\"\" ws \":\" ws ( $actionAlternatives ) ws \"}\" ws\n")
            if (includeFinish) {
                append(finishRule).append("\n")
            }
            append("use-skill-tail ::= \"\\\"use_skill\\\"\" ws \",\" ws \"\\\"skill\\\"\" ws \":\" ws ( ")
            append(choiceNames.joinToString(" | "))
            append(" )\n")
            append(skillChoiceRules)
            append(skillArgsRules)
            append(
                """
                generic-value ::= generic-object | generic-array | string | number | boolean | "null" ws
                generic-object ::= "{" ws ( string ":" ws generic-value ("," ws string ":" ws generic-value)* )? "}" ws
                generic-array ::= "[" ws ( generic-value ("," ws generic-value)* )? "]" ws
                """.trimIndent()
            )
            append("\n")
            append(BASE_JSON_TERMINALS)
        }.trim()
    }

    private fun buildFieldsExpression(params: List<SkillParamSpec>): String {
        val ordered = params.sortedByDescending { it.required }
        if (ordered.isEmpty()) return ""

        val requiredParams = ordered.filter { it.required }
        val optionalParams = ordered.filterNot { it.required }

        fun pairExpr(param: SkillParamSpec): String {
            val escapedKey = escapeGbnfLiteral(param.name)
            val valueRule = when (param.type) {
                SkillParamType.STRING -> "string"
                SkillParamType.INTEGER -> "integer"
                SkillParamType.NUMBER -> "number"
                SkillParamType.BOOLEAN -> "boolean"
            }
            return "\"\\\"$escapedKey\\\"\" ws \":\" ws $valueRule"
        }

        if (requiredParams.isEmpty()) {
            if (optionalParams.size == 1) {
                return "(${pairExpr(optionalParams.first())})?"
            }
            // Cascading optional branches so an empty object or any trailing subset is valid JSON without stray commas.
            val branches = optionalParams.indices.map { startIdx ->
                buildString {
                    append(pairExpr(optionalParams[startIdx]))
                    for (j in (startIdx + 1) until optionalParams.size) {
                        append(" (\",\" ws ").append(pairExpr(optionalParams[j])).append(")?")
                    }
                }
            }
            return "( " + branches.joinToString(" | ") + " )?"
        }

        return buildString {
            requiredParams.forEachIndexed { idx, param ->
                val pair = pairExpr(param)
                if (idx == 0) append(pair) else append(" \",\" ws ").append(pair)
            }
            optionalParams.forEach { opt ->
                append(" (\",\" ws ").append(pairExpr(opt)).append(")?")
            }
        }
    }

    private fun escapeGbnfLiteral(raw: String): String =
        raw.replace("\\", "\\\\").replace("\"", "\\\"")

    private const val BASE_JSON_TERMINALS = """
string ::= "\"" ( [^"\\\x7F\x00-\x1F] | "\\" (["\\bfnrt] | "u" [0-9a-fA-F]{4}) )* "\"" ws
integer ::= ("-"? ([0-9] | [1-9] [0-9]{0,15})) ws
number ::= ("-"? ([0-9] | [1-9] [0-9]{0,15})) ("." [0-9]+)? ([eE] [-+]? [0-9] [1-9]{0,15})? ws
boolean ::= ("true" | "false") ws
ws ::= [ \t\n]{0,4}
"""

    private const val GENERIC_JSON_OBJECT_GRAMMAR = """
root ::= object
value ::= object | array | string | number | ("true" | "false" | "null") ws
object ::= "{" ws ( string ":" ws value ("," ws string ":" ws value)* )? "}" ws
array ::= "[" ws ( value ("," ws value)* )? "]" ws
string ::= "\"" ( [^"\\\x7F\x00-\x1F] | "\\" (["\\bfnrt] | "u" [0-9a-fA-F]{4}) )* "\"" ws
number ::= ("-"? ([0-9] | [1-9] [0-9]{0,15})) ("." [0-9]+)? ([eE] [-+]? [0-9] [1-9]{0,15})? ws
ws ::= [ \t\n]{0,4}
"""
}
