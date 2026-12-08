package pt.sinergias.vozauto

import pt.sinergias.vozauto.Step.*

/**
 * Macros "à medida" para apps concretas.
 * Para criar uma nova: copia uma função, ajusta os passos e liga-a em CommandParser.specific().
 * Para descobrir os textos exatos dos botões, diz "mostra o ecrã" com a app aberta
 * (o ficheiro fica em Android/data/pt.sinergias.vozauto/files/).
 */
object Macros {

    const val WHATSAPP = "com.whatsapp"
    const val WHATSAPP_BUSINESS = "com.whatsapp.w4b"

    /** Botão dos 3 pontinhos (menu). "overflow" apanha o id interno se a descrição mudar. */
    private val MORE_OPTIONS = listOf("Mais opções", "More options", "Outras opções", "overflow")

    private val LINKED_DEVICES = listOf(
        "Dispositivos ligados", "Dispositivos associados", "Dispositivos conectados",
        "Aparelhos conectados", "Linked devices",
    )

    private val LINK_A_DEVICE = listOf(
        "Ligar um dispositivo", "Associar um dispositivo", "Conectar um dispositivo",
        "Conectar um aparelho", "Ligar dispositivo", "Associar dispositivo", "Link a device",
    )

    /** "vai abrir whatsapp e adicionar novo dispositivo" */
    fun whatsappLinkDevice() = Command(
        "WhatsApp → ligar novo dispositivo",
        listOf(
            Say("A abrir o WhatsApp"),
            LaunchApp(listOf(WHATSAPP, WHATSAPP_BUSINESS)),
            Wait(800),
            Click(MORE_OPTIONS),
            Click(LINKED_DEVICES),
            Click(LINK_A_DEVICE, timeoutMs = 8000),
            Say("Se pedir, confirma com a impressão digital. Depois aponta a câmara para o código QR."),
        )
    )

    private val WA_SEARCH = listOf(
        "Pesquisar", "Perguntar à Meta AI ou pesquisar", "Pergunte à Meta AI ou pesquise",
        "Ask Meta AI or Search", "Search", "search",
    )

    /**
     * "abre o whatsapp e procura por José": escreve o nome na pesquisa e toca no contacto,
     * o que abre a conversa. NÃO carrega em Enter, porque na barra nova do WhatsApp o Enter
     * envia a pergunta à Meta AI. Também não envia nenhuma mensagem.
     */
    fun whatsappOpenChat(name: String) = Command(
        "WhatsApp → conversa com «$name»",
        listOf(
            LaunchApp(listOf(WHATSAPP, WHATSAPP_BUSINESS)),
            Wait(800),
            Click(WA_SEARCH),
            Wait(600),
            TypeText(name),
            Wait(1500),
            Click(listOf(name), timeoutMs = 5000, skipEditable = true),
            Wait(1000), // dá tempo para a conversa abrir
        )
    )

    /** "abre a câmara do whatsapp" */
    fun whatsappCamera() = Command(
        "WhatsApp → câmara",
        listOf(
            LaunchApp(listOf(WHATSAPP, WHATSAPP_BUSINESS)),
            Wait(800),
            Click(listOf("Câmara", "Câmera", "Camera")),
        )
    )

    const val HELP =
        "Exemplos de comandos:\n" +
            "• «abre o WhatsApp e adiciona novo dispositivo»\n" +
            "• «abre a câmara do WhatsApp»\n" +
            "• «abre o Spotify» (qualquer app pelo nome)\n" +
            "• «toca em Definições» / «carrega em Enviar»\n" +
            "• «escreve olá a todos»\n" +
            "• «pesquisa farmácias em Lisboa» (Google)\n" +
            "• «abre o YouTube e procura Elton John» · «procura Elton John no YouTube»\n" +
            "• «abre o Spotify e procura Madredeus» · «procura farmácias no Maps»\n" +
            "• «abre o WhatsApp e procura por José» (abre a conversa) · «abre o insta e procura por Ana»\n" +
            "• «abre o WhatsApp, procura por Ana Sofia e escreve olá» (escreve, não envia)\n" +
            "• «volta» · «ecrã inicial» · «notificações» · «recentes»\n" +
            "• «desce» · «sobe»\n" +
            "• «tira uma foto»\n" +
            "• «mostra o ecrã» (guarda os nomes dos botões, para criares macros)\n" +
            "• «esquece os campos» (apaga o que a app aprendeu sobre caixas de texto)\n" +
            "• Encadear: «abre o WhatsApp e depois toca em Conversas»"
}
