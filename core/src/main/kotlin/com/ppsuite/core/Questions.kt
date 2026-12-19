package com.ppsuite.core

import kotlinx.serialization.json.*

data class Choice(val label: String, val description: String?)
data class Question(val text: String, val choices: List<Choice>, val multi: Boolean)

/** Claude's AskUserQuestion tool: the questions arrive as a permission request and the answers go back in its input. */
object Questions {
    const val TOOL = "AskUserQuestion"

    fun parse(input: JsonObject): List<Question> = (input["questions"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { q ->
        Question(
            q.str("question") ?: return@mapNotNull null,
            (q["options"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { o -> o.str("label")?.let { Choice(it, o.str("description")) } },
            q.bool("multiSelect") ?: false,
        )
    }

    fun answer(input: JsonObject, answers: Map<String, List<String>>): JsonObject = buildJsonObject {
        put("questions", input["questions"] ?: JsonArray(emptyList()))
        putJsonObject("answers") { answers.forEach { (q, a) -> put(q, a.joinToString(", ")) } }
    }
}
