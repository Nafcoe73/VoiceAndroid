package pt.sinergias.vozauto

import android.content.Intent
import java.text.Normalizer

/**
 * Um comando = uma descrição + uma lista de passos que o AutomationService executa por ordem.
 */
data class Command(val description: String, val steps: List<Step>) {
    operator fun plus(other: Command) =
        Command("$description → ${other.description}", steps + other.steps)
}

sealed class Step {
    /** Abre a primeira app instalada da lista. resetTask=true abre-a no ecrã inicial (não numa conversa antiga). */
    data class LaunchApp(val packages: List<String>, val resetTask: Boolean = true) : Step()

    /** Procura uma app pelo nome que aparece no telemóvel (ex.: "Spotify", "Definições"). */
    data class LaunchByName(val name: String) : Step()

    /**
     * Toca no primeiro elemento do ecrã cujo texto, descrição (content-description) ou id
     * corresponda a um dos rótulos. Os rótulos são comparados sem acentos nem maiúsculas.
     * Põe várias variantes (pt-PT, pt-BR, inglês) porque as apps mudam os textos.
     */
    data class Click(
        val labels: List<String>,
        val timeoutMs: Long = 6000,
        val optional: Boolean = false,
        val scroll: Boolean = false,
        /** true = ignora campos de texto (para tocar no resultado e não na caixa onde escrevemos) */
        val skipEditable: Boolean = false,
    ) : Step()

    /** Escreve texto no campo que tem o foco (ou no primeiro campo editável do ecrã). */
    data class TypeText(val text: String) : Step()

    /** Ação global do sistema: AccessibilityService.GLOBAL_ACTION_BACK, _HOME, _NOTIFICATIONS, ... */
    data class Global(val action: Int) : Step()

    data class Scroll(val forward: Boolean) : Step()

    /** Fala (TTS em pt-PT) e mostra um aviso no ecrã. */
    data class Say(val text: String) : Step()

    data class Wait(val ms: Long) : Step()

    /** Abre um Intent; se não houver app para ele, tenta o fallback. */
    data class StartIntent(val intent: Intent, val fallback: Intent? = null) : Step()

    /** Pesquisa dentro da app que está aberta: toca na lupa, escreve e carrega em Enter. */
    data class SearchInApp(val query: String) : Step()

    /** Guarda a árvore do ecrã atual num ficheiro e no logcat — serve para descobrir os nomes dos botões. */
    object DumpScreen : Step()

    /** Apaga o que a app aprendeu sobre campos de texto (TextFields). */
    object ForgetFields : Step()
}

private val MARKS = Regex("\\p{Mn}+")
private val NON_ALNUM = Regex("[^a-z0-9 ]")
private val SPACES = Regex("\\s+")

/** "Dispositivos Ligados!" -> "dispositivos ligados" ; "Câmara" -> "camara" */
fun String.norm(): String =
    Normalizer.normalize(this, Normalizer.Form.NFD)
        .replace(MARKS, "")
        .lowercase()
        .replace(NON_ALNUM, " ")
        .replace(SPACES, " ")
        .trim()
