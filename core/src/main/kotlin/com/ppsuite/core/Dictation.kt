package com.ppsuite.core

object Dictation {
    /** Adds spoken words after what is already typed. */
    fun join(before: String, spoken: String): String {
        val s = spoken.trim()
        return when {
            s.isEmpty() -> before
            before.isEmpty() || before.last().isWhitespace() -> before + s
            else -> "$before $s"
        }
    }
}
