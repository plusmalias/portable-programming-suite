package com.ppsuite.core

import kotlinx.serialization.json.*

/** One thing Claude Code told us. A single output line can hold several. */
sealed interface Event {
    data class Started(val sessionId: String, val model: String?, val mode: String?) : Event
    data class TextDelta(val text: String) : Event
    data class AssistantText(val text: String) : Event
    data class ToolUse(val id: String, val name: String, val input: JsonObject) : Event
    data class ToolResult(val toolUseId: String, val text: String, val isError: Boolean) : Event
    data class PermissionRequest(
        val requestId: String,
        val toolUseId: String?,
        val tool: String,
        val input: JsonObject,
        val description: String?,
        val reason: String?,
    ) : Event
    /** Claude Code withdrew a question before it was answered. */
    data class PermissionCancelled(val requestId: String) : Event
    /** Claude Code asked the host for something this app doesn't offer. It must still get an answer. */
    data class UnsupportedRequest(val requestId: String, val subtype: String) : Event
    data class ModeChanged(val mode: String) : Event
    data class ControlResult(val requestId: String, val error: String?, val mode: String? = null) : Event
    /** What this account can choose from, in Claude Code's own words. Comes once, when a chat starts. */
    data class Models(val list: List<ModelChoice>) : Event
    data class TurnDone(val isError: Boolean, val subtype: String?, val message: String?, val costUsd: Double?) : Event
    /** Known and deliberately not shown. */
    data object Ignored : Event
    data class Unknown(val type: String, val raw: String) : Event
}

/** [value] is what Claude Code calls it, such as "sonnet". */
data class ModelChoice(val value: String, val label: String, val detail: String = "") {
    companion object {
        /** Shown until Claude Code has said what the account has. These names always mean the newest of each. */
        val USUAL = listOf(ModelChoice("default", "Default", "What Claude Code recommends"), ModelChoice("opus", "Opus"), ModelChoice("sonnet", "Sonnet"), ModelChoice("haiku", "Haiku"))
        fun encode(l: List<ModelChoice>) = buildJsonArray { l.forEach { addJsonObject { put("value", it.value); put("displayName", it.label); put("description", it.detail) } } }.toString()
        fun decode(text: String?): List<ModelChoice> = runCatching { parse(Protocol.json.parseToJsonElement(text!!) as JsonArray) }.getOrNull()?.ifEmpty { null } ?: USUAL
        fun parse(a: JsonArray) = a.filterIsInstance<JsonObject>().mapNotNull { o -> o.str("value")?.let { ModelChoice(it, o.str("displayName") ?: it, o.str("description").orEmpty()) } }
    }
}

/** A picture that goes to Claude with a message. */
class Picture(val mediaType: String, val base64: String)

/**
 * Claude Code's stream-json protocol. The shapes follow Anthropic's claude-agent-sdk-python
 * (_internal/query.py, _internal/permissions.py) and a recorded session in the tests.
 */
object Protocol {
    val json = Json { ignoreUnknownKeys = true }

    /** Flags for a chat process. Every permission question comes to the app ("stdio"). */
    fun launchArgs(resume: String?, mode: PermissionMode, model: String? = null, /** Another folder Claude may read without asking. */ extraFolder: String? = null): List<String> = buildList {
        add("claude"); add("-p")
        if (extraFolder != null) { add("--add-dir"); add(extraFolder) }
        if (model != null && model != "default") { add("--model"); add(model) }
        add("--input-format"); add("stream-json")
        add("--output-format"); add("stream-json")
        add("--verbose"); add("--include-partial-messages")
        add("--permission-prompt-tool"); add("stdio")
        add("--permission-mode"); add(mode.cli)
        if (resume != null) { add("--resume"); add(resume) }
    }

    fun parse(line: String): List<Event> {
        if (line.isBlank()) return emptyList()
        val o = runCatching { json.parseToJsonElement(line) as JsonObject }.getOrNull()
            ?: return listOf(Event.Unknown("not-json", line))
        val type = o.str("type") ?: return listOf(Event.Unknown("no-type", line))
        // A surprising shape inside a known type must never take the chat down.
        return runCatching { parseTyped(type, o, line) }.getOrElse { listOf(Event.Unknown(type, line)) }
    }

    private fun parseTyped(type: String, o: JsonObject, line: String): List<Event> = when (type) {
        "system" -> when (o.str("subtype")) {
            "init" -> listOf(Event.Started(o.str("session_id")!!, o.str("model"), o.str("permissionMode")))
            "status" -> listOf(o.str("permissionMode")?.let { Event.ModeChanged(it) } ?: Event.Ignored)
            else -> listOf(Event.Ignored)
        }
        "stream_event" -> listOf(parseStream(o))
        "assistant" -> if (o.fromSubagent()) listOf(Event.Ignored) else content(o).mapNotNull { b ->
            when (b.str("type")) {
                "text" -> b.str("text")?.takeIf { it.isNotBlank() }?.let { Event.AssistantText(it) }
                "tool_use" -> Event.ToolUse(b.str("id")!!, b.str("name")!!, b.obj("input") ?: JsonObject(emptyMap()))
                else -> null
            }
        }
        "user" -> if (o.fromSubagent()) listOf(Event.Ignored) else content(o).mapNotNull { b ->
            if (b.str("type") != "tool_result") null
            else Event.ToolResult(b.str("tool_use_id")!!, resultText(b["content"]), b.bool("is_error") ?: false)
        }
        "control_request" -> {
            val id = o.str("request_id")!!
            val r = o.obj("request")!!
            if (r.str("subtype") == "can_use_tool") listOf(
                Event.PermissionRequest(
                    id, r.str("tool_use_id"), r.str("tool_name")!!, r.obj("input")!!,
                    r.str("description"), r.str("decision_reason"),
                )
            ) else listOf(Event.UnsupportedRequest(id, r.str("subtype") ?: "?"))
        }
        "control_cancel_request" -> listOf(Event.PermissionCancelled(o.str("request_id")!!))
        "control_response" -> {
            val r = o.obj("response")!!
            listOfNotNull((r.obj("response")?.get("models") as? JsonArray)?.let { Event.Models(ModelChoice.parse(it)) }?.takeIf { it.list.isNotEmpty() }, Event.ControlResult(r.str("request_id")!!, if (r.str("subtype") == "error") r.str("error") ?: "error" else null, r.obj("response")?.str("mode")))
        }
        "result" -> listOf(
            Event.TurnDone(
                o.bool("is_error") ?: (o.str("subtype") != "success"), o.str("subtype"), o.str("result"),
                (o["total_cost_usd"] as? JsonPrimitive)?.doubleOrNull,
            )
        )
        "rate_limit_event", "tool_progress", "keep_alive", "tool_use_summary", "prompt_suggestion", "auth_status", "conversation_reset" -> listOf(Event.Ignored)
        else -> listOf(Event.Unknown(type, line))
    }

    private fun parseStream(o: JsonObject): Event {
        if (o.fromSubagent()) return Event.Ignored
        val delta = o.obj("event")?.takeIf { it.str("type") == "content_block_delta" }?.obj("delta") ?: return Event.Ignored
        return if (delta.str("type") == "text_delta") Event.TextDelta(delta.str("text").orEmpty()) else Event.Ignored
    }

    private fun content(o: JsonObject): List<JsonObject> = when (val c = o.obj("message")?.get("content")) {
        is JsonArray -> c.filterIsInstance<JsonObject>()
        else -> emptyList()
    }

    private fun resultText(e: JsonElement?): String = when (e) {
        is JsonPrimitive -> e.contentOrNull.orEmpty()
        is JsonArray -> e.filterIsInstance<JsonObject>().joinToString("\n") { it.str("text") ?: "[${it.str("type")}]" }
        else -> ""
    }

    // ---- What we send ----

    fun initialize(id: String) = request(id) { put("subtype", "initialize"); put("hooks", JsonNull) }
    fun interrupt(id: String) = request(id) { put("subtype", "interrupt") }
    fun setMode(id: String, mode: PermissionMode) = request(id) { put("subtype", "set_permission_mode"); put("mode", mode.wire) }

    /** null goes back to the usual one. */
    fun setModel(id: String, model: String?) = request(id) { put("subtype", "set_model"); put("model", model?.takeIf { it != "default" }) }

    fun userMessage(text: String, pictures: List<Picture> = emptyList()): String = buildJsonObject {
        put("type", "user")
        putJsonObject("message") {
            put("role", "user")
            if (pictures.isEmpty()) put("content", text) else putJsonArray("content") {
                for (p in pictures) addJsonObject { put("type", "image"); putJsonObject("source") { put("type", "base64"); put("media_type", p.mediaType); put("data", p.base64) } }
                if (text.isNotBlank()) addJsonObject { put("type", "text"); put("text", text) }
            }
        }
        put("parent_tool_use_id", JsonNull)
        put("session_id", "default")
    }.toString()

    fun allow(requestId: String, input: JsonObject) = reply(requestId) { put("behavior", "allow"); put("updatedInput", input) }

    /** The API refuses an empty refusal message, so there is always some text. */
    fun deny(requestId: String, message: String) =
        reply(requestId) { put("behavior", "deny"); put("message", message.ifBlank { "The user denied this." }) }

    fun unsupported(requestId: String, subtype: String): String = buildJsonObject {
        put("type", "control_response")
        putJsonObject("response") { put("subtype", "error"); put("request_id", requestId); put("error", "Not supported: $subtype") }
    }.toString()

    private fun request(id: String, body: JsonObjectBuilder.() -> Unit): String = buildJsonObject {
        put("type", "control_request"); put("request_id", id); putJsonObject("request", body)
    }.toString()

    private fun reply(id: String, body: JsonObjectBuilder.() -> Unit): String = buildJsonObject {
        put("type", "control_response")
        putJsonObject("response") { put("subtype", "success"); put("request_id", id); putJsonObject("response", body) }
    }.toString()

    private fun JsonObject.fromSubagent() = str("parent_tool_use_id") != null
}

/** There is deliberately no "skip all approvals" mode. In AUTO, Claude Code's own safety check reviews actions instead of the person. */
enum class PermissionMode(val cli: String, val wire: String, val label: String) {
    ASK("manual", "default", "Ask first"),
    ACCEPT_EDITS("acceptEdits", "acceptEdits", "Accept edits"),
    PLAN("plan", "plan", "Plan only"),
    AUTO("auto", "auto", "Auto");

    companion object { fun of(name: String?) = entries.firstOrNull { it.wire == name || it.cli == name } }
}

fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
