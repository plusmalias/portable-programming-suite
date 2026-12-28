package com.ppsuite.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.BufferedWriter
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger

/**
 * One running Claude Code chat process. [run] blocks reading its output until it ends;
 * the other calls are safe from any thread but write to a pipe, so keep them off the UI thread.
 */
class ClaudeSession(
    private val output: InputStream,
    input: OutputStream,
    initial: ChatState = ChatState(),
    private val onEvent: (Event) -> Unit = {},
) {
    private val writer: BufferedWriter = input.bufferedWriter()
    private val counter = AtomicInteger()
    private val _state = MutableStateFlow(initial.copy(connected = true))
    val state: StateFlow<ChatState> = _state

    fun run() {
        val error = try {
            write(Protocol.initialize(nextId()))
            output.bufferedReader().forEachLine { line -> Protocol.parse(line).forEach(::handle) }
            null
        } catch (e: java.io.IOException) {
            "Connection to Claude Code was lost."
        }
        _state.update { it.disconnected(error ?: if (it.busy) "Claude Code stopped before finishing." else null) }
    }

    private fun handle(e: Event) {
        if (e is Event.UnsupportedRequest) write(Protocol.unsupported(e.requestId, e.subtype))
        // First, so a file can be read as it was before the change that is about to happen.
        onEvent(e)
        _state.update { it.on(e) }
    }

    fun send(text: String, pictures: List<Picture> = emptyList()) {
        _state.update { it.sent(text, pictures.size) }
        write(Protocol.userMessage(text, pictures))
    }

    /** Returns false if the question was already answered, withdrawn or expired. */
    fun answer(requestId: String, allow: Boolean, message: String = "", input: JsonInput? = null): Boolean {
        var approval: Approval? = null
        // Claim the question first so a double tap can't send two answers.
        _state.update { s ->
            approval = s.pending.firstOrNull { it.approval?.requestId == requestId }?.approval
            if (approval == null) s else s.decided(requestId, if (allow) Decision.ALLOWED else Decision.DENIED)
        }
        val a = approval ?: return false
        write(if (allow) Protocol.allow(requestId, input ?: a.input) else Protocol.deny(requestId, message))
        return true
    }

    fun interrupt() {
        _state.update { if (it.busy) it.copy(stopAsked = true) else it }
        write(Protocol.interrupt(nextId()))
    }

    /** The mode shown only changes once Claude Code confirms it, so it can't claim to ask first when it doesn't. */
    fun setMode(mode: PermissionMode) = write(Protocol.setMode(nextId(), mode))

    fun setModel(model: String?) = write(Protocol.setModel(nextId(), model))

    /** Ends the chat process by closing its input. */
    fun close() { synchronized(writer) { runCatching { writer.close() } } }

    private fun nextId() = "req_${counter.incrementAndGet()}"

    private fun write(line: String) = synchronized(writer) { writer.write(line); writer.write("\n"); writer.flush() }
}

typealias JsonInput = kotlinx.serialization.json.JsonObject
