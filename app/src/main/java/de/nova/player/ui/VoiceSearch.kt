package de.nova.player.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.Locale

/** State of the voice input in the search field. */
data class VoiceSearchUi(
    /** False when the device has no speech service. The button stays hidden then. */
    val available: Boolean,
    val listening: Boolean,
    val toggle: () -> Unit,
    /** Ends listening without a result, e.g. when the user searches by hand. */
    val cancel: () -> Unit
)

/** Text cleanup and error texts of the voice search, without Android views. */
object VoiceSearchLogic {
    private val SPACES = Regex("""\s+""")

    /** Trims the spoken text and drops sentence punctuation at the end. */
    fun clean(text: String): String =
        text.trim()
            .trimEnd('.', ',', '!', '?', ';', ':')
            .replace(SPACES, " ")
            .trim()

    /** A short text for the user for a speech recognizer error code. */
    fun errorText(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_NO_MATCH,
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Nichts erkannt."
        SpeechRecognizer.ERROR_NETWORK,
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
        SpeechRecognizer.ERROR_SERVER -> "Sprachsuche braucht eine Verbindung."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Mikrofon-Berechtigung fehlt."
        SpeechRecognizer.ERROR_AUDIO -> "Mikrofon nicht verfügbar."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Sprachsuche ist gerade belegt."
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Sprachsuche nicht verfügbar."
        else -> "Sprachsuche fehlgeschlagen."
    }
}

/**
 * Voice input for the search field. It listens in the app through the speech
 * service of the device, so no system dialog opens. Partial text shows in the
 * field right away; the final text starts the search.
 */
@Composable
fun rememberVoiceSearch(
    onText: (String) -> Unit,
    onSearch: (String) -> Unit
): VoiceSearchUi {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var listening by remember { mutableStateOf(false) }
    // The callbacks of the controller live longer than one composition.
    val currentText = rememberUpdatedState(onText)
    val currentSearch = rememberUpdatedState(onSearch)
    val controller = remember(context) {
        VoiceSearchController(
            context = context.applicationContext,
            onListening = { listening = it },
            onPartial = { text -> currentText.value(text) },
            onResult = { text ->
                currentText.value(text)
                currentSearch.value(text)
            }
        )
    }
    val available = remember(controller) { controller.isAvailable() }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            // The app may have left the screen while the dialog was open.
            // The result arrives after onStart, before onResume.
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                controller.start()
            }
        } else {
            Toast.makeText(
                context,
                "Mikrofon-Berechtigung fehlt. In den App-Einstellungen erlauben.",
                Toast.LENGTH_SHORT
            ).show()
        }
    }
    DisposableEffect(controller, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            // Not on ON_PAUSE: the permission dialog pauses the activity.
            if (event == Lifecycle.Event.ON_STOP) controller.stop()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            controller.stop()
        }
    }
    return VoiceSearchUi(
        available = available,
        listening = listening,
        toggle = {
            if (controller.isListening) {
                controller.stop()
            } else {
                keyboard?.hide()
                if (
                    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                ) {
                    controller.start()
                } else {
                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
        },
        cancel = { controller.stop() }
    )
}

/**
 * Listens through the speech service of the device. No system dialog opens;
 * the spoken text goes straight into the search field.
 */
private class VoiceSearchController(
    private val context: Context,
    private val onListening: (Boolean) -> Unit,
    private val onPartial: (String) -> Unit,
    private val onResult: (String) -> Unit
) {
    private var recognizer: SpeechRecognizer? = null

    val isListening: Boolean get() = recognizer != null

    fun isAvailable(): Boolean =
        runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)

    fun start() {
        stop()
        val created = runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
        if (created == null) {
            toast("Sprachsuche nicht verfügbar.")
            return
        }
        recognizer = created
        val started = runCatching {
            created.setRecognitionListener(listener(created))
            created.startListening(recognitionIntent())
        }.isSuccess
        if (!started) {
            stop()
            toast("Sprachsuche nicht verfügbar.")
            return
        }
        // A synchronous error may already have stopped the recognizer.
        if (recognizer === created) onListening(true)
    }

    fun stop() {
        val current = recognizer ?: return
        // Clear the reference first: an old recognizer must not write into
        // the field or start a search any more while it shuts down.
        recognizer = null
        runCatching { current.stopListening() }
        runCatching { current.cancel() }
        runCatching { current.destroy() }
        onListening(false)
    }

    private fun recognitionIntent(): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }

    private fun listener(r: SpeechRecognizer) = object : RecognitionListener {
        private fun isCurrent(): Boolean = recognizer === r

        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            if (!isCurrent()) return
            val text = firstText(partialResults)?.trim().orEmpty()
            if (text.isNotEmpty()) onPartial(text)
        }

        override fun onResults(results: Bundle?) {
            if (!isCurrent()) return
            val text = firstText(results)
            stop()
            val clean = text?.let { VoiceSearchLogic.clean(it) }.orEmpty()
            if (clean.isNotEmpty()) {
                onResult(clean)
            } else {
                toast("Nichts erkannt.")
            }
        }

        override fun onError(error: Int) {
            if (!isCurrent()) return
            stop()
            toast(VoiceSearchLogic.errorText(error))
        }
    }

    private fun firstText(bundle: Bundle?): String? =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull { it.isNotBlank() }

    private fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }
}
