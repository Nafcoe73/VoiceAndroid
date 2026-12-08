package pt.sinergias.vozauto

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout

/**
 * Plano C: "Voz Teclado". É um teclado mínimo que escreve em QUALQUER campo (Instagram,
 * páginas web, Flutter…), porque o Android entrega o texto diretamente à caixa com foco.
 *
 * Só funciona enquanto for o teclado ativo. No Android 11 uma app não pode trocar de teclado
 * sozinha: usa o 🌐 do Gboard para vir para aqui e o 🌐 daqui para voltar.
 *
 * Botões: 🎤 (dar um comando de voz) · espaço · ⌫ · ↵ · 🌐 (voltar ao teclado anterior)
 */
class VozKeyboardService : InputMethodService() {

    companion object {
        @Volatile
        private var instance: VozKeyboardService? = null

        /** Escreve no campo com foco, se o Voz Teclado estiver ativo nesse momento. */
        fun commitText(text: String): Boolean {
            val s = instance ?: return false
            if (!s.hasInput) return false
            val ic = s.currentInputConnection ?: return false
            return ic.commitText(text, 1)
        }

        fun pressEnter(): Boolean {
            val s = instance ?: return false
            if (!s.hasInput) return false
            if (s.sendDefaultEditorAction(true)) return true
            s.sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
            return true
        }

        fun isEnabled(context: Context): Boolean {
            val imm = context.getSystemService(InputMethodManager::class.java) ?: return false
            return imm.enabledInputMethodList.any { it.packageName == context.packageName }
        }
    }

    private var hasInput = false

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        hasInput = attribute != null && attribute.inputType != InputType.TYPE_NULL
    }

    override fun onFinishInput() {
        hasInput = false
        super.onFinishInput()
    }

    override fun onCreateInputView(): View {
        val dp = { v: Int -> TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt() }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#1F5A4D"))
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }

        fun key(label: String, weight: Float, onClick: () -> Unit, onLong: (() -> Unit)? = null) {
            val b = Button(this).apply {
                text = label
                isAllCaps = false
                setTextColor(Color.WHITE)
                textSize = 18f
                setBackgroundColor(Color.parseColor("#2E7D6B"))
                setOnClickListener { onClick() }
                if (onLong != null) setOnLongClickListener { onLong(); true }
            }
            val lp = LinearLayout.LayoutParams(0, dp(52), weight).apply { setMargins(dp(3), 0, dp(3), 0) }
            bar.addView(b, lp)
        }

        key("🎤", 1f, {
            startActivity(Intent(this, VoiceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        })
        key("espaço", 2.5f, { currentInputConnection?.commitText(" ", 1) })
        key("⌫", 1f, { sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) })
        key("↵", 1f, { if (!sendDefaultEditorAction(true)) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER) })
        key("🌐", 1f, onClick = { backToPreviousKeyboard() }, onLong = { showPicker() })
        return bar
    }

    private fun backToPreviousKeyboard() {
        val switched = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && switchToPreviousInputMethod()
        if (!switched) showPicker()
    }

    private fun showPicker() {
        getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
    }
}
