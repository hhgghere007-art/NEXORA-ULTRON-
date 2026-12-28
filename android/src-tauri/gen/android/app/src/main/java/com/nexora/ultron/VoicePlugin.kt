package com.nexora.ultron

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import android.webkit.WebView
import androidx.activity.result.ActivityResult
import app.tauri.annotation.ActivityCallback
import app.tauri.PermissionState
import app.tauri.annotation.Command
import app.tauri.annotation.InvokeArg
import app.tauri.annotation.Permission
import app.tauri.annotation.PermissionCallback
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@InvokeArg
class ListenArgs {
    var lang: String = "en-US"
}

@InvokeArg
class SpeakArgs {
    var text: String = ""
    var lang: String = "en-US"
}

@InvokeArg
class QrArgs {
    var gray: String = "" // base64, one brightness byte per pixel
    var width: Int = 0
}

/**
 * The phone's own ears and voice for the Ultron HUD (Android's WebView has no
 * Web Speech API). listen: one sentence via SpeechRecognizer. speak: Android
 * TextToSpeech, resolved when the sentence finishes. stop: cut both off.
 * qr: the text of a QR code in one camera picture (Android's web BarcodeDetector
 * needs a Google module many phones lack, and then silently finds nothing).
 * Nothing here talks to the network itself; Android's recognizer may.
 */
@TauriPlugin(
    permissions = [Permission(strings = [Manifest.permission.RECORD_AUDIO], alias = "microphone")]
)
class VoicePlugin(private val activity: Activity) : Plugin(activity) {
    private var recognizer: SpeechRecognizer? = null
    private var pending: Invoke? = null // the listen call still waiting for a sentence
    private var retries = 0 // passing errors in a row, without an answer in between
    private var silent = 0 // listens in a row that ended with no words
    private var spoke = false // the recognizer noticed speech in this listen
    private var popup = false // our own listening failed: use the speech service's own window
    private var round = 0 // which listen a waiting timer belongs to
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val speaking = ConcurrentHashMap<String, Invoke>()

    override fun load(webView: WebView) {
        tts = TextToSpeech(activity) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String) {}
                override fun onDone(id: String) { speaking.remove(id)?.resolve() }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String) { speaking.remove(id)?.resolve() }
                override fun onStop(id: String, interrupted: Boolean) { speaking.remove(id)?.resolve() }
            })
        }
    }

    @Command
    fun listen(invoke: Invoke) {
        if (getPermissionState("microphone") != PermissionState.GRANTED) {
            requestPermissionForAlias("microphone", invoke, "micAnswered")
            return
        }
        startListening(invoke)
    }

    @PermissionCallback
    private fun micAnswered(invoke: Invoke) {
        if (getPermissionState("microphone") == PermissionState.GRANTED) startListening(invoke)
        else invoke.reject("Microphone permission denied")
    }

    private fun startListening(invoke: Invoke) {
        val args = invoke.parseArgs(ListenArgs::class.java)
        activity.runOnUiThread {
            if (popup) return@runOnUiThread openPopup(invoke, args.lang)
            if (!SpeechRecognizer.isRecognitionAvailable(activity)) {
                invoke.reject("This phone has no speech recognizer")
                return@runOnUiThread
            }
            if (pending != null) {
                drop() // a cancelled session can still report to the next one's listener
                answer(pending, "") // a newer listen replaces it
                pending = invoke
                Handler(Looper.getMainLooper()).postDelayed({ begin(invoke, args.lang) }, 300)
                return@runOnUiThread
            }
            pending = invoke
            begin(invoke, args.lang)
        }
    }

    /** Resolve a waiting listen once with what was heard ("" means listen again). */
    private fun answer(invoke: Invoke?, text: String) {
        if (invoke == null || pending !== invoke) return
        pending = null
        retries = 0
        val out = JSObject()
        out.put("text", text)
        invoke.resolve(out)
    }

    private fun drop() {
        recognizer?.destroy()
        recognizer = null
    }

    private fun speechIntent(lang: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
    }

    /**
     * The speech service's own window, as other apps use it. It hears on phones where listening
     * inside the app gets nothing. Closing it switches the mic off.
     */
    private fun openPopup(invoke: Invoke, lang: String) {
        try {
            startActivityForResult(invoke, speechIntent(lang), "popupAnswered")
        } catch (_: Exception) {
            invoke.reject("This phone's speech service has no voice window. Update the Google app and try again.")
        }
    }

    @ActivityCallback
    private fun popupAnswered(invoke: Invoke, result: ActivityResult) {
        val words = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (words.isNullOrEmpty()) return invoke.reject("Voice window closed. Tap the core to talk again.")
        val out = JSObject()
        out.put("text", words)
        invoke.resolve(out)
    }

    private fun switchToPopup(invoke: Invoke, lang: String) {
        if (pending !== invoke) return
        pending = null
        retries = 0
        silent = 0
        popup = true
        drop()
        openPopup(invoke, lang)
    }

    /** No words. Silence is normal; the second time in a row, try the service's own window. */
    private fun nothing(invoke: Invoke, lang: String) {
        if (pending !== invoke) return
        if (++silent >= 2) switchToPopup(invoke, lang) else answer(invoke, "")
    }

    private fun fail(invoke: Invoke, error: Int) {
        if (pending !== invoke) return
        pending = null
        retries = 0
        invoke.reject(when (error) {
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED, SpeechRecognizer.ERROR_SERVER -> "Your phone's speech service isn't answering. Tap the core to try again."
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Your phone's speech service can't reach the internet. Check your connection and tap the core to try again."
            else -> "Speech recognizer error $error"
        })
    }

    // One recognizer, reused. Destroying and re-binding it for every sentence makes some
    // phones' recognition service drop the connection: error 11, ERROR_SERVER_DISCONNECTED.
    private fun begin(invoke: Invoke, lang: String) {
        if (pending !== invoke) return // stopped or replaced while waiting to retry
        spoke = false
        val mine = ++round
        var ready = false
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(activity).also { recognizer = it }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle) {
                if (pending !== invoke || recognizer !== r) return
                val words = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""
                if (words.isEmpty()) return nothing(invoke, lang)
                silent = 0
                answer(invoke, words)
            }
            override fun onError(error: Int) {
                // A dropped recognizer may send more errors after its first: those are not about the new one.
                if (pending !== invoke || recognizer !== r) return
                when (error) {
                    // silence or nothing matched: just listen again
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> nothing(invoke, lang)
                    // Stuck: listening again at once on the same recognizer can fail the same way for
                    // ever, with the mic shown as on. Start over with a new one, after a moment.
                    SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                        drop()
                        if (++retries <= 3) Handler(Looper.getMainLooper()).postDelayed({ begin(invoke, lang) }, 700L * retries)
                        else switchToPopup(invoke, lang)
                    }
                    // Passing trouble: a weak mobile signal, a busy service, or the recognition service
                    // going away (seen on an Honor and a Pixel 11, also while nobody speaks). Try a few
                    // times, slower each time, before the mic goes off.
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                    SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_AUDIO,
                    SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> {
                        // A lost service needs a fresh recognizer; a new connection made while the
                        // old one still closes is dropped with it, hence the wait.
                        if (error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED) {
                            recognizer?.destroy()
                            recognizer = null
                        }
                        if (++retries <= 3) {
                            Handler(Looper.getMainLooper()).postDelayed({ begin(invoke, lang) }, 1_000L * retries)
                        } else switchToPopup(invoke, lang)
                    }
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> fail(invoke, error)
                    else -> switchToPopup(invoke, lang)
                }
            }
            override fun onReadyForSpeech(params: Bundle?) { ready = true }
            override fun onBeginningOfSpeech() { spoke = true }
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        r.startListening(speechIntent(lang).putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false))
        // Some services take the mic and then never answer at all.
        val timer = Handler(Looper.getMainLooper())
        timer.postDelayed({ if (mine == round && !ready) switchToPopup(invoke, lang) }, 6_000)
        timer.postDelayed({ if (mine == round) switchToPopup(invoke, lang) }, 30_000)
    }

    @Command
    fun speak(invoke: Invoke) {
        val args = invoke.parseArgs(SpeakArgs::class.java)
        val t = tts
        if (t == null || !ttsReady) {
            invoke.reject("Text-to-speech is not ready")
            return
        }
        t.language = Locale.forLanguageTag(args.lang)
        val id = UUID.randomUUID().toString()
        speaking[id] = invoke
        t.speak(args.text, TextToSpeech.QUEUE_ADD, null, id)
    }

    @Command
    fun stop(invoke: Invoke) {
        activity.runOnUiThread {
            recognizer?.cancel()
            answer(pending, "") // the page stops waiting too
        }
        tts?.stop()
        speaking.values.forEach { it.resolve() }
        speaking.clear()
        invoke.resolve()
    }

    @Command
    fun qr(invoke: Invoke) {
        val args = invoke.parseArgs(QrArgs::class.java)
        val gray = Base64.decode(args.gray, Base64.DEFAULT)
        val w = args.width
        if (w <= 0 || gray.size < w || gray.size > 4_000_000) return invoke.reject("Bad picture")
        val h = gray.size / w
        val out = JSObject()
        val picture = PlanarYUVLuminanceSource(gray, w, h, 0, 0, w, h, false)
        out.put("text", try {
            QRCodeReader().decode(BinaryBitmap(HybridBinarizer(picture))).text
        } catch (_: ReaderException) {
            "" // no code in this picture
        })
        invoke.resolve(out)
    }

    override fun onDestroy() {
        recognizer?.destroy()
        tts?.shutdown()
        super.onDestroy()
    }
}
