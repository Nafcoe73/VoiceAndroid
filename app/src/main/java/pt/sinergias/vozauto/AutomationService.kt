package pt.sinergias.vozauto

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

/**
 * O "braço" da app: abre apps, encontra botões no ecrã e toca neles.
 * Tem de ser ativado em Definições → Acessibilidade → Voz Automação.
 */
class AutomationService : AccessibilityService() {

    companion object {
        const val TAG = "VozAuto"

        @Volatile
        var instance: AutomationService? = null
            private set
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    // ------------------------------------------------------------------ ciclo de vida

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.forLanguageTag("pt-PT")
                ttsReady = true
            }
        }
        // Botão de acessibilidade (barra de navegação / botão flutuante) → abre o microfone
        accessibilityButtonController.registerAccessibilityButtonCallback(
            object : AccessibilityButtonController.AccessibilityButtonCallback() {
                override fun onClicked(controller: AccessibilityButtonController) {
                    openVoice()
                }
            }
        )
        Log.i(TAG, "Serviço ligado")
    }

    /** Campos de texto: encontrar, abrir, escrever e aprender (ver TextFields.kt). */
    val fields by lazy { TextFields(this) }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        try {
            fields.onEvent(event)
        } catch (e: Exception) {
            Log.w(TAG, "Evento ignorado", e)
        }
    }

    override fun onInterrupt() {
        job?.cancel()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        shutdown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    private fun shutdown() {
        instance = null
        scope.cancel()
        tts?.shutdown()
        tts = null
    }

    fun openVoice() {
        startActivity(Intent(this, VoiceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // ------------------------------------------------------------------ execução

    fun run(cmd: Command) {
        job?.cancel()
        job = scope.launch {
            Log.i(TAG, "A executar: ${cmd.description}")
            delay(350) // deixa a janela do microfone fechar
            for ((i, step) in cmd.steps.withIndex()) {
                val ok = try {
                    exec(step)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Erro no passo ${i + 1}", e)
                    false
                }
                Log.d(TAG, "Passo ${i + 1} ${describe(step)} -> $ok")
                if (!ok && !(step is Step.Click && step.optional)) {
                    say("Não consegui ${describe(step)}.")
                    return@launch
                }
            }
        }
    }

    private suspend fun exec(step: Step): Boolean = when (step) {
        is Step.LaunchApp -> launchPackages(step.packages, step.resetTask)
        is Step.LaunchByName -> launchByName(step.name)
        is Step.Click -> clickLabels(step)
        is Step.TypeText -> typeText(step.text)
        is Step.Global -> performGlobalAction(step.action)
        is Step.Scroll -> scroll(step.forward)
        is Step.Say -> { say(step.text); true }
        is Step.Wait -> { delay(step.ms); true }
        is Step.StartIntent -> startIntent(step.intent) || (step.fallback?.let { startIntent(it) } ?: false)
        is Step.SearchInApp -> searchInApp(step.query)
        Step.DumpScreen -> { dumpScreen(); true }
        Step.ForgetFields -> { fields.forgetAll(); say("Esqueci os campos aprendidos."); true }
    }

    private fun startIntent(i: Intent): Boolean = try {
        startActivity(Intent(i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (e: ActivityNotFoundException) {
        false
    }

    // ------------------------------------------------------------------ pesquisar dentro de uma app

    private suspend fun searchInApp(query: String): Boolean {
        val field = fields.findOrOpen(FieldPurpose.SEARCH)
        if (field == null) {
            // Campo invisível para a Acessibilidade, mas o Voz Teclado pode escrever nele
            if (!VozKeyboardService.commitText(query)) return false
            delay(300)
            VozKeyboardService.pressEnter()
            delay(700)
            return true
        }
        if (!fields.type(field, query, FieldPurpose.SEARCH)) return false
        delay(400)
        // Enter/Pesquisar do teclado. Se a app não o aceitar, muitas pesquisam enquanto
        // escreves, por isso não damos erro.
        val focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: field
        val entered = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        if (!entered) VozKeyboardService.pressEnter()
        delay(700)
        return true
    }

    private fun describe(step: Step): String = when (step) {
        is Step.Click -> "tocar em «${step.labels.first()}»"
        is Step.LaunchApp -> "abrir a aplicação"
        is Step.LaunchByName -> "encontrar a aplicação «${step.name}»"
        is Step.TypeText -> "encontrar um campo de texto"
        is Step.Scroll -> "deslizar o ecrã"
        is Step.StartIntent -> "abrir essa função"
        is Step.SearchInApp -> "pesquisar «${step.query}» nesta app"
        else -> "fazer esse passo"
    }

    // ------------------------------------------------------------------ abrir apps

    private suspend fun launchPackages(packages: List<String>, reset: Boolean): Boolean {
        for (pkg in packages) {
            val intent = packageManager.getLaunchIntentForPackage(pkg) ?: continue
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (reset) intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
            startActivity(intent)
            return waitForPackage(pkg, 8000)
        }
        return false
    }

    private suspend fun waitForPackage(pkg: String, timeoutMs: Long): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (rootInActiveWindow?.packageName?.toString() == pkg) {
                delay(400) // dá tempo para desenhar o ecrã
                return true
            }
            delay(200)
        }
        return false
    }

    private val ALIASES = mapOf(
        "zap" to "whatsapp", "whats" to "whatsapp", "whats app" to "whatsapp", "insta" to "instagram",
        "face" to "facebook", "mapas" to "maps", "tubo" to "youtube", "you tube" to "youtube",
        "configuracoes" to "definicoes", "ajustes" to "definicoes", "galeria" to "fotos",
    )

    private suspend fun launchByName(spoken: String): Boolean {
        val target = spoken.norm().let { ALIASES[it] ?: it }
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val apps = packageManager.queryIntentActivities(main, 0)

        var bestPkg: String? = null
        var bestLabel = ""
        var bestScore = 0
        for (ri in apps) {
            val label = ri.loadLabel(packageManager).toString()
            val s = nameScore(label.norm(), target)
            if (s > bestScore) {
                bestScore = s; bestPkg = ri.activityInfo.packageName; bestLabel = label
            }
        }
        val pkg = bestPkg ?: return false
        say("A abrir $bestLabel")
        return launchPackages(listOf(pkg), reset = false)
    }

    private fun nameScore(label: String, target: String): Int {
        if (label.isEmpty() || target.isEmpty()) return 0
        if (label == target) return 100
        if (label.startsWith(target) || target.startsWith(label)) return 80
        if (label.length >= 3 && (label.contains(target) || target.contains(label))) return 60
        val d = levenshtein(label, target)
        val sim = 1.0 - d.toDouble() / maxOf(label.length, target.length)
        return if (sim >= 0.7) (sim * 50).toInt() else 0
    }

    private fun levenshtein(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            prev = cur
        }
        return prev[b.length]
    }

    // ------------------------------------------------------------------ encontrar e tocar

    /** Raízes de todas as janelas visíveis (inclui menus e popups), exceto as nossas. */
    internal fun roots(): List<AccessibilityNodeInfo> {
        val list = mutableListOf<AccessibilityNodeInfo>()
        try {
            windows.sortedByDescending { it.layer }.forEach { w -> w.root?.let { list.add(it) } }
        } catch (e: Exception) {
            Log.w(TAG, "Sem acesso às janelas", e)
        }
        if (list.isEmpty()) rootInActiveWindow?.let { list.add(it) }
        return list.filter { it.packageName?.toString() != packageName }
    }

    private fun candidates(n: AccessibilityNodeInfo): List<String> =
        listOfNotNull(
            n.text?.toString(),
            n.contentDescription?.toString(),
            n.viewIdResourceName?.substringAfter(":id/")?.replace('_', ' '),
        ).map { it.norm() }.filter { it.isNotEmpty() }

    private fun findBest(labels: List<String>, skipEditable: Boolean = false): AccessibilityNodeInfo? {
        val targets = labels.map { it.norm() }.filter { it.isNotEmpty() }
        var best: AccessibilityNodeInfo? = null
        var bestScore = 0
        for (root in roots()) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            while (queue.isNotEmpty()) {
                val node = queue.removeFirst()
                if (!node.isVisibleToUser) continue
                val nodeCandidates = if (skipEditable && node.isEditable) emptyList() else candidates(node)
                for (c in nodeCandidates) {
                    for ((rank, t) in targets.withIndex()) {
                        var s = when {
                            c == t -> 300
                            c.startsWith(t) -> 200
                            t.length >= 4 && c.contains(t) -> 100
                            else -> 0
                        }
                        if (s > 0) {
                            s -= rank // as primeiras variantes da lista têm prioridade
                            if (s > bestScore) { bestScore = s; best = node }
                        }
                    }
                }
                for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
            }
        }
        return best
    }

    private suspend fun clickLabels(step: Step.Click): Boolean {
        val start = System.currentTimeMillis()
        val end = start + step.timeoutMs
        var nextScroll = start + 1500
        var scrolls = 0
        while (System.currentTimeMillis() < end) {
            val node = findBest(step.labels, step.skipEditable)
            if (node != null && clickNode(node)) {
                delay(700)
                return true
            }
            val now = System.currentTimeMillis()
            if (step.scroll && scrolls < 3 && now >= nextScroll) {
                scroll(true); scrolls++; nextScroll = now + 1000
            }
            delay(250)
        }
        return false
    }

    internal suspend fun clickNode(node: AccessibilityNodeInfo): Boolean {
        var n: AccessibilityNodeInfo? = node
        while (n != null && !n.isClickable) n = n.parent
        if (n != null && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        // Plano B: toque físico no centro do elemento
        val r = Rect()
        node.getBoundsInScreen(r)
        if (r.isEmpty) return false
        return gesture(r.exactCenterX(), r.exactCenterY(), r.exactCenterX(), r.exactCenterY(), 60)
    }

    private suspend fun gesture(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean =
        suspendCancellableCoroutine { cont ->
            val path = Path().apply { moveTo(x1, y1); if (x1 != x2 || y1 != y2) lineTo(x2, y2) }
            val g = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
                .build()
            val sent = dispatchGesture(g, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(false)
                }
            }, null)
            if (!sent && cont.isActive) cont.resume(false)
        }

    // ------------------------------------------------------------------ escrever / deslizar

    private fun firstMatching(pred: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        for (root in roots()) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            while (queue.isNotEmpty()) {
                val node = queue.removeFirst()
                if (!node.isVisibleToUser) continue
                if (pred(node)) return node
                for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private suspend fun typeText(text: String): Boolean {
        val field = fields.findOrOpen(FieldPurpose.ANY)
            ?: return VozKeyboardService.commitText(text) // plano C: campo que a Acessibilidade não vê
        return fields.type(field, text, FieldPurpose.ANY)
    }

    private suspend fun scroll(forward: Boolean): Boolean {
        val node = firstMatching { it.isScrollable }
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        if (node != null && node.performAction(action)) return true
        // Plano B: gesto de deslizar
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val low = dm.heightPixels * 0.75f
        val high = dm.heightPixels * 0.30f
        return if (forward) gesture(x, low, x, high, 300) else gesture(x, high, x, low, 300)
    }

    // ------------------------------------------------------------------ feedback / depuração

    fun say(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
        if (ttsReady) tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "vozauto-${System.nanoTime()}")
    }

    private fun dumpScreen() {
        val sb = StringBuilder()
        for (root in roots()) {
            sb.append("=== janela: ${root.packageName} ===\n")
            dumpNode(root, 0, sb)
        }
        sb.lines().forEach { Log.d(TAG, it) }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
        val file = File(getExternalFilesDir(null), "ecra_$stamp.txt")
        file.writeText(sb.toString())
        say("Guardei a estrutura do ecrã em ${file.name}")
    }

    private fun dumpNode(n: AccessibilityNodeInfo, depth: Int, sb: StringBuilder) {
        if (depth > 40) return
        val r = Rect().also { n.getBoundsInScreen(it) }
        sb.append("  ".repeat(depth))
            .append(n.className?.toString()?.substringAfterLast('.'))
        n.text?.let { sb.append(" text=\"").append(it).append('"') }
        n.contentDescription?.let { sb.append(" desc=\"").append(it).append('"') }
        n.viewIdResourceName?.let { sb.append(" id=").append(it) }
        if (n.isClickable) sb.append(" [clicável]")
        if (n.isEditable) sb.append(" [editável]")
        if (n.isScrollable) sb.append(" [scroll]")
        sb.append(' ').append(r.toShortString()).append('\n')
        for (i in 0 until n.childCount) n.getChild(i)?.let { dumpNode(it, depth + 1, sb) }
    }
}
