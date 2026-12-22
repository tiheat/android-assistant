# Android Assistant

[![CI](https://github.com/tiheat/android-assistant/actions/workflows/ci.yml/badge.svg)](https://github.com/tiheat/android-assistant/actions/workflows/ci.yml)

Assistente de voz para Android: diga **"Hey Jarvis"**, fale o pedido em português e ouça a
resposta de um LLM OpenAI-compatible (ex.: LiteLLM). Wake word, VAD e transcrição rodam
no aparelho (sherpa-onnx); só o texto vai ao LLM. Kotlin + Jetpack Compose (Material 3),
módulo único `:app`, minSdk 26, targetSdk 35.

## Fluxo

```
Stopped ─start─▶ Preparing ─▶ Listening ─"Hey Jarvis"─▶ Capturing ─fim de fala─▶ Transcribing
                 (baixa/carrega   (KWS)                   (VAD, mesmo mic)          (Whisper, mic solto)
                  modelos)          ▲                                                    │
                                    │                                                    ▼
                                    └──── reabre o mic ◀── Speaking ◀── Thinking ◀── texto
                                          (+300 ms)        (TTS frase   (LLM em
                                                            a frase)     streaming)
```

- **Um único `AudioRecord`** (`AudioCapture`, 16 kHz mono, blocos de 100 ms). No
  `Listening` cada bloco vai para o KWS; depois da wake word o mesmo fluxo passa ao VAD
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
| Wake lock | `PARTIAL_WAKE_LOCK` (`AndroidAssistant:listening`) durante a sessão inteira, inclusive em Listening, para a escuta seguir com a tela apagada. Renovado a cada 5 min (o lock tem teto de 10 min) e solto em todos os caminhos (parar, erro, invocação atendida). |
| Sinais sonoros | Bipe curto depois da wake word; tom grave de erro (`TONE_PROP_NACK`, 350 ms) quando a interação de voz falha (nada ouvido, texto vazio, sem configuração, LLM, resposta vazia, sem voz, teto de tempo) ou a sessão para por falha. Texto digitado sem sessão não toca. |
| Teto da resposta | `replyTimeoutMs` = 120 s para Thinking + Speaking (LLM travado, TTS sem fim): para a fala e volta a escutar com aviso. |
| Histórico | Só em memória: as últimas 10 trocas completas vão ao LLM, mais o system prompt das Configurações (acrescido do prompt base de voz). A tela guarda até 100 mensagens; **Limpar** zera tudo. Resposta cancelada no meio não entra no contexto. |
| Voz e markdown | O prompt base (`VoiceSystemPrompt`) pede português natural em texto simples, sem markdown, emojis ou links. Na defesa extra, `SpeechTextSanitizer` limpa markdown, emojis, símbolos decorativos e URLs antes do TTS (em `StreamingTts` e `AndroidTtsSynthesizer`), sem alterar o texto exibido nem o histórico. |
| Captura | Desiste se ninguém falar em 6 s depois da wake word; teto de 25 s por comando (o VAD já corta em 20 s de fala contínua). |
| Reabertura | 300 ms depois do fim do TTS (cauda do alto-falante). |
| Ciclo de vida | `start()`/`stop()` serializados por um `Mutex`: um stop no meio de um start não deixa sessão órfã com o microfone aberto. Motores criados durante um stop no "Carregando" são fechados na hora. |
| Erros | Da interação (sem configuração, rede/HTTP, resposta vazia, TTS indisponível, transcrição vazia): aviso na tela e volta a escutar. Da sessão (download/carga dos modelos, microfone): estado **Erro** com **Tentar de novo**. |

Parâmetros em `AssistantConfig` (`core/AssistantState.kt`).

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
     plano: tirar o Assistente de "Apps em suspensão" e "Apps em suspensão profunda" e colocar
     em "Apps que nunca são suspensos";
  2. Configurações → Apps → Assistente → Bateria: "Sem restrições";
  3. Recentes: tocar no ícone do Assistente → "Manter aberto" (cadeado).
  Os mesmos passos aparecem em Configurações → *Escuta sempre ligada*.
- **Memória**: só o KWS fica carregado escutando (heap nativo ~33 MB, PSS ~105 MB no A32,
  contra ~158 MB de heap com os três motores). VAD e Whisper são criados a cada interação: o
  Whisper carrega em paralelo com a captura e é solto logo depois da transcrição, antes do LLM.
  Na invocação pelo sistema o KWS nem carrega, e a captura começa ~1 s depois do gesto.
- **Consumo medido** (A32, 3 min com a tela apagada e Doze profundo forçado): o processo usa
  ~42% de um núcleo, quase tudo na decodificação contínua do KWS (com a tela acesa é igual).
  O batterystats estima ~31 mAh/h para o app (≈0,6%/h de 5000 mAh), sem contar o hardware de
  áudio nem o aparelho impedido de dormir: espere mais na prática. Em Doze o wake lock segue
  válido (FGS) e o microfone continua gravando.

Testar sem UI (ex.: aparelho com PIN): `AlwaysListeningControlDeviceTest` liga/desliga o modo
(`adb shell am instrument -w -e class com.tiago.androidassistant.service.AlwaysListeningControlDeviceTest
-e alwaysListening true …`), e `adb install -r app-debug.apk` dispara a restauração
(`MY_PACKAGE_REPLACED`). Atenção: o fim do `am instrument` faz "Forçar parada" do app.

## Assistente padrão do Android

O app pode ser o **assistente digital** do sistema (`RoleManager.ROLE_ASSISTANT`), via
`VoiceInteractionService` do SDK público. Nada de API privilegiada: o hotword do sistema
(`HotwordDetectionService`/`AlwaysOnHotwordDetector`) exige app de sistema, então a wake word
continua sendo o KWS do próprio app, com a escuta ligada.

- **Escolher**: Configurações do app → *Assistente padrão do Android* → **Escolher assistente
  digital**. O pedido pelo RoleManager não mostra diálogo para este papel (o sistema recusa na
  hora), então a tela abre `ACTION_VOICE_INPUT_SETTINGS` (no Galaxy: *Aplic. auxílio aparelho*;
  fallback *Apps padrão*). Escolha **Assistente** e confirme.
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
- **Fechar** (voltar, Fechar, Home, toque fora) encerra a sessão da invocação; apagar a tela
  pelo botão de energia não corta a resposta em curso. A tela fica acesa só enquanto há sessão.
- **Tela bloqueada**: a resposta é falada e mostrada no painel, que só exibe a troca desta
  invocação; histórico e Configurações (API key) ficam no app, e **Abrir app** pede o
  desbloqueio (`requestDismissKeyguard`).
- **Contexto da tela**: desligado (`setDisabledShowContext`): o assistente não recebe
  `AssistStructure` nem screenshot do app em uso.

Limitações: sem hotword do sistema (a escuta com a tela apagada é a do próprio app, ver
*Escuta sempre ligada*); o `recognitionService` exigido pelo schema é um stub que responde erro
(no Android 12+ o atributo não tem efeito e o reconhecedor padrão continua o do sistema; no
Android 8–11 ele viraria o reconhecedor padrão e quebraria a digitação por voz de outros
apps que usam `SpeechRecognizer`); sem entrada de texto no painel.

## Arquitetura

| Pacote | Conteúdo |
|---|---|
| `core/` | `AssistantController` (máquina de estados, `StateFlow<AssistantState>`, conversa, avisos), portas (`Microphone`, `VoiceEngineLoader`, `AudioFocus`, `WakeCue`) e as implementações Android (`AudioCaptureMicrophone`, `SherpaVoiceEngineLoader`, `AndroidAudioFocus`, `ToneWakeCue`). |
| `audio/` | `AudioCapture` (fan-out), `wake/` (KWS sherpa-onnx "HEY JARVIS", `KwsModelStore`), `vad/` (Silero), `stt/` (Whisper tiny INT8, `ModelStore`), `tts/` (`AndroidTtsSynthesizer`, `SpeechTextSanitizer`, `SentenceChunker`, `StreamingTts`). |
| `llm/` | `OpenAiChatClient`: `POST {baseUrl}/v1/chat/completions` com SSE; `VoiceSystemPrompt` monta o prompt base de voz + o personalizado. |
| `data/` | `SettingsRepository` (DataStore) e `SecretStore` (API key cifrada com AES-GCM no Android Keystore). |
| `voice/` | `AssistantInteractionService` (VoiceInteractionService), `AssistantSessionService`/`AssistantSession`, `AssistantRecognitionService` (stub do schema), `AssistActivity` (painel da invocação) e `AssistantRole` (estado do papel e seletor). Metadata em `res/xml/voice_interaction_service.xml`. |
| `service/` | `ListeningPolicy` (regras do modo sempre ligado: restaurar, recentes, novas tentativas), `ListeningRestoreReceiver` + `ListeningRestoreNotification` (boot/atualização, fallback "toque para reativar"). |
| `service/` (serviço) | `AssistantService`: foreground service `microphone` dono da sessão; notificação com o estado, **Parar** e, durante uma interação, **Cancelar**. |
| `ui/` | `AssistantScreen` + `AssistantViewModel` (estado, conversa, permissões) e `SettingsScreen`. |
| `AppContainer` | DI manual por processo; só guarda o `applicationContext`. |

O controlador roda num dispatcher de uma thread (`Dispatchers.Default.limitedParallelism(1)`):
o estado é serializado e KWS/VAD ficam fora da main thread.

**Modelos** (baixados na 1ª escuta para `filesDir/models`, com tamanho + SHA-256 conferidos):
KWS gigaspeech 3.3M (~6 MB, ModelScope), Whisper tiny INT8 + Silero VAD (~104 MB,
Hugging Face/GitHub). Use Wi-Fi na primeira vez.

**Permissões**: `RECORD_AUDIO` (obrigatória) e `POST_NOTIFICATIONS` (Android 13+, só para a
notificação aparecer) são pedidas ao tocar **Iniciar escuta**. O serviço só sobe a partir da
UI visível, como exige o Android 14 para FGS de microfone.

## Requisitos

- JDK 17 e Gradle 8.14.3 via `mise install` (ver `mise.toml`)
- Android SDK com `platforms;android-35` e `build-tools;36.0.0` (`ANDROID_HOME` apontando para o SDK)
- O AAR do sherpa-onnx 2.0.4 não está no Maven Central: `mise run deps` baixa para `app/libs/` (SHA-256 conferido); as outras tasks já dependem dela.

## CI (GitHub Actions)

Não precisa de secrets. Os workflows ficam em `.github/workflows/`:

- **`ci.yml`** — roda em **pull_request** para `main`, em **push** apenas na `main`
  (validação pós-merge) e manualmente (`workflow_dispatch`); push em branch de feature não
  dispara, só o PR. No
  `ubuntu-latest`, instala JDK 17 e Gradle pelo `mise.toml` (`jdx/mise-action`), os componentes
  do Android SDK (`platform-tools`, `platforms;android-35`, `build-tools;36.0.0`), usa cache do
  Gradle (`gradle/actions/setup-gradle`) e cache de `app/libs` + `app/build/oww-models` (chave
  pelo hash do `mise.toml`), e roda `mise run check` (`testDebugUnitTest` com os modelos reais do
  openWakeWord, `assembleDebug` e `lintDebug`). Publica como artefato o APK debug, os relatórios
  de teste e o `lint-results-debug.html` (retenção de 7 dias). Estimativa: ~3–6 min no primeiro
  run (cache frio) e ~2–4 min com cache.
- **`design-guardrails.yml`** — mesmos gatilhos do CI principal: **pull_request** para `main`,
  **push** só na `main` e `workflow_dispatch`; roda `mise run design-check`.
- **`android-instrumented.yml`** — só manual (`workflow_dispatch`), separado do CI principal
  para não deixá-lo lento ou instável. Sobe um emulador API 35 (`google_apis`, `x86_64`, perfil
  `pixel_6`) com KVM e roda `./gradlew connectedDebugAndroidTest`, ou só uma classe com o input
  `test_class`. Os testes de device baixam os modelos de voz (~110 MB) em runtime, então o run
  depende de rede e é mais demorado.

Validação local do YAML e como disparar:

```sh
actionlint .github/workflows/*.yml
# Depois de publicar o workflow (na main ou abrindo PR de uma branch para main):
gh workflow run ci.yml
gh workflow run android-instrumented.yml \
  -f test_class=com.tiago.androidassistant.voice.VoiceInteractionManifestDeviceTest
gh run watch
```

Para reproduzir o job principal localmente: `mise run check` (com Android SDK e
`ANDROID_HOME` configurados). `act` só é útil para checagem parcial, pois o runner em Docker
não traz o Android SDK/emulador do GitHub.

## Tasks

```sh
mise run build        # APK de debug em app/build/outputs/apk/debug/app-debug.apk
mise run test         # testes JVM
mise run lint         # Android lint
mise run check        # testDebugUnitTest + assembleDebug + lintDebug (antes de commitar)
mise run install      # instala no device (ANDROID_SERIAL=<serial> escolhe o device)
mise run device-test  # testes instrumentados sem desinstalar o app (mantém os modelos)
TEST_CLASS=com.tiago.androidassistant.core.VoicePipelineDeviceTest mise run device-test
```

## Testes

- **JVM** (`app/src/test`): `AssistantControllerTest` cobre a máquina de estados com fakes
  (microfone, KWS, VAD, Whisper, LLM, TTS): fluxo feliz, histórico, texto vazio, sem fala,
  sem configuração, erro do LLM (antes e no meio), TTS indisponível, cancelar em
  transcrição/Thinking/Speaking, parar, falha de modelo e de microfone, tentar de novo,
  tom de erro, wake lock, corrida stop/start, teto de resposta, foco recusado/perdido.
  `SherpaVoiceEngineLoaderTest`: parar durante a carga fecha os motores criados.
  Invocação do sistema: captura sem wake word, sessão de uma interação, microfone na carga,
  prazo a partir do bipe, com escuta contínua, durante a fala, fechar o painel.
  `AssistantRoleTest`: ordem do seletor de assistente por versão do Android.
  `SpeechTextSanitizerTest` e `VoiceSystemPromptTest`: markdown, emojis, símbolos, URLs,
  texto normal pt-BR, chunks vazios e prompt base/composição.
  Além dos testes de cada peça (captura, VAD, KWS, chunker, streaming TTS, cliente LLM, settings).
- **Device** (`app/src/androidTest`, assets em `androidTest/assets`):
  - `WakeWordDeviceTest`: KWS real com "Hey Jarvis" sintetizado (`say -v Samantha|Daniel|Eddy`
    → `afconvert -f WAVE -d LEI16@16000 -c 1`), sem falso positivo em frases pt-BR.
  - `VoicePipelineDeviceTest`: controlador real com KWS + Silero + Whisper + TTS do device;
    só o microfone (WAV "Hey Jarvis" + frase) e o LLM (resposta fixa) são fakes.
  - `AndroidPortsDeviceTest`: tons de wake/erro, wake lock e foco de áudio reais.
  - `VoiceInteractionManifestDeviceTest`: serviço de voz, permissão e `voice-interaction-service` como o sistema lê.
  - `SttInferenceDeviceTest`, `ModelDownloadDeviceTest`: Whisper/VAD e download dos modelos.

## Teste manual (Galaxy A32, Android 13)

1. `ANDROID_SERIAL=RX8T802MFAH mise run install` e abra o app.
2. **Configurações** (engrenagem): URL base do LiteLLM (`http://host:4000`, com ou sem `/v1`),
   modelo, API key (opcional, fica cifrada) e system prompt. **Testar conexão** deve responder.
3. **Iniciar escuta** → permita microfone e notificações. Na 1ª vez aparece
   "Baixando modelos de voz N%" (Wi-Fi), depois "Carregando" e "Ouvindo “Hey Jarvis”".
   A notificação mostra o estado e tem **Parar**.
4. Diga "Hey Jarvis", espere o bipe e fale o pedido; pare de falar. A tela passa por
   "Ouvindo o comando" → "Transcrevendo" → "Pensando" → "Falando" e volta a "Ouvindo".
5. Assistente padrão: Configurações → **Escolher assistente digital** → *Assistente*. Com o
   app fechado e depois com a tela bloqueada, segure o botão/gesto de assistente: o painel
   abre, bipa e ouve o pedido sem "Hey Jarvis"; ao terminar, a notificação some.
6. Confira: **Cancelar** durante a fala volta a ouvir; desligar o Wi-Fi gera aviso
   "Erro do LLM: Falha de rede…" sem fechar a sessão; **Parar** na notificação encerra o
   serviço e solta o microfone.

Sem LiteLLM à mão, um servidor OpenAI-compatible local com SSE e `adb reverse tcp:8765 tcp:8765`
(URL base `http://127.0.0.1:8765`) serve para testar o caminho inteiro.

## Versões

As bibliotecas AndroidX estão fixadas em versões compatíveis com `compileSdk 35` (ver `gradle/libs.versions.toml`). Ao subir o `compileSdk`, atualize Compose BOM, `activity-compose`, `core-ktx` e `lifecycle` em conjunto.
