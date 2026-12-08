# Voz Automação — comandos de voz em português para Android

Dizes, por exemplo, **«vai abrir o WhatsApp e adicionar novo dispositivo»**. A app:
1. abre o WhatsApp no ecrã inicial,
2. toca nos ⋮ (Mais opções) e depois em **Dispositivos ligados**,
3. toca em **Ligar um dispositivo**, o que abre a câmara para ler o código QR.

## Como funciona

| Peça | Ficheiro | O que faz |
|---|---|---|
| Ouvir | `VoiceActivity.kt` | `SpeechRecognizer` em **pt-PT**, com até 5 hipóteses |
| Perceber | `CommandParser.kt` | Tira os acentos e as palavras de cortesia, e reconhece macros e comandos genéricos |
| Macros | `Macros.kt` | Sequências de passos para apps concretas (WhatsApp, …) |
| Executar | `AutomationService.kt` | **Serviço de Acessibilidade**: abre apps, procura botões por texto, descrição ou id e toca neles (com um toque por gesto como plano B), escreve, desliza e fala por TTS |

## Instalar

1. Abre a pasta `VozAutomacao` no **Android Studio** (Meerkat 2024.3 ou mais recente) e espera pelo *Gradle sync*.
2. Liga o telemóvel com a **Depuração USB** ativa e carrega em ▶ Run.
3. No telemóvel:
   - Abre a app e carrega em **Dar permissão do microfone**.
   - Android 13 ou mais recente (apps instaladas fora da Play Store): vai a *Definições → Apps → Voz Automação → ⋮ → **Permitir definições restritas***. Sem este passo, o interruptor da acessibilidade fica bloqueado.
   - Vai a *Definições → Acessibilidade → Voz Automação* e ativa o serviço. Ativa também o **atalho** (o botão flutuante ou o botão na barra de navegação).
4. A partir daí, carregas no **botão de acessibilidade** em qualquer app e falas.

> Precisas da app **Google** (ou outro serviço de reconhecimento de voz) instalada e com português de Portugal.

## Comandos incluídos

- «abre o WhatsApp e adiciona novo dispositivo» · «abre a câmara do WhatsApp»
- «abre o Spotify» (abre qualquer app pelo nome, mesmo que o nome venha um pouco errado)
- «toca em Definições» · «carrega em Enviar»
- «escreve olá a todos» · «pesquisa farmácias em Lisboa»
- «volta» · «ecrã inicial» · «notificações» · «recentes» · «desce» · «sobe»
- «tira uma foto» · «mostra o ecrã» · «ajuda»
- Para encadear: «abre o WhatsApp **e depois** toca em Conversas»

Para testar sem falar, escreve o comando no campo **Testar sem voz** do ecrã principal.

## Criar uma macro nova

1. Abre a app que queres automatizar e diz **«mostra o ecrã»**.
2. Abre o ficheiro `Android/data/pt.sinergias.vozauto/files/ecra_AAAAMMDD_HHMMSS.txt` (ou corre `adb logcat -s VozAuto`). Cada botão aparece com o `text`, o `desc` e o `id`.
3. Em `Macros.kt`, cria uma função com os passos:
   ```kotlin
   fun spotifyGostos() = Command("Spotify → Músicas favoritas", listOf(
       LaunchApp(listOf("com.spotify.music")),
       Click(listOf("A tua biblioteca", "Your Library")),
       Click(listOf("Músicas de que gostaste", "Liked Songs"), scroll = true),
   ))
   ```
4. Em `CommandParser.specific()`, liga-a às palavras-chave:
   ```kotlin
   if (t.contains("spotify") && t.hasAny("gosto", "favorit")) return Macros.spotifyGostos()
   ```

## Limitações (honestas)

- **Os textos dos botões mudam** com a versão e o idioma das apps. Por isso cada `Click` aceita várias variantes (pt-PT, pt-BR, inglês). Se um passo falhar, a app diz em voz alta qual foi; usa «mostra o ecrã» para corrigir o texto em `Macros.kt`.
- O WhatsApp pode pedir a **impressão digital ou o PIN** antes de abrir a câmara. Esse passo tens de ser tu a fazê-lo, porque a acessibilidade não consegue (nem deve) passar a biometria.
- A Google Play tem regras apertadas para apps que usam a Acessibilidade. Para uso pessoal (instalada a partir do Android Studio ou de um APK) não há problema.
- Ainda não tem *wake word* («Ok Cláudio» sempre a ouvir): ativas a escuta pelo botão de acessibilidade. Uma escuta contínua gastaria bateria e exigiria um serviço em primeiro plano.
