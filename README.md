# Lume - Android Assistant

[![CI](https://github.com/tiheat/lume-android-assistant/actions/workflows/ci.yml/badge.svg)](https://github.com/tiheat/lume-android-assistant/actions/workflows/ci.yml)

Assistente de voz para Android: diga **"Hey Jarvis"**, fale o pedido em português e ouça a
resposta de um LLM OpenAI-compatible (ex.: LiteLLM). Wake word (openWakeWord) e VAD rodam no
aparelho; a transcrição roda no aparelho (Whisper tiny, padrão) ou, se escolhido nas
Configurações, no LiteLLM (`/v1/audio/transcriptions`, bem mais preciso; ver
[docs/stt.md](docs/stt.md)). Kotlin + Jetpack Compose (Material 3),
módulo único `:app`, minSdk 26, compileSdk/targetSdk 37 (Android 17; [ADR 0022](docs/decisions/0022-target-sdk-37.md)).

Interface **Lume v2** (Design System próprio em `ui/designsystem`): 4 temas — Creme (padrão), Maré,
Lavanda e Floresta — em claro/escuro com modo Seguir o sistema/Claro/Escuro (Configurações →
Aparência), carinha do assistente em todos os estados e fonte Nunito. Especificação e mapa da
implementação: [`docs/design/lume-v2/`](docs/design/lume-v2/README.md); regras: [`docs/design/README.md`](docs/design/README.md).

## Fluxo

```
Stopped ─start─▶ Preparing ─▶ Listening ─"Hey Jarvis"─▶ Capturing ─fim de fala─▶ Transcribing
                 (baixa/carrega   (wake word)                 (VAD, mesmo mic)          (Whisper ou LiteLLM,
                                                                                         mic solto)
                  modelos)          ▲                                                    │
                                    │                                                    ▼
                                    └──── reabre o mic ◀── Speaking ◀── Thinking ◀── texto
                                          (+300 ms)        (TTS frase   (LLM em
                                                            a frase)     streaming)
```

- **Um único `AudioRecord`** (`AudioCapture`, 16 kHz mono, blocos de 100 ms). No
  `Listening` cada bloco vai para a wake word; depois da wake word o mesmo fluxo passa ao VAD
  (Silero) até `SpeechEnded`, sem reabrir o microfone. Um bipe curto marca o início.
- O microfone é **solto** durante transcrição, LLM e fala, e reaberto quando a fala termina.
- A resposta chega em streaming: aparece na tela enquanto chega e o `StreamingTts`
  (`SentenceChunker` + `TextToSpeech` nativo pt-BR) fala frase a frase.
- Também dá para **digitar**: com a escuta ligada o texto segue o mesmo caminho (com voz);
  com ela desligada a resposta sai só na tela.

### Decisões

| Tema | Decisão |
|---|---|
| Barge-in | Não há: o microfone fica fechado enquanto transcreve/pensa/fala (evita o eco do alto-falante disparar KWS/VAD). Interrompe-se pelo botão **Cancelar** (tela ou notificação). |
| Foco de áudio | `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` (`USAGE_ASSISTANT`) da wake word até voltar a escutar: música de outros apps abaixa. Perder o foco (ligação) cancela a interação. Foco **recusado** (ligação em curso): sem bipe, tom nem fala — a resposta fica só na tela, com aviso. |
| Wake lock | `PARTIAL_WAKE_LOCK` (`Lume:listening`) durante a sessão inteira, inclusive em Listening, para a escuta seguir com a tela apagada. Renovado a cada 5 min (o lock tem teto de 10 min) e solto em todos os caminhos (parar, erro, invocação atendida). |
| Sinais sonoros | Bipe curto depois da wake word; tom grave de erro (`TONE_PROP_NACK`, 350 ms) quando a interação de voz falha (nada ouvido, texto vazio, sem configuração, LLM, resposta vazia, sem voz, teto de tempo) ou a sessão para por falha. Texto digitado sem sessão não toca. |
| Teto da resposta | `replyTimeoutMs` = 120 s para Thinking + Speaking (LLM travado, TTS sem fim): para a fala e volta a escutar com aviso. Além do teto total, cada trecho do TTS tem teto proporcional ao texto (15–60 s, parametrizável; frases longas são divididas em trechos de até 240 caracteres e o `onRangeStart` renova o watchdog de um TTS lento que progride); o timer vale só para a cabeça da fila e não reinicia ao enfileirar/remover frases atrás. Se o TTS morrer/atualizar sem `onDone`, ou der erro, o watchdog para a fala, desliga e recria o `TextToSpeech` e o microfone reabre bem antes de 120 s; falha de inicialização também é tentada de novo na próxima fala. O TTS usa `USAGE_ASSISTANT`/`CONTENT_TYPE_SPEECH`. |
| Histórico | Só em memória: as últimas 10 trocas completas vão ao LLM, mais o system prompt das Configurações (acrescido do prompt base de voz). A tela guarda até 100 mensagens; **Limpar** zera tudo. Resposta cancelada no meio não entra no contexto. |
| Voz e markdown | O prompt base (`VoiceSystemPrompt`) pede português natural em texto simples, sem markdown, emojis ou links. Na defesa extra, `SpeechTextSanitizer` limpa markdown, emojis, símbolos decorativos e URLs antes do TTS (em `StreamingTts` e `AndroidTtsSynthesizer`), sem alterar o texto exibido nem o histórico. |
| Voz (TTS) | Padrão: TextToSpeech do Android (pt-BR, no aparelho). Opcional: voz mais natural pelo `/v1/audio/speech` do LiteLLM (`openai/gpt-4o-mini-tts`, estilos do Lume, voz e tom configuráveis), frase a frase com prefetch e volta automática para a voz do aparelho em falha ou sem rede. Ver [docs/tts-litellm.md](docs/tts-litellm.md). |
| Captura | Desiste se ninguém falar em 6 s depois da wake word; teto de 25 s por comando (o VAD já corta em 20 s de fala contínua). O comando leva 300 ms de áudio anteriores ao início marcado pelo Silero (sem isso a 1ª palavra era cortada). |
| Transcrição | **No aparelho** (padrão, privado) ou **LiteLLM** (opt-in: o áudio do comando sai do aparelho). No LiteLLM (timeout total 12 s), falha do servidor cai no Whisper do aparelho com aviso curto, sem tom; rede/timeout pausam o remoto por 60 s. Ver [docs/stt.md](docs/stt.md). |
| Reabertura | 300 ms depois do fim do TTS (cauda do alto-falante). |
| Ciclo de vida | `start()`/`stop()` serializados por um `Mutex`: um stop no meio de um start não deixa sessão órfã com o microfone aberto. Motores criados durante um stop no "Carregando" são fechados na hora. |
| Erros | Da interação (sem configuração, rede/HTTP, resposta vazia, TTS indisponível, transcrição vazia): aviso na tela e volta a escutar. Da sessão (download/carga dos modelos, microfone): estado **Erro** (“Escuta indisponível”) com **Tentar novamente**. |
| Rede/privacidade | **Release só HTTPS:** manifest com `usesCleartextTraffic="false"`; validação, `SettingsRepository` e `OpenAiChatClient` rejeitam `http://` com aviso em pt-BR, e os endpoints LLM/TTS/STT passam pela mesma política (`OpenAiEndpoints`). **Debug** sobrescreve para `true` em `src/debug/AndroidManifest.xml` e aceita `http://` com aviso, só para LiteLLM local. Modelos baixam sempre por `https://`. Ver [ADR 0014](docs/decisions/0014-https-rede.md). |
| Monitoramento | **Sentry** (erros, crashes JVM/nativos, ANR, tracing 1.0 em debug / 0.1 em release, logs só pela API). DSN fora do git (`SENTRY_DSN` ou `sentry.dsn` no `local.properties`; sem DSN o SDK não sobe). Sem PII, sem Session Replay, screenshot ou view hierarchy; `SentryScrubber` limpa URLs, tokens, hosts, IPs e e-mails de tudo que é enviado. Nunca vão áudio, transcrição, prompt, histórico nem Configurações. Ver [docs/sentry.md](docs/sentry.md) e [ADR 0018](docs/decisions/0018-sentry.md). |

Parâmetros em `AssistantConfig` (`core/AssistantState.kt`).

Registro versionado de decisões, validações e pendências (ADRs): [`docs/decisions/README.md`](docs/decisions/README.md).
Decisões e planos novos devem ser registrados ou atualizados lá no mesmo PR que os implementa.

## Escuta sempre ligada

Switch **Sempre ouvindo** na tela principal (preferência no DataStore, `always_listening`).
Ligado, o app ouve "Hey Jarvis" com a tela apagada e o app fechado:

- **Serviço**: `AssistantService` (FGS `microphone`) é `START_STICKY`. Se o sistema matar o
  processo, ele é recriado e volta a escutar. Tirar o app dos recentes não para a escuta
  (`onTaskRemoved`); com o modo desligado ("Iniciar escuta" sob demanda), para.
- **Restauração**: `ListeningRestoreReceiver` em `BOOT_COMPLETED` e `MY_PACKAGE_REPLACED`
  (atualização do app). O `BOOT_COMPLETED` só chega depois do **1º desbloqueio** após reiniciar:
  o app não é directBootAware, e DataStore e modelos ficam no armazenamento
  credencial-encriptado. Antes disso não há escuta.
- **Falhas** (ex.: microfone ocupado por uma ligação): a sessão é tentada de novo com espera
  crescente (30 s, 1, 2, 4, 8, até 10 min), com a notificação de pé ("Tentando de novo em…").
- **Rede medida (4G/5G):** a restauração automática (boot, atualização, sticky e retry do
  serviço) não baixa os modelos (~110 MB) sem o usuário ver. Ela consulta
  `ConnectivityManager.isActiveNetworkMetered`; se faltar modelo e a rede estiver medida, adia,
  mostra "Aguardando Wi-Fi para baixar os modelos de voz (~110 MB)…" na notificação e tenta de
  novo com espera crescente (30 s … 10 min). A rede é rechecada a cada arquivo/bloco do
  download: se o Wi-Fi cair para 4G no meio, o download automático aborta, apaga o `.part` e
  adia; estado de rede desconhecido/exceção conta como medida (fail-closed). Quando os modelos
  já estão no disco, restaura normalmente mesmo em 4G. O uso manual na UI (**Iniciar
  escuta**/invocação) não é bloqueado e pode baixar na rede atual. O mesmo guarda existe em
  `SherpaVoiceEngineLoader.ensureModels` (`ModelDownloadMode.UNMETERED_ONLY` nos caminhos
  automáticos, `ALLOW_METERED` no manual).
- **Parar** (notificação ou botão "Parar escuta") desliga também o modo, senão ele voltaria
  no boot. "Forçar parada" nos ajustes do Android também desliga até o app ser aberto de novo:
  o sistema não reinicia nada de um app parado à força.
- **Android 14/15**: FGS de microfone iniciado do background é mais restrito. No Android 15
  (targetSdk 35), `BOOT_COMPLETED` não pode iniciar FGS de microfone. Se o início for recusado,
  aparece a notificação **Escuta pausada — toque para reativar**: um toque na notificação é
  isenção válida. No Galaxy A32 (Android 13) a restauração funciona sozinha, inclusive com a
  tela bloqueada, e o microfone não fica silenciado (o app é o assistente digital; ver abaixo).
- **Bateria**: a tela avisa se o app está sob otimização de bateria e pede a isenção
  (`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`). Na Samsung, também:
  1. Configurações → Bateria e cuidados do aparelho → Bateria → Limites de uso em segundo
     plano: tirar o Lume de "Apps em suspensão" e "Apps em suspensão profunda" e colocar
     em "Apps que nunca são suspensos";
  2. Configurações → Apps → Lume → Bateria: "Sem restrições";
  3. Recentes: tocar no ícone do Lume → "Manter aberto" (cadeado).
  Os mesmos passos aparecem em Configurações → *Escuta sempre ligada*.
- **Memória**: só a wake word fica carregada escutando. VAD e Whisper são criados a cada
  interação: o Whisper carrega em paralelo com a captura e é solto logo depois da transcrição,
  antes do LLM. Na invocação pelo sistema a wake word nem carrega, e a captura começa ~1 s
  depois do gesto. Com o KWS sherpa (motor antigo) o A32 tinha heap nativo ~33 MB e PSS
  ~105 MB escutando; o openWakeWord (3 modelos de ~1,2 MB) ainda não foi medido no A32.
- **Consumo**: com o KWS sherpa (motor antigo; A32, 3 min com a tela apagada e Doze profundo
  forçado) o processo usava ~42% de um núcleo, quase tudo na decodificação contínua do KWS, e o
  batterystats estimava ~31 mAh/h para o app. O openWakeWord gasta 1,8% de um núcleo do host
  no emulador arm64 (`OpenWakeWordDeviceTest.custoDeCpuEMemoriaEmEscutaContinua`; 60 s de
  áudio em 1,1 s); **no A32 ainda falta medir** (estimativa: bem abaixo dos 42%). Em Doze o
  wake lock segue válido (FGS) e o microfone continua gravando.

Testar sem UI (ex.: aparelho com PIN): `AlwaysListeningControlDeviceTest` liga/desliga o modo
(`adb shell am instrument -w -e class com.tiago.androidassistant.service.AlwaysListeningControlDeviceTest
-e alwaysListening true …`), e `adb install -r app-debug.apk` dispara a restauração
(`MY_PACKAGE_REPLACED`). Atenção: o fim do `am instrument` faz "Forçar parada" do app.

## Assistente padrão do Android

O app pode ser o **assistente digital** do sistema (`RoleManager.ROLE_ASSISTANT`), via
`VoiceInteractionService` do SDK público. Nada de API privilegiada: o hotword do sistema
(`HotwordDetectionService`/`AlwaysOnHotwordDetector`) exige app de sistema, então a wake word
continua sendo a do próprio app (openWakeWord), com a escuta ligada.

**Só no Android 12+ (API 31).** Até o Android 11 o sistema usa o `recognitionService` do
assistente escolhido como reconhecedor de voz padrão, e o do app é um stub que só responde erro:
escolher o app quebraria a digitação/ditado por voz dos outros apps. Por isso o
`AssistantInteractionService`, a `AssistantSessionService` e o `AssistantRecognitionService`
ficam desligados no manifest por `@bool/voice_assistant_supported` (`values` = false,
`values-v31` = true); o app nem aparece em *Assistente digital* até o 11 e a seção das
Configurações só explica isso. Estado gravado por versões antigas (`ENABLED` explícito deixado pelo
religamento) venceria o manifest: `LegacyAssistantCleanup` volta esses componentes a `DEFAULT`
(`DONT_KILL_APP`) ao abrir o app, ao subir a escuta e no boot/atualização. Se o reconhecedor padrão
ainda for o stub (o app não pode mudar `voice_recognition_service`), a seção orienta e abre
*Entrada de voz*. Wake word, escuta em primeiro plano, restauração e o painel pela
notificação (ou direto, se o usuário tiver dado "Aparecer sobre outros apps", até o Android 14) continuam em todas as versões (minSdk 26). Ver
[ADR 0016](docs/decisions/0016-assistente-android-12-voice-service.md).

- **Escolher**: Configurações do app → *Assistente padrão do Android* → **Escolher assistente
  digital**. O pedido pelo RoleManager não mostra diálogo para este papel (o sistema recusa na
  hora), então a tela abre `ACTION_VOICE_INPUT_SETTINGS` (no Galaxy: *Aplic. auxílio aparelho*;
  fallback *Apps padrão*). Escolha **Lume** e confirme.
- **Invocar**: botão/gesto de assistente do sistema (ex.: segurar o botão Início/gesto do canto;
  `adb shell input keyevent KEYCODE_ASSIST`), com o app em segundo plano, com a tela bloqueada
  ou apagada. A `AssistantSession` abre a `AssistActivity`: painel inferior translúcido que
  aparece sobre a tela de bloqueio e acende a tela.
- **Fluxo**: a invocação já é explícita, então o painel captura o comando sem "Hey Jarvis". Sem
  escuta ligada, abre uma sessão de **uma interação** (`AssistantController.invoke`): o
  microfone abre já durante a carga dos motores (~3 s; o que for dito entra no buffer), o
  prazo de 6 s sem fala conta a partir do bipe, e no fim (resposta falada, erro ou nada ouvido)
  microfone, motores, wake lock e serviço são soltos. Com a escuta contínua ligada, a invocação
  só antecipa a próxima interação e a escuta continua depois. Invocar durante uma resposta
  interrompe e escuta de novo.
- **"Hey Jarvis" com o app fora da tela** (outra tela, home, tela bloqueada ou apagada): a
  detecção abre o mesmo painel via `VoiceInteractionService.showSession()` (o sistema mantém o
  serviço do assistente vinculado com permissão de abrir atividades em segundo plano). O painel
  só acompanha a interação já iniciada, sem invocar de novo. Com a tela principal visível, nada
  abre por cima. Sem o papel de assistente, cai numa notificação com full-screen intent: abre
  o painel com a tela bloqueada ou apagada e vira heads-up com o aparelho em uso (no Android
  14+ o full-screen intent pode estar negado e fica só o heads-up). A tela fica acesa só durante
  a interação; com a tela apagada, o painel sai ao fim da resposta para não reaparecer sobre o
  bloqueio. Teste: `WakeSurfaceDeviceTest` (`-e wakeSurface true`, emulador).
- **Privacidade com o aparelho bloqueado**: com a tela bloqueada (ou apagada), a interação não
  manda a conversa anterior ao LLM — só as trocas do período de bloqueio atual no mesmo painel;
  desbloquear ou apagar a tela (mesmo sem falar com o assistente), fechar o painel ou uma nova
  invocação descarta esse contexto, e desbloqueado o histórico
  normal (que também guarda o que foi dito bloqueado) volta. Ver
  [ADR 0008](docs/decisions/0008-assistente-painel-continuidade.md).
- **Serviço de voz desvinculado**: depois de uma parada forçada (Forçar parada, `am instrument`,
  algumas atualizações) o sistema mantém o app como assistente, mas não religa o serviço de voz
  (`dumpsys voiceinteraction`: `mBound=true mService=null`); sem ele nem a sessão nem o botão de
  assistente abrem. O app se recupera **só sob evidência** (`VoiceRebindPolicy`): quando "Hey
  Jarvis" dispara com o app fora da tela, o app é o assistente, o serviço continua sem vínculo
  depois de 30 s do processo no ar (no boot o sistema pode demorar a vincular) e nenhuma tela do
  app/painel está visível, alterna o estado declarado do próprio componente do serviço entre
  DEFAULT e ENABLED (continua habilitado), o que faz o sistema religar o serviço; a sessão abre
  em ~1 s. No máximo um pedido a cada 15 s; não há mais verificação ao abrir o app ou ao subir a
  escuta. Cada decisão vai para o log com a contagem (`adb logcat -s WakeSurface`:
  `religar serviço de voz (wake word): REQUEST #1; acumulado={…}`). Dentro da carência, a wake
  word espera até 3 s o sistema vincular sozinho e, se não vier, usa o fallback: painel direto
  com "Aparecer sobre outros apps" (até o Android 14) ou a notificação. Uma falha ao alternar o
  componente fica no log e não consome o intervalo de 15 s.
  **Notificações desligadas** (`POST_NOTIFICATIONS` negada ou canal desligado) e sem "Aparecer
  sobre outros apps": não há superfície visual. O app não pede permissão a partir do segundo
  plano; a interação segue só por voz (a resposta é falada), o log registra
  `painel da wake word sem superfície: notificações desligadas` e o painel aparece ao abrir o
  app. As notificações são pedidas ao tocar **Iniciar escuta**.
  Sem o papel de assistente, com o aparelho em uso, o painel só abre direto se o usuário der
  "Aparecer sobre outros apps" (até o Android 14); senão fica a notificação (tocar abre).
  Teste: `VoiceServiceRebindDeviceTest` (`-e wakeSurface true`, emulador).
- **Painel (Lume v2)**: só **Abrir** (primário) e **Fechar**. **Fechar** e **tocar fora** param a
  fala, cancelam o turno e fecham; **arrastar para cima** no topo da folha (≥ 96 dp ou ≥ 600 dp/s)
  equivale a **Abrir**: encerra a invocação, para a fala e abre o app. Em erro não há retry no
  painel (feche e chame de novo). Voltar/Home encerram a sessão da invocação como antes; apagar a
  tela pelo botão de energia não corta a resposta em curso. A tela fica acesa só enquanto há sessão.
- **Sem ser o assistente padrão**: Configurações → *Abrir o painel sem ser o assistente padrão*
  mostra o estado de "Notificações em tela cheia" (Android 14+) e "Aparecer sobre outros apps" (só
  até o Android 14) com atalhos para os ajustes; nada é pedido automaticamente.
- **Tela bloqueada**: a resposta é falada e mostrada no painel, que só exibe a troca desta
  invocação; histórico e Configurações (API key) ficam no app, e **Abrir** pede o
  desbloqueio (`requestDismissKeyguard`).
- **Contexto da tela**: desligado (`setDisabledShowContext`): o assistente não recebe
  `AssistStructure` nem screenshot do app em uso.

Limitações: sem hotword do sistema (a escuta com a tela apagada é a do próprio app, ver
*Escuta sempre ligada*); o `recognitionService` exigido pelo schema é um stub que responde erro
(no Android 12+ o atributo não tem efeito e o reconhecedor padrão continua o do sistema; até o
11 ele viraria o reconhecedor padrão, por isso o assistente digital fica desligado nessas
versões); depois de uma parada forçada, o botão de assistente só volta a funcionar após uma wake
word fora da tela (ou troca de assistente/atualização); sem entrada de texto no painel.

## Arquitetura

| Pacote | Conteúdo |
|---|---|
| `core/` | `AssistantController` (máquina de estados, `StateFlow<AssistantState>`, conversa, avisos), portas (`Microphone`, `VoiceEngineLoader`, `AudioFocus`, `WakeCue`) e as implementações Android (`AudioCaptureMicrophone`, `SherpaVoiceEngineLoader`, `SttRoutingEngineLoader` (escolhe o STT pelas Configurações), `AndroidAudioFocus`, `ToneWakeCue`). |
| `audio/` | `AudioCapture` (fan-out), `wake/` (`OpenWakeWordDetector` + `OwwModelStore`, padrão; KWS sherpa-onnx `SherpaKwsWakeWordDetector` + `KwsModelStore`, alternativo), `vad/` (Silero, com pre-roll), `stt/` (Whisper tiny INT8 + `ModelStore`; `OpenAiTranscriptionClient`/`RemoteSpeechRecognizer` para o LiteLLM e `FallbackSpeechRecognizer`), `tts/` (`AndroidTtsSynthesizer`, `SpeechTextSanitizer`, `SentenceChunker`, `StreamingTts`). |
| `llm/` | `OpenAiChatClient`: `POST {baseUrl}/v1/chat/completions` com SSE; `VoiceSystemPrompt` monta o prompt base de voz + o personalizado. |
| `data/` | `SettingsRepository` (DataStore) e `SecretStore` (API key cifrada com AES-GCM no Android Keystore). |
| `voice/` | `AssistantInteractionService` (VoiceInteractionService), `AssistantSessionService`/`AssistantSession`, `AssistantRecognitionService` (stub do schema), `AssistActivity` (painel da invocação) e `AssistantRole` (estado do papel e seletor). Metadata em `res/xml/voice_interaction_service.xml`. |
| `service/` | `ListeningPolicy` (regras do modo sempre ligado: restaurar, recentes, novas tentativas), `ListeningRestoreReceiver` + `ListeningRestoreNotification` (boot/atualização, fallback "toque para reativar"). |
| `service/` (serviço) | `AssistantService`: foreground service `microphone` dono da sessão; notificação com o estado, **Parar** e, durante uma interação, **Cancelar**. |
| `ui/` | `AssistantScreen` + `AssistantViewModel` (estado, conversa, permissões) e `SettingsScreen`. |
| `AppContainer` | DI manual por processo; só guarda o `applicationContext`. |

O controlador roda num dispatcher de uma thread (`Dispatchers.Default.limitedParallelism(1)`):
o estado é serializado e wake word/VAD ficam fora da main thread.

**Modelos** (baixados na 1ª escuta para `filesDir/models`, com tamanho + SHA-256 conferidos):
openWakeWord v0.5.1 "hey_jarvis" (~3,7 MB, GitHub Releases), Whisper tiny INT8 + Silero VAD
(~104 MB, Hugging Face/GitHub). Use Wi-Fi na primeira vez; o download automático (restauração
do modo sempre ouvindo) só acontece em rede não medida, e o manual pode baixar em 4G/5G sob
decisão do usuário. O KWS gigaspeech 3.3M (~6 MB, ModelScope) só é baixado se o motor
alternativo for escolhido.

## Wake word: openWakeWord

**Decisão**: o motor padrão é o [openWakeWord](https://github.com/dscripka/openWakeWord) com o
modelo pré-treinado `hey_jarvis_v0.1` (`audio/wake/OpenWakeWord.kt`, `WakeEngine.OPEN_WAKE_WORD`
no `AppContainer`). O KWS open-vocabulary do sherpa-onnx (gigaspeech 3.3M e zh-en) disparava com
TTS mas não com a voz real do usuário no A32 (0–1 de 3 falas claras, mesmo com limiar/boost
baixos, e falsos positivos em frases pt). No mesmo conjunto offline (3 falas reais, 3 TTS,
11 negativos pt), o openWakeWord acertou 3/3 reais (scores 0,86–0,98) e 3/3 TTS, com negativos
≤ 0,21. O KWS sherpa continua no código como `WakeEngine.SHERPA_KWS` (troca de uma linha no
`AppContainer`). Plano B: microWakeWord `hey_jarvis` (Apache-2.0; 2/3 reais, negativos ≤ 0,004).

**Licença e atribuição do modelo**: os três modelos pré-treinados do openWakeWord v0.5.1 usados
pelo app (`hey_jarvis_v0.1.onnx`, `melspectrogram.onnx` e `embedding_model.onnx`) são
© David Scripka, sob **[CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/)**:
só **uso não comercial**, com atribuição, e derivados sob a mesma licença — o README oficial
licencia **todos os modelos pré-treinados incluídos** sob CC BY-NC-SA 4.0
([License](https://github.com/dscripka/openWakeWord/blob/v0.5.1/README.md#license)). O código do
openWakeWord é Apache-2.0; `OpenWakeWordDetector`/`OnnxOwwInference` são adaptação/reimplementação
em Kotlin do pipeline de inferência, com crédito preservado em `OpenWakeWord.kt`. Por isso
**nenhum modelo vai no repositório nem no APK**: o app baixa os 3 arquivos em runtime de
`github.com/dscripka/openWakeWord/releases/download/v0.5.1/` para `filesDir/models/oww-0.5.1/`,
com URL, tamanho e SHA-256 fixados em `OwwModelCatalog`. Uso comercial do app exigiria treinar
modelos próprios ou trocar por modelos de licença permissiva (ex.: microWakeWord, Apache-2.0).
Avisos, textos completos e atribuições consolidados em
[`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md), `app/src/main/assets/licenses/` e
[ADR 0015](docs/decisions/0015-licencas-e-atribuicoes.md).

**Como roda** (igual ao `AudioFeatures` da biblioteca Python, com scores idênticos aos da
referência no WAV real): a cada 1280 amostras (80 ms), mel-espectrograma das últimas
1280 + 480 → buffer de 76 frames → embedding de 96 → classificador sobre os últimos 16
embeddings (~1,3 s). Dispara com score ≥ `OwwConfig.threshold` (0,5) e tem refratário de 1,5 s.
Alimentado pelo mesmo `AudioRecord` (fan-out do `AudioCapture`).

**ONNX Runtime**: os 3 modelos do openWakeWord rodam no ORT Java oficial
(`com.microsoft.onnxruntime:onnxruntime-android` **1.28.0**; nos testes JVM, `onnxruntime` desktop
com a mesma API). Para não haver dois `libonnxruntime.so` no APK, o sherpa-onnx (VAD/Whisper)
passou para a variante do AAR com ORT **linkado estático**
(`sherpa-onnx-static-link-onnxruntime-2.0.4.aar`, `mise run deps`); essa variante embute
**ONNX Runtime 1.28.2** dentro de `libsherpa-onnx-jni.so` (o ORT Java do openWakeWord continua
1.28.0; as duas versões ficam separadas em `THIRD_PARTY_NOTICES.md` — evidência: `strings` do AAR
com `1.28.2` e `VERS_1.28.2`), e ainda traz um `lib/x86/libonnxruntime.so`, excluído em
`packaging.jniLibs` (x86/armv7 já ficam fora do `abiFilters`). Alternativa descartada:
reaproveitar o `libonnxruntime.so` 1.28.2 do AAR dinâmico do sherpa com o JNI do ORT Java 1.28.0
(economizaria ~12 MB por ABI, mas mistura builds de ORT diferentes). **Tamanho**: APK debug
~131 MB (arm64 ~55 MB de `.so` + x86_64 ~65 MB, sem compressão); antes ~90 MB (estimativa pela
soma das `.so`: +18 MB em arm64). Se pesar, tirar `x86_64` do `abiFilters` (só serve a emulador
x86; o emulador local é arm64) corta ~65 MB.

**Diagnóstico e calibração** (só build debuggable, logcat `Assistant`):

- `KWS diag: rms=… pico=… scoreMax=…` a cada 5 s, e uma linha `KWS diag: score=… t=… s` por
  pico de score ≥ 0,1 (quase-acertos e falsos positivos); `openWakeWord: limiar …` ao carregar.
  Esses logs não gravam áudio.
- **Gravação de áudio é opt-in e fica desligada por padrão, mesmo em build debug:** nenhum WAV
  é criado ou regravado enquanto `files/diag/wake.conf` não pedir explicitamente. A config é
  relida a cada início de escuta e a cada janela de 30 s (desligar o opt-in para a gravação na
  janela seguinte; para apagar o que já foi gravado, remova `files/diag`). Com o opt-in
  desligado, um `kws_last.wav` (e `.tmp`) legado de build debug antiga é removido na janela
  seguinte; `collect/` já era opt-in e não é apagado automaticamente.
- `files/diag/wake.conf` (formato `chave=valor`):
  ```sh
  # só afinar o limiar, sem gravar áudio:
  adb shell "run-as com.tiago.lume sh -c 'mkdir -p files/diag && printf \"threshold=0.5\n\" > files/diag/wake.conf'"
  # diagnóstico com áudio (opt-in): últimos 30 s em kws_last.wav + janelas em collect/:
  adb shell "run-as com.tiago.lume sh -c 'mkdir -p files/diag && printf \"dump=1\ncollect=1\nmax_files=60\n\" >> files/diag/wake.conf'"
  ```
  `threshold` muda o limiar sem recompilar e não ativa gravação. `dump=1` grava só
  `files/diag/kws_last.wav` (~0,92 MiB, últimos 30 s, sobrescrito atomicamente a cada janela —
  tamanho fixo). `collect=1` também grava cada janela de 30 s em
  `files/diag/collect/kws_<epochMs>.wav` e poda as mais antigas, mantendo no máximo `max_files`
  (padrão 60 ≈ 55 MiB; faixa 1–1000). WAVs `.tmp` órfãos com mais de 10 min são removidos em
  `diag/` e em `collect/`.
- `mise run wake-diag-pull` puxa `files/diag` para `app/build/wake-diag` (se `files/diag` ainda
  não existir, apenas avisa e termina sem erro), e `mise run wake-score`
  (ou `WAV=arquivo-ou-pasta mise run wake-score`) roda o detector real na JVM e lista os picos de
  score por arquivo e quantos passam de cada limiar candidato (0,2 a 0,8). O padrão do
  `wake-score` é `app/build/wake-diag/files/diag/collect` (de `collect=1`); com só `dump=1`, use
  `WAV=app/build/wake-diag/files/diag/kws_last.wav mise run wake-score`.

**Permissões**: `RECORD_AUDIO` (obrigatória) e `POST_NOTIFICATIONS` (Android 13+, só para a
notificação aparecer) são pedidas ao tocar **Iniciar escuta**. O serviço só sobe a partir da
UI visível, como exige o Android 14 para FGS de microfone.

## Sentry

Monitoramento de erros, crashes, ANR, tracing e logs com privacidade de app de voz
([ADR 0018](docs/decisions/0018-sentry.md)). Para reportar de um build local, ponha o DSN no
`local.properties` (fora do git) e instale normalmente:

```properties
sentry.dsn=https://<chave>@o<org>.ingest.us.sentry.io/<projeto>
```

Sem DSN o SDK não inicializa (é o caso do CI de PR e dos testes). O build de release recebe
`SENTRY_DSN`, `SENTRY_ENVIRONMENT` (opcional) e `SENTRY_AUTH_TOKEN` (mapping do R8, só com minify)
por variáveis de ambiente vindas de secrets. Contrato, o que é ou não enviado e a regra para código
novo: [docs/sentry.md](docs/sentry.md).

## Requisitos

- JDK 17 e Gradle 9.6.1 via `mise install` (ver `mise.toml`); AGP 9.5.3 com Kotlin embutido ([ADR 0028](docs/decisions/0028-agp-9-r8-otimizado.md))
- Android SDK com `platforms;android-37.0` e `build-tools;37.0.0` (`ANDROID_HOME` apontando para o SDK)
- O AAR do sherpa-onnx 2.0.4 (variante com ORT estático) não está no Maven Central: `mise run deps` baixa para `app/libs/` (SHA-256 conferido); as outras tasks já dependem dela.
- Os testes JVM do openWakeWord usam os modelos reais: `mise run oww-models` baixa em `app/build/oww-models` (dependência de `test`/`check`; sem eles o teste é pulado).

## CI (GitHub Actions)

Os workflows de PR/`main` não precisam de secrets; só o build de release (tag/manual) e a promoção usam secrets opcionais
([abaixo](#build-de-release-e-publicação-na-play)). Os workflows ficam em `.github/workflows/`:

- **`ci.yml`** — roda em **pull_request** para `main`, em **push** apenas na `main`
  (validação pós-merge) e manualmente (`workflow_dispatch`); push em branch de feature não
  dispara, só o PR. No
  `ubuntu-latest`, instala JDK 17 e Gradle pelo `mise.toml` (`jdx/mise-action`), os componentes
  do Android SDK (`platform-tools`, `platforms;android-37.0`, `build-tools;37.0.0`), usa cache do
  Gradle (`gradle/actions/setup-gradle`) e cache de `app/libs` + `app/build/oww-models` (chave
  pelo hash do `mise.toml`), e roda `mise run check` (`testDebugUnitTest` com os modelos reais do
  openWakeWord, `assembleDebug` e `lintDebug`). Publica como artefato o APK debug, os relatórios
  de teste e o `lint-results-debug.html` (retenção de 7 dias). Estimativa: ~3–6 min no primeiro
  run (cache frio) e ~2–4 min com cache.
- **`design-guardrails.yml`** — mesmos gatilhos do CI principal: **pull_request** para `main`,
  **push** só na `main` e `workflow_dispatch`; roda `mise run design-check`.
- **`android-instrumented.yml`** (E2E no emulador; estratégia no
  [ADR 0017](docs/decisions/0017-testes-e2e-ci.md), cenários em
  [docs/e2e-roteiro-device.md](docs/e2e-roteiro-device.md)) — em **pull_request** para `main` e
  **push** na `main` (filtro `paths` para `app/**`, `gradle/**`, workflow/scripts, `mise.toml` e
  build raiz) roda o **smoke** (`@Smoke`) num emulador API 35 (`google_apis`, `x86_64`, `pixel_6`)
  com KVM e AVD em cache, o passe de **permissão negada** e o **smoke de release**, na mesma sessão
  do emulador (`.github/scripts/ci-emulator-session.sh`). **Nightly** (todo dia, 06:23 UTC) e
  manual (`workflow_dispatch`, `suite=full`): **suíte completa** (tudo menos `@DeviceOnly`) +
  **ciclo de vida** (`install -r`, `kill -9`, tela apagada, boot simulado) em **matriz API
  26/30/35** (release no 35; só o AVD do 35 em cache). Modelos de voz (~114 MB) em cache
  (`mise run device-models`) e semeados em `filesDir/models` via `run-as` (só o que falta);
  `DeviceModelsAndroidJUnitRunner` confere o seed. `.github/scripts/ci-check-results.sh` falha se
  uma classe inteira foi pulada, com exceções explícitas por suíte/API (`wakeSurface` só no 35).
  Artefatos `e2e-smoke-api35`/`e2e-full-api<N>`: relatórios, XMLs, logcat, métricas
  (`E2E_METRIC`), sondagem do TTS e, por teste que falhou, screenshot/pilha/logcat/dumpsys; o
  resumo aparece na página do job. Inputs do dispatch: `suite`, `test_class` (validado por
  regex) e `wake_surface`. O `workflow_dispatch` (inclusive `suite=full`) só aparece depois que
  o workflow estiver na `main`. Os scripts e2e trocam o **assistente padrão** do aparelho e
  restauram o anterior no fim; se algo ficar trocado num aparelho real, volte em Configurações →
  Apps → Apps padrão → App assistente digital (detalhes em
  [docs/e2e-roteiro-device.md](docs/e2e-roteiro-device.md#o-que-os-scripts-mudam-no-aparelho-e-como-volta)).

Validação local do YAML e como disparar:

```sh
actionlint .github/workflows/*.yml
# Depois de publicar o workflow (na main ou abrindo PR de uma branch para main):
gh workflow run ci.yml
gh workflow run android-instrumented.yml -f suite=full   # nightly sob demanda (matriz 26/30/35)
gh workflow run android-instrumented.yml -f suite=smoke \
  -f test_class=com.tiago.androidassistant.e2e.E2eLlmDeviceTest
gh run watch
```

Para reproduzir o job principal localmente: `mise run check` (com Android SDK e
`ANDROID_HOME` configurados). `act` só é útil para checagem parcial, pois o runner em Docker
não traz o Android SDK/emulador do GitHub.

## Build de release e publicação na Play

Decisões e limitações no [ADR 0019](docs/decisions/0019-build-de-release.md). Resumo do fluxo:

1. **`version.properties`** é a fonte de verdade do `versionName` (`X.Y.Z`, série pré-1.0 começando
   em `0.1.0`; hoje `0.1.6` (anterior: `0.1.5`; última publicada na Play: `0.1.2`): a `v0.1.0` foi recusada pela Play por target API 35 e a `v0.1.1` foi uma tag intermediária não publicada, com target 37 mas sem os PRs #46 e #50). O `versionCode` é **derivado**: `major*10000 + minor*100 + patch` (`0.1.0` → `100`, `0.1.6` → `106`,
   `1.2.3` → `10203`; limites major ≤ 210, minor/patch ≤ 99). Para lançar, altere o arquivo num PR
   e, depois do merge na `main`, crie a tag: `git tag v0.1.6 && git push origin v0.1.6`.
2. **A tag `vX.Y.Z` dispara `release.yml`.** O job `plan` (sem secrets) confere que a tag aponta
   para um commit da `main`, que o `versionName` da tag é o de `version.properties` e que o
   `versionCode` é maior que o das outras tags; depois o job `release` espera a aprovação do
   environment **`release`**, compila e assina APK + AAB com a *upload key*, confere
   versionName/versionCode no APK e publica o artifact (14 dias).
3. **Envio ao internal testing (sempre, em toda tag):** o último passo envia o AAB à faixa `internal`
   pela Play Developer API, depois de conferir que o `versionCode` é maior que o maior já conhecido
   pela Play. Não há opção de pular: sem o secret `PLAY_SERVICE_ACCOUNT_JSON` (ou com credencial
   inválida, sem acesso ao app ou `versionCode` repetido) o run **falha antes do build**, e tag com
   `artifact=apk` ou `signing=debug` é recusada. Builds ad-hoc nunca vão à Play.
   **Confirmar o envio:** o run termina verde, o passo "Envia o AAB ao internal da Play" imprime
   `enviado X.Y.Z (código) à faixa internal`, o resumo do run diz "Enviado ao internal da Play: sim" e
   a versão aparece em *Play Console → Testes → Teste interno*. **Se a Play recusar** o upload, o run
   fica vermelho (sem GitHub Release), mas o AAB assinado continua no artifact (14 dias): baixe e
   envie manualmente no Console, ou corrija a causa e faça o re-run.
   Depois que tudo isso deu certo (inclusive o upload à Play, quando havia envio), o job
   **`github-release`** cria a **GitHub Release** da tag (título `vX.Y.Z`, notas com versionName,
   versionCode, commit e link do run, mais as notas geradas pelo GitHub). A release **não tem
   assets**: nenhum APK, AAB, mapping nem checksum é anexado (o binário fica só no artifact do
   Actions, 14 dias). Só em tag; nunca em ad-hoc, `dry_run` nem PR. É idempotente: se a release da
   tag já existe (re-run, dispatch com `ref` = tag), só confere o título e preserva notas e assets.
   Se o upload à Play falhar, o job `release` falha e **não** sai GitHub Release (ela sinaliza versão
   publicada); corrigida a Play, o re-run do workflow a cria. Só esse job tem `contents: write`, sem
   secrets e sem environment; o job `release` (com secrets) segue com `contents: read`.
4. **Promoção para closed/produção é um passo manual separado:** `promote.yml`
   (environment **`release-prod`**, aprovação do `tiheat`, confirmação digitada). Não compila nada;
   promove o mesmo `versionCode` que já está no internal.

O app é **privado por enquanto** (internal/closed testing); o release já sai com R8
([abaixo](#limitações)) e a produção ainda depende das pendências do ADR 0019.

```sh
# Release normal (envia sempre ao internal; aprove o environment `release` quando o run pedir)
git tag v0.1.0 && git push origin v0.1.0
gh run watch --repo tiheat/lume-android-assistant

# Validar a credencial da Play SEM subir versão: dry_run de uma tag existente (compila, valida credencial,
# acesso ao app e versionCode; nada é enviado). Numa tag já publicada, o log mostra
# "credencial e acesso ao app ok" e depois recusa o versionCode repetido: isso já prova o acesso.
gh workflow run release.yml --repo tiheat/lume-android-assistant --ref main -f ref=v0.1.2 -f dry_run=true

# Build ad-hoc (só commit já na main; nunca vai à Play)
gh workflow run release.yml --repo tiheat/lume-android-assistant --ref main -f artifact=both -f dry_run=true
gh run download --repo tiheat/lume-android-assistant <run-id>   # artifact release-<formato>-<versão>-<sha>-<assinatura>

# Promoção (closed testing padrão = alpha; production exige user_fraction)
gh workflow run promote.yml --repo tiheat/lume-android-assistant --ref main \
  -f tag=v0.1.0 -f to_track=alpha -f confirm="promover v0.1.0 para alpha"
gh workflow run promote.yml --repo tiheat/lume-android-assistant --ref main \
  -f tag=v0.1.0 -f to_track=production -f user_fraction=0.1 -f confirm="promover v0.1.0 para production"
```

O workflow roda em `push` de tag e `workflow_dispatch`; nunca em PR (nem de fork). Inputs do
`release.yml` (dispatch): `ref` (tag `vX.Y.Z` = modo release; branch/SHA = build ad-hoc),
`artifact`, `signing` (`auto`/`release`/`debug`),
`version_name`/`version_code` (só ad-hoc) e `dry_run` (compila e valida, inclusive
credencial e `versionCode` na Play em tag, sem publicar artifact, mapping nem enviar à Play).
Não existe input para pular o envio: toda tag vai ao internal.
Num push de tag, `artifact=both` e `signing=release` são fixos: sem a upload key o run falha.

### Environments (configuração no GitHub)

| Environment | Usado por | Aprovação | Refs permitidas | Secrets |
| --- | --- | --- | --- | --- |
| `release` (já criado em 23/12/2026) | `release.yml` | `tiheat` (*prevent self-review* desligado; admins sem bypass) | `main` (branch) e **tags `v*`** | keystore (4), `SENTRY_*`, `PLAY_SERVICE_ACCOUNT_JSON` |
| `release-prod` (criado, aprovador `tiheat`, só `main`) | `promote.yml` | `tiheat` | `main` | `PLAY_SERVICE_ACCOUNT_JSON` |

O push de tag roda com a ref `refs/tags/vX.Y.Z`, que a política "só `main`" do `release` recusaria.
A política de tags `v*` do `release` e o `release-prod` são configurados uma vez por quem é dono do
repositório (o `release-prod` já foi criado; os comandos servem para recriar/conferir):

```sh
gh api -X POST repos/tiheat/lume-android-assistant/environments/release/deployment-branch-policies \
  -f name='v*' -f type=tag
gh api -X PUT repos/tiheat/lume-android-assistant/environments/release-prod --input - <<'EOF'
{"wait_timer":0,"prevent_self_review":false,"reviewers":[{"type":"User","id":48189090}],
 "deployment_branch_policy":{"protected_branches":false,"custom_branch_policies":true},
 "can_admins_bypass":false}
EOF
gh api -X POST repos/tiheat/lume-android-assistant/environments/release-prod/deployment-branch-policies \
  -f name=main -f type=branch
gh api repos/tiheat/lume-android-assistant/environments/release --jq '.protection_rules'
```

A política de tags `v*` sozinha deixaria qualquer pessoa com escrita criar uma tag em commit fora da
`main`; por isso o `plan` recusa tags fora da `main` **antes** do job com secrets. A aprovação
protege contra disparo acidental, mas quem tem o token do dono aprova pela API: não deixe sessões de
agente aprovarem deployments do `release` nem do `release-prod`.

A promoção **substitui** as releases existentes da faixa de destino (a Play guarda uma lista por
faixa): o run imprime o que será substituído e recusa trocar uma release `inProgress`/`halted`
(por exemplo, um rollout em produção) a menos que `replace_rollout=true`.

Um build ad-hoc (`ref` que não é tag) só é aceito se o commit estiver na `main`: o job de release
recebe secrets, e o environment valida a ref do disparo, não o input `ref`.

### Secrets

Cadastre **no environment** (`--env release` / `--env release-prod`), não no repositório: assim só o
job aprovado os recebe. Nunca vão para o git.

| Secret | Environment | Uso |
| --- | --- | --- |
| `ANDROID_KEYSTORE_BASE64` | `release` | keystore da **upload key** em base64 |
| `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` | `release` | senha do keystore, alias e senha da chave (os 4 juntos ou nenhum) |
| `PLAY_SERVICE_ACCOUNT_JSON` | `release` (upload) e `release-prod` (promoção) | JSON da service account da Play Developer API; sem ele o upload/promoção falha ou é pulado com mensagem clara |
| `SENTRY_DSN` | `release` | DSN embutido no app; **obrigatório** em todo run do release (falha sem ele); local/CI de PR sem DSN seguem sem SDK |
| `SENTRY_AUTH_TOKEN` | `release` | upload do mapping do R8; **obrigatório** quando o minify estiver ligado (falha sem ele); só chega ao Gradle com minify, plugin aplicado e fora do `dry_run` |

Gerar a upload key e cadastrar os secrets (o `gh secret set` lê da entrada, sem passar o valor na
linha de comando; guarde o keystore e as senhas fora do repositório):

```sh
keytool -genkeypair -v -keystore ~/keys/lume-upload.keystore -storetype PKCS12 \
  -alias upload -keyalg RSA -keysize 4096 -validity 10000
base64 -i ~/keys/lume-upload.keystore | tr -d '\n' \
  | gh secret set ANDROID_KEYSTORE_BASE64 --env release --repo tiheat/lume-android-assistant
gh secret set KEYSTORE_PASSWORD --env release --repo tiheat/lume-android-assistant   # pede o valor
gh secret set KEY_ALIAS --env release --repo tiheat/lume-android-assistant --body upload
gh secret set KEY_PASSWORD --env release --repo tiheat/lume-android-assistant
gh secret set PLAY_SERVICE_ACCOUNT_JSON --env release --repo tiheat/lume-android-assistant < play-sa.json
gh secret set PLAY_SERVICE_ACCOUNT_JSON --env release-prod --repo tiheat/lume-android-assistant < play-sa.json
gh secret set SENTRY_DSN --env release --repo tiheat/lume-android-assistant
gh secret set SENTRY_AUTH_TOKEN --env release --repo tiheat/lume-android-assistant
```

O job confere o keystore antes do build: base64 válido, `KEYSTORE_PASSWORD` + `KEY_ALIAS` com
`keytool` e `KEY_PASSWORD` assinando um JAR descartável com `jarsigner` (em PKCS12 o `keytool`
ignora a senha da chave; o `jarsigner` não). O `SENTRY_AUTH_TOKEN` é um *Organization Auth Token*
do Sentry com o escopo mínimo de upload de debug files/releases do projeto.

### Passos manuais na Play Console (uma vez)

1. **Primeiro AAB, à mão:** a Play só aceita envio pela API depois que o app existe e tem a primeira
   release criada pelo Console. O app `com.tiago.lume` já está com o Play App Signing configurado
   (chaves geradas pela Play, quantum-ready; *Assinatura de apps* não tem campo de upload key antes do
   primeiro envio). Gere o AAB assinado com a nossa upload key por um build ad-hoc
   (`gh workflow run release.yml --ref main -f artifact=aab`, nunca vai à Play; tags sempre enviam), baixe o artifact e envie
   `app-release.aab` em *Testar e lançar → Testes → Teste interno → Criar release*. **Essa primeira
   release define a nossa chave como upload key**; não há passo separado de registrar o certificado de
   upload antes. O `versionCode` desse primeiro AAB conta: os próximos precisam ser maiores (use tags novas).
2. **Upload key x chaves de assinatura do app:** a *upload key* (keystore de
   `ANDROID_KEYSTORE_BASE64`, RSA 4096) é nossa e separada das chaves do app; vira upload key no
   primeiro envio, e o certificado público dela (PEM, fora do repositório) só serve para pedir reset ou
   num fluxo de app existente. O Google reassina com as chaves do **Play App Signing**, e apps novos
   entram no **quantum-ready hybrid signing** (beta) com **três** certificados públicos, sem chave
   privada: `deployment_cert` (RSA 4096, Android 16−), `hybrid_classical_cert` (RSA 4096) e
   `hybrid_pqc_cert` (ML-DSA-65), os dois últimos para Android 17+ (v3.2; a assinatura v4 da Play não
   é compatível). Em serviços de terceiros (Firebase, Google Sign-In, App Links) **registre os fingerprints
   dos três** (o snippet de Digital Asset Links do Console traz só o do `deployment_cert`; ver o ADR);
   nenhum deles serve para assinar o upload. Fingerprints, fontes e detalhes no
   [ADR 0019](docs/decisions/0019-build-de-release.md#play-app-signing-x-upload-key).
3. **Service account:** em *Google Cloud → IAM → Contas de serviço* crie uma conta com a Google Play
   Android Developer API habilitada, gere uma chave JSON e convide o e-mail dela em *Play Console →
   Usuários e permissões* com permissão de lançar/gerenciar testes do app. A API pode levar algumas
   horas para propagar. Cadastre o JSON nos dois environments (acima) e apague o arquivo local.
4. **Sem release notes e com app em rascunho:** enquanto o app não foi publicado em nenhuma faixa, a
   Play pode exigir `status=draft`; o `play-publish.py upload` aceita `--status draft` (hoje o
   workflow usa `completed`; `verificar` no primeiro envio real).

### Artefato, mapping e limitações

- O artifact é publicado logo após o build, **mesmo que a conferência de assinatura/versão ou o envio à
  Play falhem depois** (o run fica vermelho, mas o AAB/APK assinado pode ser baixado e enviado
  manualmente); build que falha e `dry_run` não publicam.
- O artifact traz só o APK/AAB e o `SHA256SUMS`. **O `mapping.txt` do R8 nunca vai para o
  artifact** (em repositório público qualquer usuário logado baixa artifacts): com minify ligado,
  ele é enviado ao Sentry ou, sem token/plugin, descartado com aviso. O APK leva o DSN do Sentry,
  como qualquer APK distribuído.
- Sem a upload key (só em build ad-hoc), o artefato sai assinado com a **chave de debug gerada no
  runner**: serve para instalar e testar, não para a Play, e não atualiza a instalação de outro run.
- <a id="limitações"></a>**R8 ligado no release** (minify, ofuscação, full mode e
  `shrinkResources`; o debug não usa R8): regras e porquês em `app/proguard-rules.pro`, medições no
  [ADR 0025](docs/decisions/0025-r8-minify-release.md). Mudou JNI, reflexão ou biblioteca? Rode
  `mise run release-smoke`. Sem `SENTRY_AUTH_TOKEN` o build local avisa que o mapping não será
  enviado. Ainda pendente antes da produção: símbolos nativos (`ndk.debugSymbolLevel`), no ADR 0019.
- `mise run release-version-test` cobre o cálculo de versão/regras de tag e o script da Play (sem
  rede); roda também dentro de `mise run check`. O fluxo completo no GitHub (tag, aprovação, upload
  real) só pode ser exercitado depois do merge.

Localmente: `mise run release` (variáveis `RELEASE_ARTIFACT`, `RELEASE_VERSION_CODE`,
`RELEASE_VERSION_NAME`, `RELEASE_DEBUG_SIGNING=true` ou `ANDROID_KEYSTORE_PATH` +
`KEYSTORE_PASSWORD` + `KEY_ALIAS` + `KEY_PASSWORD`); sem nenhuma, o `assembleRelease` segue sem
assinatura, com `versionName`/`versionCode` de `version.properties`. `mise run release-inspect`
mostra se o minify e o plugin do Sentry estão ativos.

## Tasks

```sh
mise run build        # APK de debug em app/build/outputs/apk/debug/app-debug.apk
mise run test         # testes JVM
mise run lint         # Android lint
mise run check        # testDebugUnitTest + assembleDebug + lintDebug (antes de commitar)
mise run install      # instala no device (ANDROID_SERIAL=<serial> escolhe o device)
mise run device-test  # testes instrumentados sem desinstalar o app (mantém os ~110 MB de modelos)
mise run e2e-smoke    # e2e @Smoke (o mesmo dos PRs) + permissão negada; artefatos em app/build/e2e-artifacts
mise run e2e-full     # e2e completo do emulador (nightly) + ciclo de vida
mise run e2e-device   # e2e no Galaxy A32, inclusive áudio real (@DeviceOnly); roteiro em docs/e2e-roteiro-device.md
mise run e2e-lifecycle  # só install -r / kill -9 / tela apagada / boot simulado (REAL_REBOOT=true reinicia)
mise run release-smoke  # APK release (chave de debug, só para instalar): libs nativas, abre, escuta, invoca
mise run device-models  # baixa os modelos de voz (~114 MB, inclui KWS) para os testes instrumentados (cache do CI)
mise run wake-diag-pull  # puxa files/diag (WAVs de diagnóstico) do app debug
mise run wake-score      # picos de score do openWakeWord nos WAVs puxados (WAV=… escolhe)
TEST_CLASS=com.tiago.androidassistant.core.VoicePipelineDeviceTest mise run device-test
```

## Testes

E2E (instrumentados, emulador/A32): catálogo de cenários com IDs, categorias (`@Smoke`, `@Full`,
`@DeviceOnly`) e roteiro para rodar no A32 em [docs/e2e-roteiro-device.md](docs/e2e-roteiro-device.md).
O que não é automatizado (uso real com o LiteLLM, ambiente, memória e bateria) não é e2e: fica no
passo a passo de [docs/validacao-manual-aparelho.md](docs/validacao-manual-aparelho.md).

- **JVM** (`app/src/test`): `AssistantControllerTest` cobre a máquina de estados com fakes
  (microfone, KWS, VAD, Whisper, LLM, TTS): fluxo feliz, histórico, texto vazio, sem fala,
  sem configuração, erro do LLM (antes e no meio), TTS indisponível, cancelar em
  transcrição/Thinking/Speaking, parar, falha de modelo e de microfone, tentar de novo,
  tom de erro, wake lock, corrida stop/start, teto de resposta (total e por trecho do TTS),
  foco recusado/perdido, modo de download (manual x restauração). `AndroidTtsSynthesizerTest`:
  watchdog proporcional à frase (frase longa), motor sem `onDone`/com erro é desligado
  (`shutdown`) e recriado, e a próxima fala usa o motor novo. `SherpaVoiceEngineLoaderTest`:
  parar durante a carga fecha os motores criados; com o openWakeWord só os modelos dele são
  baixados; download automático em rede medida é adiado sem baixar, manual e rede não medida
  seguem. `ListeningPolicyTest`: restauração em rede medida/não medida e com modelos no disco.
  `OpenWakeWordTest` (blocos, janelas, limiar,
  refratário, reset, com inferência fake) e `OpenWakeWordOnnxTest` (modelos reais: TTS dispara,
  frases pt não). `LevelDiagnosticsTest`: nível, anel, picos de score e `wake.conf`.
  Invocação do sistema: captura sem wake word, sessão de uma interação, microfone na carga,
  prazo a partir do bipe, com escuta contínua, durante a fala, fechar o painel.
  `AssistantRoleTest`: ordem do seletor de assistente e suporte só no Android 12+.
  `VoiceAssistantManifestTest`: componentes de assistente ligados só por
  `@bool/voice_assistant_supported` (`values` false, `values-v31` true) e o resto do app sem
  depender da versão. `WakeSurfacePolicyTest`: painel da wake word e `VoiceRebindPolicy`
  (carência de 30 s, sessão visível, intervalo de 15 s, Android < 12).
  `SpeechTextSanitizerTest` e `VoiceSystemPromptTest`: markdown, emojis, símbolos, URLs,
  texto normal pt-BR, chunks vazios e prompt base/composição.
  `OpenAiTranscriptionClientTest` (MockWebServer: multipart, URL, auth, json/texto, erros,
  timeout, cancelamento do HTTP), `RemoteSpeechRecognizerTest` (WAV e reserva no aparelho),
  `SttRoutingEngineLoaderTest` (escolha do modo); `LiteLlmTranscriptionLiveTest` roda contra o
  LiteLLM real só com `STT_LIVE_*` definidas (ver [docs/stt.md](docs/stt.md)).
  Além dos testes de cada peça (captura, VAD, KWS, chunker, streaming TTS, cliente LLM, settings).
  Rede/HTTPS: `SettingsRepositoryTest` (http vs https em release/debug e bloqueio de save),
  `OpenAiEndpointsTest` (LLM/TTS/STT), `OpenAiChatClientTest` (release recusa antes da rede) e
  `ManifestCleartextTest` (manifest principal `false`, overlay debug `true`).
- **Device** (`app/src/androidTest`, assets em `androidTest/assets`):
  - `OpenWakeWordDeviceTest`: openWakeWord real (modelos baixados dos URLs públicos) com
    "Hey Jarvis" sintetizado, frases pt-BR sem disparo, refratário e custo de CPU/memória em
    escuta contínua (60 s de áudio).
  - `WakeWordDeviceTest`: KWS sherpa real (motor alternativo) com "Hey Jarvis" sintetizado (vozes OpenAI `alloy`/`echo`/`onyx`, ver
    "WAVs de teste"), sem falso positivo em frases pt-BR.
  - `VoicePipelineDeviceTest`: controlador real com openWakeWord + Silero + Whisper + TTS do device
    (ORT Java e sherpa-onnx no mesmo processo);
    só o microfone (WAV "Hey Jarvis" + frase) e o LLM (resposta fixa) são fakes.
  - `AndroidPortsDeviceTest`: tons de wake/erro, wake lock e foco de áudio reais.
  - `VoiceInteractionManifestDeviceTest`: serviço de voz, permissão e `voice-interaction-service` como o sistema lê (Android 12+).
  - `VoiceAssistantEligibilityDeviceTest`: até o 11 o app não aparece como assistente nem como
    reconhecedor; no 12+ continua elegível; a escuta (FGS) em todas as versões.
  - `SttInferenceDeviceTest`, `ModelDownloadDeviceTest`: Whisper/VAD e download dos modelos.

**WAVs de teste (TTS da OpenAI):** os WAVs em `app/src/androidTest/assets/`
(`wake/hey_jarvis_{alloy,echo,onyx}.wav` e `stt/frase{1,2,3}.wav`) são áudio sintetizado pelo modelo
`gpt-4o-mini-tts` da OpenAI (gerado em 23/12/2026; PCM16 mono 16 kHz via
`afconvert -f WAVE -d LEI16@16000 -c 1`). Substituem os WAVs gerados com vozes do macOS, cuja licença
não permite redistribuição. Vozes, textos exatos e procedimento reprodutível:
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) e
[ADR 0015](docs/decisions/0015-licencas-e-atribuicoes.md).

## Validação manual (Galaxy A32)

Configuração do app no aparelho, checklist com o LiteLLM real, memória/bateria e como registrar os
resultados: [docs/validacao-manual-aparelho.md](docs/validacao-manual-aparelho.md). Não é teste
automatizado; a suíte e2e no aparelho é `mise run e2e-device` ([roteiro](docs/e2e-roteiro-device.md#roteiro-no-galaxy-a32)).

## Política de Privacidade

[`docs/legal/privacy-policy.md`](docs/legal/privacy-policy.md) (página HTML na mesma pasta, para o GitHub Pages) descreve os dados que o app trata, as permissões, o Sentry e os direitos do titular (LGPD). Mantenha-a em dia ao mudar dados, permissões, rede ou telemetria. Como publicar no GitHub Pages: [`docs/legal/README.md`](docs/legal/README.md).

## Versões

O app compila e roda com `compileSdk`/`targetSdk` 37 ([ADR 0022](docs/decisions/0022-target-sdk-37.md)). As bibliotecas AndroidX continuam nas versões fixadas em `gradle/libs.versions.toml` (escolhidas para `compileSdk 35`; funcionam com o 37, mas ficam antigas): ao atualizá-las, suba Compose BOM, `activity-compose`, `core-ktx` e `lifecycle` em conjunto. O AGP 8.13.0 foi testado só até o `compileSdk` 36.1; por isso o `gradle.properties` tem `android.suppressUnsupportedCompileSdk=37.0` (remover ao subir o AGP).

## Licenças e atribuições

- **Código próprio:** licenciado sob a [Apache License 2.0](LICENSE) (texto completo em
  [`LICENSE`](LICENSE) na raiz; Copyright 2026 Tiago Almeida). A Apache-2.0 cobre **somente** o
  código próprio deste projeto e **não altera nem concede direitos** sobre componentes,
  bibliotecas, fontes, modelos ou outros ativos de terceiros, que permanecem sob suas próprias
  licenças ([ADR 0015](docs/decisions/0015-licencas-e-atribuicoes.md)).
- **Terceiros:** avisos, versões/origens e links em [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)
  — sherpa-onnx (Apache-2.0) com ONNX Runtime estático 1.28.2 (MIT), `onnxruntime-android`/JVM
  1.28.0 (MIT), openWakeWord (código Apache-2.0; adaptação/reimplementação em Kotlin no app),
  AndroidX/Compose/Material 3, Kotlin/kotlinx, OkHttp (Public Suffix List em MPL-2.0) e Okio,
  listenablefuture, JetBrains annotations, fonte Nunito (SIL OFL 1.1), Whisper (MIT), Silero VAD
  (MIT), JUnit (EPL-1.0, só teste), Hamcrest (BSD, só teste), Gradle/AGP (build), entre outros. Os
  textos completos obrigatórios (Apache-2.0, MIT, EPL-1.0, CC BY-NC-SA 4.0, MPL-2.0, OFL-1.1,
  `ThirdPartyNotices.txt` do ONNX Runtime e avisos) ficam em `app/src/main/assets/licenses/` (índice
  em `licenses/INDEX.md`), empacotados no APK; links não substituem os textos.
- **Modelos openWakeWord (CC BY-NC-SA 4.0):** os três modelos pré-treinados usados
  (`hey_jarvis_v0.1.onnx`, `melspectrogram.onnx` e `embedding_model.onnx`) são © David Scripka,
  licenciados sob [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/) (uso não
  comercial, com atribuição, derivados sob a mesma licença). Nenhum modelo vai no repositório nem
  no APK; o app baixa os três em runtime ([ADR 0004](docs/decisions/0004-wake-word.md)). A
  Apache-2.0 do código próprio não altera essas licenças: uso comercial do app exigiria
  substituir a wake word por licença permissiva (ex.: microWakeWord, Apache-2.0) ou usar modelo
  próprio.
- **Tela in-app de licenças:** pendente; será implementada na camada do Design System depois da
  migração das telas ([ADR 0015](docs/decisions/0015-licencas-e-atribuicoes.md)), exibindo
  `third_party_notices.md` e todos os textos listados em `licenses/INDEX.md`.
- **WAVs de teste:** os arquivos em `app/src/androidTest/assets/` são áudio sintetizado pelo
  `gpt-4o-mini-tts` da OpenAI (sem vozes do macOS); detalhes em **Testes** e no
  [ADR 0015](docs/decisions/0015-licencas-e-atribuicoes.md).
