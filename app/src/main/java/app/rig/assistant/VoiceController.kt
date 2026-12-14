package app.rig.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.ToneGenerator
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.KeyEvent
import java.util.Locale

/**
 * Voice for Rig, built around Bluetooth audio glasses (Lucyd Armor or any headset):
 *  - a button press on the glasses (sent to the phone as a media button) wakes Rig,
 *  - Rig listens through the glasses' mic (Bluetooth SCO) with Android's speech recognizer,
 *  - and reads the answer back through the glasses' speakers with text-to-speech.
 * All methods must be called on the main thread.
 */
class VoiceController(
    private val ctx: Context,
    private val onButton: () -> Unit,
    private val onHeard: (String) -> Unit,
    private val onListening: (Boolean) -> Unit,
    private val onSpeaking: (Boolean) -> Unit,
    private val onProblem: (String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var session: MediaSession? = null
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var routedToHeadset = false
    private var lastButton = 0L
    private var utteranceId = 0

    var listening = false
        private set
    var speaking = false
        private set

    fun start() {
        tts = TextToSpeech(ctx) { status ->
            main.post {
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    tts?.language = Locale.US
                    tts?.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                }
            }
        }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) {
                main.post { doneSpeaking() }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) {
                main.post { doneSpeaking() }
            }

            override fun onStop(id: String?, interrupted: Boolean) {
                main.post { doneSpeaking() }
            }
        })

        val s = MediaSession(ctx, "Rig")
        s.setCallback(object : MediaSession.Callback() {
            override fun onMediaButtonEvent(intent: Intent): Boolean {
                val ev: KeyEvent? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
                }
                if (ev != null && ev.action == KeyEvent.ACTION_DOWN && ev.repeatCount == 0 &&
                    ev.keyCode in BUTTON_KEYS
                ) {
                    buttonPressed()
                }
                return true
            }

            // Some headsets arrive here instead of as raw key events.
            override fun onPlay() = buttonPressed()
            override fun onPause() = buttonPressed()
        })
        s.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE
                )
                .setState(PlaybackState.STATE_PLAYING, 0, 1f)
                .build()
        )
        s.isActive = true
        session = s
        claimMediaButton()
    }

    fun stop() {
        cancelListening()
        tts?.stop()
        tts?.shutdown()
        tts = null
        session?.release()
        session = null
    }

    private fun buttonPressed() {
        val now = SystemClock.uptimeMillis()
        if (now - lastButton < 600) return
        lastButton = now
        onButton()
    }

    /**
     * Android sends headset buttons to the app that played audio most recently.
     * Playing a moment of silence makes that Rig, so the glasses button reaches us.
     * If you then play music in another app, that app takes the button until Rig speaks again.
     */
    fun claimMediaButton() {
        try {
            val rate = 16000
            val samples = ShortArray(rate / 5)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(samples.size * 2)
                .build()
            track.write(samples, 0, samples.size)
            track.play()
            main.postDelayed({ runCatching { track.release() } }, 600)
        } catch (_: Exception) {
        }
    }

    // ---- listening ----

    fun hasMicPermission(): Boolean =
        ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun startListening() {
        if (listening) return
        if (!hasMicPermission()) {
            onProblem("I need the microphone. Open the Rig app, tap Start Rig and allow it.")
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
            onProblem("This phone has no speech recognizer. Install or update the Google app.")
            return
        }
        stopSpeaking()
        listening = true
        onListening(true)
        beep()
        routeToHeadsetMic()
        // Give the Bluetooth mic link a moment to come up before recording.
        main.postDelayed({ if (listening) beginRecognizer() }, if (routedToHeadset) 500L else 150L)
    }

    fun cancelListening() {
        if (!listening) return
        recognizer?.cancel()
        finishListening()
    }

    private fun beginRecognizer() {
        recognizer?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(ctx)
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onResults(results: Bundle?) {
                val text = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                finishListening()
                if (text.isNullOrEmpty()) onProblem("Didn't catch that.") else onHeard(text)
            }

            override fun onError(error: Int) {
                finishListening()
                onProblem(describe(error))
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
        recognizer = r
        try {
            r.startListening(intent)
        } catch (e: Exception) {
            finishListening()
            onProblem("Couldn't start listening: ${e.message}")
        }
    }

    private fun finishListening() {
        listening = false
        recognizer?.destroy()
        recognizer = null
        releaseHeadsetMic()
        onListening(false)
    }

    private fun describe(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Didn't hear anything."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "I'm not allowed to use the microphone."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "No signal for speech recognition."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer is busy. Try again."
        SpeechRecognizer.ERROR_AUDIO -> "Microphone problem."
        else -> "Speech error $error."
    }

    /** Use the glasses' microphone when they're connected; otherwise the phone's own mic. */
    private fun routeToHeadsetMic() {
        routedToHeadset = false
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                val dev = am.availableCommunicationDevices
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                if (dev != null) {
                    am.mode = AudioManager.MODE_IN_COMMUNICATION
                    routedToHeadset = am.setCommunicationDevice(dev)
                    if (!routedToHeadset) am.mode = AudioManager.MODE_NORMAL
                }
            } else {
                @Suppress("DEPRECATION")
                if (am.isBluetoothScoAvailableOffCall) {
                    am.mode = AudioManager.MODE_IN_COMMUNICATION
                    @Suppress("DEPRECATION")
                    am.startBluetoothSco()
                    @Suppress("DEPRECATION")
                    am.isBluetoothScoOn = true
                    routedToHeadset = true
                }
            }
        } catch (_: Exception) {
            routedToHeadset = false
        }
    }

    private fun releaseHeadsetMic() {
        if (!routedToHeadset) return
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                am.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                am.isBluetoothScoOn = false
                @Suppress("DEPRECATION")
                am.stopBluetoothSco()
            }
            am.mode = AudioManager.MODE_NORMAL
        } catch (_: Exception) {
        }
        routedToHeadset = false
    }

    private fun beep() {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_MUSIC, 70)
            tg.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
            main.postDelayed({ tg.release() }, 400)
        } catch (_: Exception) {
        }
    }

    // ---- speaking ----

    fun speak(text: String) {
        val engine = tts
        if (engine == null || !ttsReady) {
            claimMediaButton()
            return
        }
        val clean = text
            .replace(Regex("```[\\s\\S]*?```"), " (code is on screen) ")
            .replace(Regex("[*#`_>|]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(TextToSpeech.getMaxSpeechInputLength() - 100)
        if (clean.isEmpty()) return
        speaking = true
        onSpeaking(true)
        utteranceId++
        engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "rig-$utteranceId")
    }

    fun stopSpeaking() {
        if (!speaking) return
        tts?.stop()
        doneSpeaking()
    }

    private fun doneSpeaking() {
        if (!speaking) return
        speaking = false
        onSpeaking(false)
        claimMediaButton()
    }

    companion object {
        private val BUTTON_KEYS = setOf(
            KeyEvent.KEYCODE_HEADSETHOOK,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE,
        )
    }
}
