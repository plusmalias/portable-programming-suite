package com.ppsuite.core

import kotlinx.serialization.json.JsonObject

enum class Decision { WAITING, ALLOWED, DENIED, EXPIRED }

data class Approval(val requestId: String, val input: JsonObject, val description: String?, val decision: Decision)

sealed interface ChatItem {
    /** [pictures] is how many photos went with it. */
    data class User(val text: String, val pictures: Int = 0) : ChatItem
    /** [live] while text is still arriving. */
    data class Assistant(val text: String, val live: Boolean) : ChatItem
    data class Tool(
        val id: String, val name: String, val input: JsonObject,
        val approval: Approval? = null, val result: String? = null, val isError: Boolean = false,
        /** It never finished, because the turn or the app ended first. */
        val stopped: Boolean = false,
    ) : ChatItem
    data class Notice(val text: String, val isError: Boolean) : ChatItem
}

data class ChatState(
    val items: List<ChatItem> = emptyList(),
    val sessionId: String? = null,
    val model: String? = null,
    val mode: PermissionMode = PermissionMode.ASK,
    val busy: Boolean = false,
    /** The person pressed Stop in this turn, so an error ending is expected. */
    val stopAsked: Boolean = false,
    val connected: Boolean = false,
    val costUsd: Double? = null,
) {
    val pending: List<ChatItem.Tool>
        get() = items.filterIsInstance<ChatItem.Tool>().filter { it.approval?.decision == Decision.WAITING }

    fun sent(text: String, pictures: Int = 0) = copy(items = items + ChatItem.User(text, pictures), busy = true, stopAsked = false)

    fun decided(requestId: String, decision: Decision) = mapApproval({ it.requestId == requestId }, decision)

    /** The process ended. Unanswered questions expire: a lost connection is never a yes. */
    fun disconnected(error: String?): ChatState {
        val s = finishLive().mapApproval({ true }, Decision.EXPIRED).stopUnfinished().copy(busy = false, connected = false)
        return if (error == null) s else s.copy(items = s.items + ChatItem.Notice(error, true))
    }

    private fun mapApproval(match: (Approval) -> Boolean, decision: Decision) = copy(items = items.map {
        if (it is ChatItem.Tool && it.approval?.decision == Decision.WAITING && match(it.approval))
            it.copy(approval = it.approval.copy(decision = decision)) else it
    })

    private fun stopUnfinished() = copy(items = items.map { if (it is ChatItem.Tool && it.result == null) it.copy(stopped = true) else it })

    private fun finishLive() = copy(items = items.map { if (it is ChatItem.Assistant && it.live) it.copy(live = false) else it })

    fun on(e: Event): ChatState = when (e) {
        is Event.Started -> copy(
            sessionId = e.sessionId, model = e.model, connected = true,
            mode = PermissionMode.of(e.mode) ?: mode,
            items = if (mode == PermissionMode.AUTO && PermissionMode.of(e.mode) == PermissionMode.ASK)
                items + ChatItem.Notice("Auto mode isn't available right now, so Claude will ask first.", false) else items,
        )
        is Event.ModeChanged -> copy(mode = PermissionMode.of(e.mode) ?: mode)
        is Event.TextDelta -> {
            val last = items.lastOrNull()
            if (last is ChatItem.Assistant && last.live) copy(items = items.dropLast(1) + last.copy(text = last.text + e.text))
            else copy(items = items + ChatItem.Assistant(e.text, true))
        }
        // The full text replaces whatever was streamed, so a lost fragment can't stick.
        is Event.AssistantText -> {
            val i = items.indexOfLast { it is ChatItem.Assistant && it.live }
            val done = ChatItem.Assistant(e.text, false)
            copy(items = if (i < 0) items + done else items.toMutableList().also { it[i] = done })
        }
        is Event.ToolUse ->
            if (items.any { it is ChatItem.Tool && it.id == e.id }) this
            else copy(items = finishLive().items + ChatItem.Tool(e.id, e.name, e.input))
        is Event.PermissionRequest -> {
            val a = Approval(e.requestId, e.input, e.description, Decision.WAITING)
            val i = items.indexOfLast { it is ChatItem.Tool && it.id == e.toolUseId }
            copy(items = if (i < 0) items + ChatItem.Tool(e.toolUseId ?: e.requestId, e.tool, e.input, a)
            else items.toMutableList().also { it[i] = (it[i] as ChatItem.Tool).copy(input = e.input, approval = a) })
        }
        is Event.PermissionCancelled -> decided(e.requestId, Decision.EXPIRED)
        is Event.ToolResult -> copy(items = items.map {
            if (it is ChatItem.Tool && it.id == e.toolUseId) it.copy(result = e.text, isError = e.isError, stopped = false) else it
        })
        is Event.TurnDone -> {
            val s = finishLive().mapApproval({ true }, Decision.EXPIRED).stopUnfinished().copy(busy = false, costUsd = e.costUsd ?: costUsd)
            if (stopAsked) s.copy(items = s.items + ChatItem.Notice("You stopped Claude.", false), stopAsked = false)
            else if (e.isError) s.copy(items = s.items + ChatItem.Notice(e.message ?: "Stopped (${e.subtype})", true)) else s
        }
        is Event.ControlResult -> if (e.error == null) copy(mode = PermissionMode.of(e.mode) ?: mode) else copy(items = items + ChatItem.Notice(e.error, true))
        is Event.UnsupportedRequest -> this
        // Claude Code adds kinds of messages all the time, and none of them is a problem for the person.
        is Event.Unknown, is Event.Models -> this
        Event.Ignored -> this
    }
}
