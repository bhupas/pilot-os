package dev.omalauncher.ui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/**
 * The languages the user speaks, as the phone knows them: its languages in settings, then its keyboards', one tag per
 * language ("en-US", "ne-NP"). Speech listens for all of them, not only the first.
 */
internal fun spokenLanguages(context: Context): List<String> {
    val system = android.os.LocaleList.getDefault().let { l -> (0 until l.size()).map { l[it] } }
    val keyboards =
        runCatching {
            val imm = context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            imm.enabledInputMethodList.flatMap { imm.getEnabledInputMethodSubtypeList(it, true) }.mapNotNull { sub -> sub.languageTag.takeIf { it.isNotBlank() }?.let(Locale::forLanguageTag) }
        }.getOrDefault(emptyList())
    return (system + keyboards).filter { it.language.isNotBlank() }.map { Locale(it.language, it.country).toLanguageTag() }.distinctBy { it.substringBefore('-') }
}

/** The language voice listens for, picked in the chat's settings; null listens for all the user's. */
internal object VoiceLanguage {
    private const val KEY = "voice_language"

    private fun prefs(context: Context) = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    fun get(context: Context) = prefs(context).getString(KEY, null)?.takeIf { it.isNotBlank() }

    fun set(
        context: Context,
        tag: String?,
    ) = prefs(context).edit().putString(KEY, tag.orEmpty()).apply()
}

/** When replies are read aloud: when the user spoke the message (as assistants do), always, or never. Saved by name. */
internal enum class VoiceReplies(
    val label: String,
) {
    Spoken("When I speak"),
    Always("Always"),
    Never("Never"),
    ;

    companion object {
        private const val KEY = "voice_replies"

        fun get(context: Context) = entries.firstOrNull { it.name == context.getSharedPreferences("launcher", Context.MODE_PRIVATE).getString(KEY, null) } ?: Spoken

        fun set(
            context: Context,
            value: VoiceReplies,
        ) = context.getSharedPreferences("launcher", Context.MODE_PRIVATE).edit().putString(KEY, value.name).apply()
    }
}

/**
 * Replies read aloud, as an assistant answers when it's spoken to: Android's own text-to-speech, in the language the
 * user spoke (or the one picked for voice), as far as the phone has a voice for it. Main thread.
 */
internal object Voice {
    private var tts: android.speech.tts.TextToSpeech? = null
    private var ready = false
    private var waiting: Triple<String, String?, String>? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    /** What's being read now, by the id it was read under (a reply's), so its button can stop it; null when quiet. */
    var speaking by mutableStateOf<String?>(null)
        private set

    /** Reads [text] in [language] (a tag; null for the phone's) as [id], instead of anything being read. */
    fun say(
        context: Context,
        text: String,
        language: String?,
        id: String = "reply",
    ) {
        if (text.isBlank()) return
        if (tts == null) {
            tts =
                android.speech.tts.TextToSpeech(context.applicationContext) { status ->
                    ready = status == android.speech.tts.TextToSpeech.SUCCESS
                    waiting?.let { (t, l, i) ->
                        waiting = null
                        if (ready) speak(t, l, i)
                    }
                }.apply {
                    setOnUtteranceProgressListener(
                        object : android.speech.tts.UtteranceProgressListener() {
                            override fun onStart(utterance: String?) = main.post { speaking = utterance }.let {}

                            override fun onDone(utterance: String?) = quiet(utterance)

                            @Deprecated("Deprecated in Java")
                            override fun onError(utterance: String?) = quiet(utterance)

                            override fun onStop(
                                utterance: String?,
                                interrupted: Boolean,
                            ) = quiet(utterance)
                        },
                    )
                }
        }
        if (ready) speak(text, language, id) else waiting = Triple(text, language, id)
        idle()
    }

    /** [utterance] ended, any way: quiet unless another took its place. From the engine's thread. */
    private fun quiet(utterance: String?) {
        main.post {
            if (speaking == utterance) speaking = null
            idle()
        }
    }

    /**
     * Lets the engine go a while after the last reading: it's another app's process, often over 100 MB, which stays
     * bound for as long as it's held. The next reading starts it again.
     */
    private val release =
        Runnable {
            if (speaking != null || waiting != null) return@Runnable
            tts?.shutdown()
            tts = null
            ready = false
        }

    private fun idle() {
        main.removeCallbacks(release)
        main.postDelayed(release, IDLE_MS)
    }

    private fun speak(
        text: String,
        language: String?,
        id: String,
    ) {
        val t = tts ?: return
        val locale = language?.takeIf { it.isNotBlank() }?.let(Locale::forLanguageTag) ?: Locale.getDefault()
        if (t.isLanguageAvailable(locale) >= android.speech.tts.TextToSpeech.LANG_AVAILABLE) t.language = locale
        // A long answer is read in part, as assistants do; the rest is on the screen.
        t.speak(text.take(MAX_SPOKEN), android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, id)
    }

    /** Stops reading: the user speaks or sends again, or taps stop. */
    fun stop() {
        waiting = null
        tts?.stop()
        speaking = null
    }

    private const val MAX_SPOKEN = 1500
    private const val IDLE_MS = 60_000L
}

/**
 * Android speech recognition for the prompt bar. The guest has no microphone,
 * so speech becomes text here and only text reaches Linux. Prefers the
 * on-device recognizer (offline, fast) and falls back to the regular one when
 * it has no model for the language. Main thread only, like SpeechRecognizer.
 */
class Speech(
    private val context: Context,
) {
    var listening by mutableStateOf(false)
        private set

    /** What's been recognized so far: finished segments plus the current partial result. */
    var text by mutableStateOf("")
        private set

    /** Input loudness, 0..1. */
    var level by mutableFloatStateOf(0f)
        private set

    /** Why recognition failed; the UI clears it once shown. */
    var error by mutableStateOf<String?>(null)

    private var recognizer: SpeechRecognizer? = null
    private var onDevice = true
    private var finished = ""
    private var onDone: ((String) -> Unit)? = null

    /** While held, pauses don't end recognition: a new segment starts until [stop]. */
    private var held = false

    private val onDeviceAvailable get() = Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    val available get() = onDeviceAvailable || SpeechRecognizer.isRecognitionAvailable(context)

    /**
     * Starts listening; [onDone] gets the full text (maybe empty) once recognition ends.
     * With [hold], it keeps listening across pauses until [stop].
     */
    fun start(
        hold: Boolean,
        onDone: (String) -> Unit,
    ) {
        cancel()
        error = null
        if (!available) {
            error = "No speech recognition on this phone"
            return
        }
        held = hold
        this.onDone = onDone
        finished = ""
        text = ""
        listening = true
        // The user speaks: whatever was being read aloud stops.
        Voice.stop()
        heardLanguage = null
        // The language picked in the chat's settings, or every one the user speaks; a new pick is looked up again.
        val picked = VoiceLanguage.get(context)
        if (picked != forced) language = null
        forced = picked
        spoken = spokenLanguages(context)
        listen()
    }

    /** Ends recognition now; the text so far goes to onDone. */
    fun stop() {
        held = false
        recognizer?.stopListening() ?: finish()
    }

    /** Ends recognition without calling onDone. */
    fun cancel() {
        held = false
        onDone = null
        recognizer?.destroy()
        recognizer = null
        listening = false
        level = 0f
    }

    /**
     * The language to recognize: the phone's, or the closest one the recognizer
     * has a model for. Recognizers only know common language-region pairs, so a
     * phone set to English (Germany) needs en-US or en-GB instead. Null until checked.
     */
    private var language: String? = null

    /** The language the recognizer heard (Android 14 on, telling them apart), for the reply to be read in. */
    var heardLanguage: String? = null
        private set

    /** The language picked to listen for (null: all of [spoken]), and the user's languages, as of [start]. */
    private var forced: String? = null
    private var spoken: List<String> = emptyList()

    private fun listen() {
        recognizer?.destroy()
        val r =
            if (onDevice && onDeviceAvailable) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context)
            }
        recognizer = r
        r.setRecognitionListener(Listener(r))
        if (language != null || Build.VERSION.SDK_INT < 33) return begin(r)
        // Some recognizers answer the check twice (an error, then the result): it starts listening once, as a second
        // start fails the whole thing ("listening is in progress").
        var started = false
        guarded {
            r.checkRecognitionSupport(
                intent(),
                context.mainExecutor,
                object : RecognitionSupportCallback {
                    override fun onSupportResult(support: RecognitionSupport) {
                        if (r !== recognizer || started) return
                        started = true
                        language = closestLanguage(support)
                        Log.i(TAG, "recognizing ${language ?: "the default language"}")
                        begin(r)
                    }

                    override fun onError(error: Int) {
                        if (r !== recognizer || started) return
                        started = true
                        begin(r)
                    }
                },
            )
        }
    }

    private fun begin(r: SpeechRecognizer) = guarded { r.startListening(intent()) }

    /**
     * Runs [call] on the recognizer. The phone's default one can be another app's that won't let
     * others bind to it (ChatGPT's voice assistant): that throws instead of reporting an error.
     */
    private fun guarded(call: () -> Unit) {
        try {
            call()
        } catch (e: SecurityException) {
            Log.w(TAG, "the speech recognizer refused", e)
            if (text.isBlank()) error = "The phone's speech recognizer doesn't let other apps use it"
            finish()
        }
    }

    private fun intent() =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            .apply {
                language?.let { putExtra(RecognizerIntent.EXTRA_LANGUAGE, it) }
                // Any of the user's languages, told apart as they speak and switched between, where the recognizer can
                // (Android 14 on), rather than everything heard as the phone's first language.
                if (forced == null && spoken.size > 1 && Build.VERSION.SDK_INT >= 34) {
                    putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                    putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, ArrayList(spoken))
                    putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
                    putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, ArrayList(spoken))
                }
            }

    /**
     * The phone's language-region if supported, else the same language in another
     * region: installed models first, then the language's home region (de-DE),
     * then en-US style defaults, then any.
     */
    @androidx.annotation.RequiresApi(33)
    private fun closestLanguage(support: RecognitionSupport): String? {
        val locale = forced?.let(Locale::forLanguageTag) ?: Locale.getDefault()
        val wanted = Locale(locale.language, locale.country).toLanguageTag()
        val pools =
            if (onDevice) {
                listOf(support.installedOnDeviceLanguages, support.supportedOnDeviceLanguages, support.onlineLanguages)
            } else {
                listOf(support.onlineLanguages, support.installedOnDeviceLanguages, support.supportedOnDeviceLanguages)
            }
        pools.flatten().firstOrNull { it.equals(wanted, ignoreCase = true) }?.let { return it }
        val home = "${locale.language}-${locale.language}"
        for (pool in pools) {
            val same = pool.filter { it.substringBefore('-').equals(locale.language, ignoreCase = true) }
            same
                .minByOrNull {
                    when {
                        it.equals(home, ignoreCase = true) -> 0
                        it.endsWith("-US", ignoreCase = true) -> 1
                        else -> 2
                    }
                }?.let { return it }
        }
        return null
    }

    private fun finish() {
        recognizer?.destroy()
        recognizer = null
        listening = false
        level = 0f
        val done = onDone
        onDone = null
        done?.invoke(text.trim())
    }

    private fun join(
        a: String,
        b: String,
    ) = listOf(a, b).filter { it.isNotBlank() }.joinToString(" ") { it.trim() }

    private fun Bundle.best() = getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

    /** Listens to one recognizer; callbacks from one that's been replaced are ignored. */
    private inner class Listener(
        private val r: SpeechRecognizer,
    ) : RecognitionListener {
        private val current get() = r === recognizer

        override fun onPartialResults(partial: Bundle) {
            if (current) text = join(finished, partial.best())
        }

        override fun onLanguageDetection(results: Bundle) {
            if (current && Build.VERSION.SDK_INT >= 34) results.getString(SpeechRecognizer.DETECTED_LANGUAGE)?.let { heardLanguage = it }
        }

        override fun onResults(results: Bundle) {
            if (!current) return
            finished = join(finished, results.best())
            text = finished
            if (held) listen() else finish()
        }

        override fun onError(code: Int) {
            if (!current) return
            when (code) {
                // Silence or nothing understood: fine while the button is held.
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> if (held) listen() else finish()
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                    if (onDevice) {
                        Log.i(TAG, "no on-device model for this language, using the regular recognizer")
                        onDevice = false
                        // The regular recognizer may know other languages than the on-device one.
                        language = null
                        listen()
                    } else {
                        fail("Speech isn't available in this language")
                    }
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> fail("Needs the microphone")
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> fail("Needs a connection")
                else -> fail("Didn't catch that").also { Log.w(TAG, "speech recognition failed ($code)") }
            }
        }

        private fun fail(message: String) {
            Log.w(TAG, message)
            // Keep what was already recognized; the error is only worth showing when there's nothing.
            if (text.isBlank()) error = message
            finish()
        }

        override fun onRmsChanged(rmsdB: Float) {
            if (current) level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
        }

        override fun onReadyForSpeech(params: Bundle?) {}

        override fun onBeginningOfSpeech() {}

        override fun onBufferReceived(buffer: ByteArray?) {}

        override fun onEndOfSpeech() {}

        override fun onEvent(
            eventType: Int,
            params: Bundle?,
        ) {}
    }

    companion object {
        private const val TAG = "speech"
    }
}
