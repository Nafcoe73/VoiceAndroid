package pt.sinergias.vozauto

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.View
import android.widget.Button
import android.widget.TextView

/**
 * Janela pequena: ouve um comando em pt-PT, interpreta-o e entrega-o ao AutomationService.
 * Abre-se pelo ícone da app (botão "Falar") ou pelo botão de acessibilidade.
 */
class VoiceActivity : Activity(), RecognitionListener {

    private var recognizer: SpeechRecognizer? = null
    private lateinit var status: TextView
    private lateinit var retry: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_voice)
        status = findViewById(R.id.status)
        retry = findViewById(R.id.retry)
        retry.setOnClickListener { startListening() }
        findViewById<Button>(R.id.cancel).setOnClickListener { finish() }

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
        } else {
            startListening()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            startListening()
        } else {
            status.text = "Sem permissão para usar o microfone."
        }
    }

    private fun startListening() {
        retry.visibility = View.GONE
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            status.text = "O reconhecimento de voz não está disponível.\nInstala ou ativa a app Google."
            return
        }
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).also { it.setRecognitionListener(this) }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-PT")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "pt-PT")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        status.text = "🎤 A ouvir…"
        recognizer?.startListening(intent)
    }

    private fun handle(heardList: List<String>) {
        if (heardList.isEmpty()) {
            showError("Não ouvi nada."); return
        }
        // Tenta as várias hipóteses do reconhecedor até uma ser um comando conhecido
        val match = heardList.firstNotNullOfOrNull { s -> CommandParser.parse(s)?.let { s to it } }
        if (match == null) {
            showError("Ouvi: «${heardList.first()}»\nNão conheço este comando. Diz «ajuda».")
            return
        }
        val (heard, cmd) = match
        val service = AutomationService.instance
        if (service == null) {
            status.text = "Ouvi: «$heard»\nPrimeiro ativa o serviço «Voz Automação» na Acessibilidade."
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        status.text = "✔ ${cmd.description}"
        service.run(cmd)
        finish()
    }

    private fun showError(msg: String) {
        status.text = msg
        retry.visibility = View.VISIBLE
    }

    // ---------------- RecognitionListener ----------------

    override fun onResults(results: Bundle?) {
        handle(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty())
    }

    override fun onPartialResults(partialResults: Bundle?) {
        val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
        if (!p.isNullOrBlank()) status.text = "🎤 «$p»"
    }

    override fun onError(error: Int) {
        val why = when (error) {
            SpeechRecognizer.ERROR_NO_MATCH -> "não percebi"
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "não ouvi nada"
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "sem rede"
            SpeechRecognizer.ERROR_AUDIO -> "erro no microfone"
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "sem permissão do microfone"
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "reconhecedor ocupado"
            else -> "erro $error"
        }
        showError("Não deu ($why).")
    }

    override fun onReadyForSpeech(params: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rmsdB: Float) {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() { status.text = "A pensar…" }
    override fun onEvent(eventType: Int, params: Bundle?) {}

    override fun onDestroy() {
        recognizer?.destroy()
        recognizer = null
        super.onDestroy()
    }

    companion object {
        private const val REQ_MIC = 42
    }
}
