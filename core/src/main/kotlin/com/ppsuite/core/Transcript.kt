package com.ppsuite.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Reads the chats Claude Code saves as one JSON object per line, so an old chat can be shown before it is resumed. */
object Transcript {
    /** Where Claude Code keeps chats for a folder, under ~/.claude/projects. */
    fun folderName(cwd: String) = cwd.replace(Regex("[^A-Za-z0-9]"), "-")

    /**
     * Whether a saved chat belongs to [folder]. The names above are not unique (my.app and my-app share one), but
     * every chat says which folder it ran in. [unsure] is the answer for one that doesn't.
     */
    fun belongs(lines: Sequence<String>, folder: String, unsure: Boolean = true): Boolean {
        val cwd = lines.take(200).firstNotNullOfOrNull { l ->
            if ("\"cwd\"" !in l) null else runCatching { (Protocol.json.parseToJsonElement(l) as JsonObject).str("cwd") }.getOrNull()
        } ?: return unsure
        return cwd == folder || cwd.startsWith("$folder/")
    }

    fun load(lines: Sequence<String>, sessionId: String): ChatState {
        var s = ChatState(sessionId = sessionId)
        for (o in lines.mapNotNull(::entry)) {
            val text = userText(o)
            if (text != null) s = s.copy(items = s.items + ChatItem.User(text, pictures(o)))
            else Protocol.parse(o.toString()).forEach { s = s.on(it) }
        }
        return s.disconnected(null)
    }

    /** The first thing the user said, as a title. */
    fun title(lines: Sequence<String>): String? =
        lines.mapNotNull(::entry).mapNotNull(::userText).map { it.ifEmpty { "Photo" } }.firstOrNull()?.lineSequence()?.first()?.take(80)

    private fun entry(line: String): JsonObject? {
        // Most lines are bookkeeping and can be large, so don't parse them.
        if (!line.contains("\"type\":\"user\"") && !line.contains("\"type\":\"assistant\"") &&
            !line.contains("\"type\": \"user\"") && !line.contains("\"type\": \"assistant\"")) return null
        val o = runCatching { Protocol.json.parseToJsonElement(line) as JsonObject }.getOrNull() ?: return null
        if (o.str("type") != "user" && o.str("type") != "assistant") return null
        return o.takeUnless { o.bool("isSidechain") == true || o.bool("isMeta") == true || o.bool("isCompactSummary") == true }
    }

    private fun userText(o: JsonObject): String? {
        if (o.str("type") != "user") return null
        val text = when (val c = o.obj("message")?.get("content")) {
            is JsonPrimitive -> c.content
            is JsonArray -> c.filterIsInstance<JsonObject>().takeIf { b -> b.none { it.str("type") == "tool_result" } }
                ?.mapNotNull { it.str("text") }?.joinToString("\n")
            else -> null
        }
        // Wrapped lines like <command-name> are the CLI talking to itself.
        return text?.takeIf { (it.isNotBlank() || pictures(o) > 0) && !it.startsWith("<") }
    }
    private fun pictures(o: JsonObject) = (o.obj("message")?.get("content") as? JsonArray)?.count { (it as? JsonObject)?.str("type") == "image" } ?: 0
}
