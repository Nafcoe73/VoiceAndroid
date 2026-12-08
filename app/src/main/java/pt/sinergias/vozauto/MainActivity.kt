package pt.sinergias.vozauto

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.speech.SpeechRecognizer
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var state: TextView
    private lateinit var input: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        state = findViewById(R.id.state)
        input = findViewById(R.id.input)
        findViewById<TextView>(R.id.help).text = Macros.HELP

        findViewById<Button>(R.id.btnSpeak).setOnClickListener {
            startActivity(Intent(this, VoiceActivity::class.java))
        }
        findViewById<Button>(R.id.btnAccessibility).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<Button>(R.id.btnMic).setOnClickListener {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
        findViewById<Button>(R.id.btnKeyboard).setOnClickListener {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        findViewById<Button>(R.id.btnRun).setOnClickListener { runTyped() }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) { runTyped(); true } else false
        }
    }

    override fun onResume() {
        super.onResume()
        refreshState()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshState()
    }

    private fun refreshState() {
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val acc = AutomationService.instance != null
        val rec = SpeechRecognizer.isRecognitionAvailable(this)
        fun mark(ok: Boolean) = if (ok) "✅" else "❌"
        state.text = "${mark(mic)} Microfone\n" +
            "${mark(acc)} Serviço de acessibilidade\n" +
            "${mark(rec)} Reconhecimento de voz\n" +
            "${mark(VozKeyboardService.isEnabled(this))} Voz Teclado (plano C, opcional)" +
            if (!acc) "\n\nAtiva «Voz Automação» em Acessibilidade. Depois podes falar pelo botão de acessibilidade, de qualquer app." else ""
    }

    private fun runTyped() {
        val text = input.text.toString()
        val cmd = CommandParser.parse(text)
        when {
            cmd == null -> toast("Não conheço este comando.")
            AutomationService.instance == null -> toast("Ativa primeiro o serviço de acessibilidade.")
            else -> {
                toast("✔ ${cmd.description}")
                AutomationService.instance?.run(cmd)
            }
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
