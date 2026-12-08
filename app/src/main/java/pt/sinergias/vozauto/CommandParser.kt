package pt.sinergias.vozauto

import android.accessibilityservice.AccessibilityService
import android.app.SearchManager
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import pt.sinergias.vozauto.Step.*

/**
 * Transforma a frase reconhecida num Command.
 * Ordem: macros específicas → comandos encadeados ("e depois") → comandos genéricos.
 */
object CommandParser {

    // Palavras de cortesia/arranque que são ignoradas no início da frase
    private val FILLERS = listOf(
        "ola claudio", "ola claude", "claudio", "claude", "ok", "olha", "ei",
        "se faz favor", "por favor", "podes", "pode", "consegues", "quero que", "quero",
        "preciso de", "vai", "vais", "va", "vamos", "agora", "entao", "e",
    )

    /**
     * Onde acaba um nome dito depois de "procura por": numa vírgula, em "e depois"/"depois"/"a seguir",
     * ou num "e" seguido de uma ação ("Ana e Rui" continua a ser um nome só).
     */
    private val R_NAME_END = Regex(
        "(?i)\\s*,\\s*|\\s+(e depois|depois|a seguir)\\s+|\\s+e\\s+(?=(escrev|digit|toca|carrega|clica|volta|abre|liga|mostra))|" +
            "\\s+(?=(escreve|escrever|escreva|digita|digitar|digite)\\b)"
    )

    private val SEP = Regex("\\s+(?:e depois|depois|a seguir|e)\\s+")

    fun parse(raw: String): Command? {
        val t = clean(raw.norm())
        if (t.isEmpty()) return null

        specific(t, raw)?.let { return it }

        val parts = t.split(SEP).map { clean(it) }.filter { it.isNotEmpty() }
        if (parts.size > 1) chain(parts, raw)?.let { return it }
        return single(t, raw)
    }

    /**
     * Comandos encadeados. Lembra-se da última app aberta, para que
     * "abre o youtube e procura elton john" pesquise DENTRO do YouTube.
     */
    private fun chain(parts: List<String>, raw: String): Command? {
        val out = mutableListOf<Command>()
        var app: String? = null
        for (p in parts) {
            val q = searchQuery(p, raw)
            val a = app
            val cmd = if (q != null && a != null) searchIn(a, q) else single(p, raw)
            out += cmd ?: return null
            val m = R_OPEN.find(p)
            if (m != null) app = m.groupValues[3]
        }
        return out.reduce { x, y -> x + y }
    }

    // ---------- macros específicas (palavras-chave em qualquer ordem) ----------
    private fun specific(t: String, raw: String): Command? {
        val whats = t.hasAny("whatsapp", "whats app", "watsapp", "zap")
        if (whats && t.hasAny("dispositivo", "aparelho")) return Macros.whatsappLinkDevice()
        if (whats && t.hasAny("camara", "camera")) return Macros.whatsappCamera()
        // "abre o whatsapp e procura por José" / "procura José no WhatsApp" -> abre a conversa
        if (whats && Regex("\\b($SEARCH_WORDS)\\b").containsMatchIn(t)) {
            val tail = rawTail(raw, SEARCH_WORDS)
                ?.replace(Regex("(?i)^(por|sobre|o|a)\\s+"), "")
                ?: return null
            // "Ana Sofia e escreve olá" -> nome = "Ana Sofia", resto = "escreve olá"
            val cut = R_NAME_END.find(tail)
            val name = (if (cut != null) tail.substring(0, cut.range.first) else tail)
                .replace(Regex("(?i)\\s+(no|na|em|pelo)\\s+(o\\s+)?whats\\s?app\\s*[.!?,]*$"), "")
                .trim().trimEnd(',', '.')
            val rest = if (cut != null) tail.substring(cut.range.last + 1).trim() else ""
            if (name.isNotEmpty()) {
                val open = Macros.whatsappOpenChat(name)
                if (rest.isEmpty()) return open
                val next = parse(rest) ?: return open
                return open + next
            }
        }
        return null
    }

    // ---------- comandos genéricos ----------
    private val R_HELP = Regex("^(ajuda|comandos|que comandos.*|o que sabes fazer.*)$")
    private val R_BACK = Regex("^((volta|voltar|retrocede|retroceder|recua|recuar)( atras)?|para tras)$")
    private val R_HOME = Regex("^((vai |volta )?(para |ao |a )?(o )?(ecra inicial|inicio|pagina inicial|casa|home))$")
    private val R_DOWN = Regex("^(desce|descer|desliza para baixo|scroll para baixo|rola para baixo|mais abaixo)$")
    private val R_UP = Regex("^(sobe|subir|desliza para cima|scroll para cima|rola para cima|mais acima)$")
    private val R_CAMERA = Regex("^((abre|abrir|abra|liga)( a)? (camara|camera)|tira( uma)? (foto|fotografia))$")
    private val R_CLICK = Regex(
        "^(toca|tocar|toque|carrega|carregar|carregue|clica|clicar|clique|pressiona|pressionar|" +
            "seleciona|selecionar|escolhe|escolher)( (em|no|na|nos|nas|o|a|sobre))? (.+)$"
    )
    private val R_TYPE = Regex("^(escreve|escrever|escreva|digita|digitar|digite) (.+)$")
    private val R_SEARCH = Regex("^(pesquisa|pesquisar|pesquise|procura|procurar|procure)( por| sobre)? (.+)$")
    private val R_OPEN = Regex(
        "^(abre|abrir|abra|abri|inicia|iniciar|lanca|lancar|executa|executar|liga|ligar)" +
            "( a aplicacao| a app| aplicacao| app| o| a)? (.+)$"
    )

    private fun single(t: String, raw: String): Command? {
        if (R_HELP.matches(t)) return Command("Ajuda", listOf(Say(Macros.HELP)))

        if (t.hasAny("ecra", "ecran", "tela") && t.hasAny("mostra", "analisa", "le ", "guarda", "depura", "descreve"))
            return Command("Guardar estrutura do ecrã", listOf(DumpScreen))

        if (t.contains("esquece") && t.hasAny("campo", "aprendeste", "aprendido"))
            return Command("Esquecer campos aprendidos", listOf(ForgetFields))

        if (R_BACK.matches(t)) return global("Voltar", AccessibilityService.GLOBAL_ACTION_BACK)
        if (R_HOME.matches(t)) return global("Ecrã inicial", AccessibilityService.GLOBAL_ACTION_HOME)
        if (t.contains("notificac")) return global("Notificações", AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
        if (t.contains("definicoes rapidas")) return global("Definições rápidas", AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
        if (t.hasAny("recentes", "multitarefa")) return global("Apps recentes", AccessibilityService.GLOBAL_ACTION_RECENTS)

        if (R_DOWN.matches(t)) return Command("Descer", listOf(Scroll(true)))
        if (R_UP.matches(t)) return Command("Subir", listOf(Scroll(false)))

        if (R_CAMERA.matches(t))
            return Command("Câmara", listOf(StartIntent(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))))

        R_CLICK.find(t)?.let {
            val label = it.groupValues[4]
            return Command("Tocar em «$label»", listOf(Click(listOf(label), scroll = true)))
        }

        R_TYPE.find(t)?.let {
            val text = rawTail(raw, "escreve|escrever|escreva|digita|digitar|digite") ?: it.groupValues[2]
            return Command("Escrever «$text»", listOf(TypeText(text)))
        }

        // "procura elton john no youtube" / "pesquisa farmácias em Lisboa"
        searchQuery(t, raw)?.let { q ->
            val appM = R_IN_APP.find(t)
            if (appM != null) return searchIn(appM.groupValues[2], q.replace(R_IN_APP_RAW, "").trim(), launchFirst = true)
            return webSearch(q)
        }

        R_OPEN.find(t)?.let {
            val name = it.groupValues[3]
            return Command("Abrir «$name»", listOf(LaunchByName(name)))
        }

        return null
    }

    // ---------- pesquisa ----------
    private const val SEARCH_WORDS = "pesquisa|pesquisar|pesquise|procura|procurar|procure"
    private const val KNOWN_APPS = "youtube|you tube|spotify|google maps|maps|mapas|play store|loja|instagram|insta|google|chrome"
    private val R_IN_APP = Regex(" (no|na|em|pelo|pela) ($KNOWN_APPS)$")
    private val R_IN_APP_RAW = Regex("(?i)\\s+(no|na|em|pelo|pela)\\s+($KNOWN_APPS)\\s*[.!?]*$")

    /** Se a frase for uma pesquisa, devolve o que procurar (com acentos originais). */
    private fun searchQuery(t: String, raw: String): String? {
        val m = R_SEARCH.find(t) ?: return null
        return rawTail(raw, SEARCH_WORDS)?.replace(Regex("(?i)^(por|sobre)\\s+"), "") ?: m.groupValues[3]
    }

    private fun view(uri: String, pkg: String?) =
        Intent(Intent.ACTION_VIEW, Uri.parse(uri)).apply { if (pkg != null) setPackage(pkg) }

    private fun webSearch(q: String) = Command(
        "Pesquisar «$q»",
        listOf(
            StartIntent(
                Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q),
                fallback = view("https://www.google.com/search?q=" + Uri.encode(q), null),
            )
        )
    )

    /** Pesquisa dentro de uma app: atalhos diretos para apps conhecidas, senão usa a lupa da app. */
    private fun searchIn(app: String, q: String, launchFirst: Boolean = false): Command {
        val a = app.norm()
        val enc = Uri.encode(q)
        return when {
            a.contains("youtube") || a.contains("you tube") || a == "tubo" -> {
                val url = "https://www.youtube.com/results?search_query=$enc"
                Command("YouTube: pesquisar «$q»",
                    listOf(StartIntent(view(url, "com.google.android.youtube"), fallback = view(url, null))))
            }
            a.contains("spotify") ->
                Command("Spotify: pesquisar «$q»", listOf(StartIntent(view("spotify:search:$enc", "com.spotify.music"))))
            a.contains("maps") || a.contains("mapas") ->
                Command("Maps: «$q»", listOf(StartIntent(
                    view("geo:0,0?q=$enc", "com.google.android.apps.maps"), fallback = view("geo:0,0?q=$enc", null))))
            a.contains("play store") || a == "loja" ->
                Command("Play Store: pesquisar «$q»", listOf(StartIntent(view("market://search?q=$enc", "com.android.vending"))))
            a == "google" || a.contains("chrome") || a.contains("navegador") -> webSearch(q)
            a.contains("whats") || a == "zap" -> Macros.whatsappOpenChat(q)
            else -> Command(
                "Pesquisar «$q» em $app",
                if (launchFirst) listOf(LaunchByName(app), Wait(1500), SearchInApp(q)) else listOf(SearchInApp(q)),
            )
        }
    }

    // ---------- utilitários ----------
    private fun global(desc: String, action: Int) = Command(desc, listOf(Global(action)))

    private fun String.hasAny(vararg words: String) = words.any { this.contains(it) }

    private fun clean(s: String): String {
        var r = s.trim()
        var changed = true
        while (changed && r.isNotEmpty()) {
            changed = false
            for (f in FILLERS) {
                if (r == f) { r = ""; changed = true; break }
                if (r.startsWith("$f ")) { r = r.removePrefix("$f ").trim(); changed = true; break }
            }
        }
        return r.replace("por favor", "").replace(Regex("\\s+"), " ").trim()
    }

    /** Devolve o texto original (com acentos e maiúsculas) que vem depois da palavra-chave. */
    private fun rawTail(raw: String, keywords: String): String? =
        Regex("(?i)\\b($keywords)\\s+(.+)$").findAll(raw).lastOrNull()
            ?.groupValues?.get(2)?.trim()?.trimEnd('.', '!', '?')
            ?.takeIf { it.isNotEmpty() }
}
