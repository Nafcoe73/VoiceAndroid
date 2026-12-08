package pt.sinergias.vozauto

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay

enum class FieldPurpose { SEARCH, MESSAGE, ANY }

/**
 * Meta-método para encontrar e preencher um campo de texto em QUALQUER app.
 *
 * Camadas, por ordem:
 *  1. Procura um campo já visível. Não depende só de isEditable: também conta a classe
 *     (EditText, TextField, SearchView…) e se o elemento aceita ACTION_SET_TEXT. Dá pontos
 *     ao campo com foco, ao campo que já funcionou antes nesta app e ao que tem palavras
 *     certas na dica ("Mensagem…", "Pesquisar…").
 *  2. Se não houver campo, toca no botão que o costuma abrir (lupa, "Adicionar comentário",
 *     "Escrever mensagem"…). Primeiro o que já funcionou antes nesta app, depois por palavras-chave.
 *     Experimenta até 3 botões diferentes. Nunca toca em Enviar, Publicar, Seguir, Gosto, Apagar…
 *  3. Escreve com ACTION_SET_TEXT e confirma se o texto lá ficou. Se não ficou, cola a partir
 *     da área de transferência.
 *  4. Aprende sozinho: quando TU tocas num botão e logo a seguir um campo de texto ganha foco,
 *     guarda (por app) qual foi o campo e qual foi o botão. Da próxima vez usa isso primeiro.
 *     Não guarda nada do que escreves, só o identificador do campo e o nome do botão.
 */
class TextFields(private val svc: AutomationService) {

    companion object {
        private const val TAG = "VozAuto/Campos"
        private const val PREFS = "campos_aprendidos"

        private val EDIT_CLASSES = listOf("edittext", "textfield", "autocompletetextview", "searchview")

        val SEARCH_WORDS = listOf("pesquisar", "pesquisa", "procurar", "procura", "search", "buscar", "lupa")
        val MESSAGE_WORDS = listOf(
            "mensagem", "message", "escrever", "escreve", "escreva", "write", "comentario", "comment",
            "responder", "reply", "legenda", "caption", "texto", "text", "digite", "type", "nota", "note",
        )

        /** Palavras demasiado genéricas para decidir em que botão tocar (ex.: ids "row_text"). */
        private val TOO_GENERIC = setOf("texto", "text", "type", "nota", "note", "digite")

        /** Botões extra que costumam abrir um campo (só usados para aprender). */
        private val OPENER_WORDS = listOf("adicionar", "novo", "nova", "compose", "new", "criar", "create", "editar", "edit")

        /** Nunca tocar nisto à procura de um campo. */
        private val NEVER_CLICK = Regex(
            "\\b(enviar|envia|send|publicar|publica|post|partilhar|share|eliminar|apagar|delete|remover|remove|" +
                "comprar|buy|pagar|pay|chamada|call|videochamada|seguir|follow|gosto|like|bloquear|block|" +
                "denunciar|report|sair|logout|terminar sessao|desinstalar|uninstall)\\b"
        )
    }

    private val prefs = svc.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ------------------------------------------------------------------ descrição dos elementos

    private fun words(n: AccessibilityNodeInfo): String =
        listOfNotNull(
            n.text, n.contentDescription, n.hintText,
            n.viewIdResourceName?.substringAfter(":id/")?.replace('_', ' '),
        ).joinToString(" ") { it.toString() }.norm()

    private fun descriptor(n: AccessibilityNodeInfo) = (n.viewIdResourceName ?: "") + "|" + words(n)

    fun isTextField(n: AccessibilityNodeInfo): Boolean {
        if (n.isEditable) return true
        val cls = n.className?.toString()?.lowercase() ?: ""
        if (EDIT_CLASSES.any { cls.contains(it) }) return true
        return n.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }
    }

    private fun visibleNodes(): List<AccessibilityNodeInfo> {
        val out = mutableListOf<AccessibilityNodeInfo>()
        for (root in svc.roots()) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            while (queue.isNotEmpty()) {
                val n = queue.removeFirst()
                if (!n.isVisibleToUser) continue
                out.add(n)
                for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
            }
        }
        return out
    }

    private fun purposeWords(p: FieldPurpose) = when (p) {
        FieldPurpose.SEARCH -> SEARCH_WORDS
        FieldPurpose.MESSAGE -> MESSAGE_WORDS
        FieldPurpose.ANY -> MESSAGE_WORDS + SEARCH_WORDS
    }

    private fun currentPackage(): String? = svc.rootInActiveWindow?.packageName?.toString()

    // ------------------------------------------------------------------ camada 1: campo visível

    private fun bestField(pkg: String?, purpose: FieldPurpose): AccessibilityNodeInfo? {
        val learned = pkg?.let { prefs.getString("$it|campo", null) }
        val kws = purposeWords(purpose)
        var best: AccessibilityNodeInfo? = null
        var bestScore = Int.MIN_VALUE
        for (n in visibleNodes()) {
            if (!isTextField(n)) continue
            var s = 0
            if (n.isEditable) s += 20
            if (n.isFocused) s += 50
            if (learned != null && n.viewIdResourceName == learned) s += 40
            val idx = kws.indexOfFirst { words(n).contains(it) }
            if (idx >= 0) s += 30 - minOf(idx, 10)
            if (s > bestScore) { bestScore = s; best = n }
        }
        return best
    }

    // ------------------------------------------------------------------ camada 2: abrir o campo

    /** Palavra-chave como início de palavra: "pesquisar" apanha "Pesquisar e explorar", não "row_text". */
    private fun tokenMatch(w: String, kws: List<String>): Int {
        val tokens = w.split(' ')
        return kws.indexOfFirst { kw -> tokens.any { it.startsWith(kw) } }
    }

    private fun clickableNearby(n: AccessibilityNodeInfo): Boolean {
        var p: AccessibilityNodeInfo? = n
        var depth = 0
        while (p != null && depth < 4) {
            if (p.isClickable) return true
            p = p.parent
            depth++
        }
        return false
    }

    private fun entryCandidates(pkg: String?, purpose: FieldPurpose, tried: Set<String>): List<AccessibilityNodeInfo> {
        // Para tocar, a pesquisa vem primeiro no modo ANY (é o campo "escondido" mais comum)
        val kws = when (purpose) {
            FieldPurpose.ANY -> SEARCH_WORDS + MESSAGE_WORDS
            else -> purposeWords(purpose)
        }.filter { it !in TOO_GENERIC }
        val learnedEntry = pkg?.let { prefs.getString("$it|entrada", null) }
        val scored = mutableListOf<Pair<Int, AccessibilityNodeInfo>>()
        for (n in visibleNodes()) {
            if (isTextField(n)) continue
            val w = words(n)
            if (w.isEmpty() || NEVER_CLICK.containsMatchIn(w) || !clickableNearby(n)) continue
            val key = descriptor(n)
            if (key in tried) continue
            var s = 0
            if (learnedEntry != null && key == learnedEntry) s += 100
            val idx = tokenMatch(w, kws)
            if (idx >= 0) s += 50 - minOf(idx, 20)
            if (s > 0) scored.add(s to n)
        }
        return scored.sortedByDescending { it.first }.map { it.second }
    }

    private suspend fun waitFor(ms: Long, find: () -> AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        val end = System.currentTimeMillis() + ms
        while (true) {
            find()?.let { return it }
            if (System.currentTimeMillis() >= end) return null
            delay(250)
        }
    }

    /** Devolve um campo de texto pronto a usar, abrindo-o se for preciso. */
    suspend fun findOrOpen(purpose: FieldPurpose): AccessibilityNodeInfo? {
        val pkg = currentPackage()
        waitFor(1500) { bestField(pkg, purpose) }?.let { return it }

        val tried = mutableSetOf<String>()
        repeat(3) {
            val entry = entryCandidates(pkg, purpose, tried).firstOrNull() ?: return null
            val key = descriptor(entry)
            tried += key
            Log.d(TAG, "Sem campo; a tocar em: $key")
            svc.clickNode(entry)
            waitFor(2000) { bestField(pkg, purpose) }?.let { field ->
                remember(pkg, key, field)
                return field
            }
        }
        return null
    }

    // ------------------------------------------------------------------ camada 3: escrever

    /** Volta a procurar o campo: muitas apps trocam a caixa por outra quando lhe tocamos (ex.: Instagram). */
    private fun refind(purpose: FieldPurpose): AccessibilityNodeInfo? =
        svc.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { isTextField(it) }
            ?: bestField(currentPackage(), purpose)

    private fun textIsThere(field: AccessibilityNodeInfo, text: String, purpose: FieldPurpose): Boolean {
        val node = if (field.refresh()) field else (refind(purpose) ?: return true)
        if (node.isShowingHintText) return false
        val now = node.text?.toString() ?: return true // a app esconde o texto: assumimos que correu bem
        return now.norm().contains(text.norm())
    }

    private fun setText(node: AccessibilityNodeInfo, text: String): Boolean {
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    suspend fun type(start: AccessibilityNodeInfo, text: String, purpose: FieldPurpose = FieldPurpose.ANY): Boolean {
        var field = start
        // 1. Dar foco. Se a app trocar a caixa por outra, apanha a nova.
        if (!field.isFocused) {
            field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            field.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            delay(700)
            field = waitFor(2000) { refind(purpose) } ?: field
        }
        // 2. Plano C primeiro, se o Voz Teclado estiver ativo: escreve em qualquer campo.
        if (VozKeyboardService.commitText(text)) {
            Log.d(TAG, "Escrito pelo Voz Teclado")
            return true
        }
        // 3. Escrever pela Acessibilidade.
        if (setText(field, text)) {
            delay(300)
            if (textIsThere(field, text, purpose)) return true
            field = refind(purpose) ?: field
        }
        // 4. Plano B: colar (limpa antes para não duplicar).
        setText(field, "")
        val cm = svc.getSystemService(ClipboardManager::class.java) ?: return false
        cm.setPrimaryClip(ClipData.newPlainText("voz", text))
        delay(150)
        if (field.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
            delay(300)
            return textIsThere(field, text, purpose)
        }
        Log.d(TAG, "Falhou escrever em ${descriptor(field)} (${field.className})")
        return false
    }

    // ------------------------------------------------------------------ camada 4: aprender

    private fun remember(pkg: String?, entry: String?, field: AccessibilityNodeInfo) {
        if (pkg == null) return
        val ed = prefs.edit()
        field.viewIdResourceName?.let { ed.putString("$pkg|campo", it) }
        if (entry != null) ed.putString("$pkg|entrada", entry)
        ed.apply()
        Log.d(TAG, "Aprendido em $pkg: campo=${field.viewIdResourceName} entrada=$entry")
    }

    private var lastClickPkg: String? = null
    private var lastClickKey: String? = null
    private var lastClickAt = 0L

    /** Chamado pelo serviço a cada evento: observa os teus toques para aprender. */
    fun onEvent(e: AccessibilityEvent) {
        val pkg = e.packageName?.toString() ?: return
        if (pkg == svc.packageName) return
        val src = e.source ?: return
        when (e.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> if (!isTextField(src)) {
                val w = words(src)
                // só aprende botões com cara de "abrir campo" (evita decorar o contacto em que tocaste)
                val looksLikeOpener = tokenMatch(w, (SEARCH_WORDS + MESSAGE_WORDS + OPENER_WORDS).filter { it !in TOO_GENERIC }) >= 0
                if (looksLikeOpener && !NEVER_CLICK.containsMatchIn(w)) {
                    lastClickPkg = pkg; lastClickKey = descriptor(src); lastClickAt = System.currentTimeMillis()
                } else {
                    lastClickPkg = null
                }
            }
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> if (isTextField(src)) {
                val recent = lastClickPkg == pkg && System.currentTimeMillis() - lastClickAt < 4000
                remember(pkg, if (recent) lastClickKey else null, src)
            }
        }
    }

    fun forgetAll() {
        prefs.edit().clear().apply()
    }
}
