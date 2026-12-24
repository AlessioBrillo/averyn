package dev.averyn.android

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import dev.averyn.client.CueLanguage
import java.util.Locale

/**
 * Says the voice cues over whatever is playing (TDD-0022 V3, V6). The engine starts with the first sentence and ends
 * with [close]. Used on the main thread only; nothing here throws into the recording. [onNoVoice] is called when the
 * phone has no voice for the language, [onSilenced] with true when the phone did not let a sentence be heard and with
 * false when it did.
 */
internal class VoiceCues(
    private val context: Context,
    private val onNoVoice: () -> Unit,
    private val onSilenced: (Boolean) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes =
        AudioAttributes
            .Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    private val focus =
        AudioFocusRequest
            .Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes)
            .build()

    private var engine: TextToSpeech? = null
    private var ready = false

    /** Sentences that wait for the engine to start: the first cue is late, not lost. */
    private val waiting = mutableListOf<Pair<String, CueLanguage>>()
    private var speaking = 0

    fun say(
        sentence: String,
        language: CueLanguage,
    ) = guarded {
        if (ready) {
            speak(sentence, language)
        } else {
            waiting += sentence to language
            if (engine == null) start()
        }
    }

    private fun start() {
        lateinit var created: TextToSpeech
        created =
            TextToSpeech(context) { status ->
                main.post {
                    if (engine !== created) return@post // closed meanwhile
                    if (status == TextToSpeech.SUCCESS) {
                        ready = true
                        val late = waiting.toList()
                        waiting.clear()
                        late.forEach { (sentence, language) -> guarded { speak(sentence, language) } }
                    } else {
                        close() // the next cue tries again
                        onNoVoice()
                    }
                }
            }
        engine = created
        created.setAudioAttributes(attributes)
        created.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit

                override fun onDone(id: String?) = ended(created)

                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) = ended(created)

                override fun onStop(
                    id: String?,
                    interrupted: Boolean,
                ) = ended(created)
            },
        )
    }

    private fun speak(
        sentence: String,
        language: CueLanguage,
    ) {
        val engine = engine ?: return
        if (engine.setLanguage(Locale.forLanguageTag(language.tag)) < TextToSpeech.LANG_AVAILABLE) return onNoVoice()
        // Refused during a call, and from Android 17 to a service the system restarted while the app was not in front:
        // what is said then nobody hears.
        val heard = speaking > 0 || audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        onSilenced(!heard)
        if (!heard) return
        speaking++
        if (engine.speak(sentence, TextToSpeech.QUEUE_ADD, null, "cue") != TextToSpeech.SUCCESS) ended(engine)
    }

    /** The music comes back after the last sentence of the queue. */
    private fun ended(of: TextToSpeech) {
        main.post {
            if (engine !== of || speaking == 0) return@post
            speaking--
            if (speaking == 0) audio.abandonAudioFocusRequest(focus)
        }
    }

    fun close() {
        val old = engine ?: return
        engine = null
        ready = false
        speaking = 0
        waiting.clear()
        guarded { old.shutdown() }
        audio.abandonAudioFocusRequest(focus)
    }

    private inline fun guarded(block: () -> Unit) {
        try {
            block()
        } catch (e: RuntimeException) {
            Log.w("Averyn", "voice cue failed: ${e.javaClass.simpleName}") // the class only, never the sentence
        }
    }
}
