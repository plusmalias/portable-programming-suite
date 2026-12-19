package com.ppsuite.app

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ppsuite.core.Dictation

/**
 * Turns speech into text in the message box. It never sends a message or answers an approval.
 * Uses the phone's own recognizer when there is one, otherwise the phone's default speech service. Main thread only.
 */
class Voice(private val context: Context, private val onText: (String) -> Unit) {
    var listening by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    private var recognizer: SpeechRecognizer? = null
    private var before = ""
    private var stopping = false
    private var onDevice = Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    fun start(text: String) {
        error = null
        if (!onDevice && !SpeechRecognizer.isRecognitionAvailable(context)) { error = "This phone has no speech recognition. Try the microphone on your keyboard."; return }
        before = text; stopping = false; listening = true
        listen()
    }

    /** Finishes the sentence being spoken, then stops. A second call stops at once. */
    fun stop() { if (stopping) return cancel(); stopping = true; recognizer?.stopListening() }

    /** Stops now. Words already in the message box stay. */
    fun cancel() { listening = false; recognizer?.destroy(); recognizer = null }

    fun refused() { error = "To speak to Claude, allow the microphone for PP Suite in Android's settings." }

    private fun listen() {
        recognizer?.destroy()
        val r = if (onDevice && Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = r
        r.setRecognitionListener(Listener(r))
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            if (Build.VERSION.SDK_INT >= 33) putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, WORDS)
        })
    }

    private inner class Listener(private val mine: SpeechRecognizer) : RecognitionListener {
        private val current get() = listening && recognizer === mine
        private fun heard(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

        override fun onPartialResults(b: Bundle?) { if (current) heard(b).let { if (it.isNotBlank()) onText(Dictation.join(before, it)) } }

        override fun onResults(b: Bundle?) {
            if (!current) return
            before = Dictation.join(before, heard(b))
            onText(before)
            // One sentence is done. Keep going until the person stops or goes quiet.
            if (stopping) cancel() else listen()
        }

        override fun onError(code: Int) {
            if (!current) return
            when {
                // Codes 12 and 13: the phone's own recognizer doesn't have this language.
                onDevice && (code == 12 || code == 13) && SpeechRecognizer.isRecognitionAvailable(context) -> { onDevice = false; if (stopping) cancel() else listen(); return }
                stopping || code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {}
                code == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> refused()
                code == SpeechRecognizer.ERROR_NETWORK || code == SpeechRecognizer.ERROR_NETWORK_TIMEOUT || code == SpeechRecognizer.ERROR_SERVER -> error = "Speech recognition needs the internet right now. Try again when you're connected."
                code == 12 || code == 13 -> error = "Speech recognition isn't set up for your language on this phone."
                else -> error = "Speech recognition stopped (error $code). Tap the microphone to try again."
            }
            cancel()
        }

        override fun onReadyForSpeech(b: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(v: Float) {}
        override fun onBufferReceived(b: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(t: Int, b: Bundle?) {}
    }

    private companion object {
        /** Hints, so "get commit" and "jason" come out as code words. */
        val WORDS = arrayListOf("Claude", "git", "git commit", "git push", "GitHub", "npm", "npm install", "Node", "Python", "JavaScript", "TypeScript",
            "Kotlin", "JSON", "HTML", "CSS", "API", "README", "regex", "async", "refactor", "repo", "localhost", "SQLite", "bash")
    }
}
