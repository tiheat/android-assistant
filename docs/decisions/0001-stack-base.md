# ADR 0001 — Stack e arquitetura base

- **Status:** aprovada
- **Registrado em:** 22/12/2026
- **Evidências:** [README](../../README.md), [app/build.gradle.kts](../../app/build.gradle.kts),
  [mise.toml](../../mise.toml), [AppContainer.kt](../../app/src/main/java/com/tiago/androidassistant/AppContainer.kt),
  [AssistantController.kt](../../app/src/main/java/com/tiago/androidassistant/core/AssistantController.kt)

## Contexto

Assistente de voz pessoal para Android, com wake word, VAD e transcrição rodando no aparelho e
LLM OpenAI-compatible (LiteLLM) pela rede. O app precisa ser simples de manter e caber num único
repositório público pessoal.

## Decisão

- **Kotlin + Jetpack Compose (Material 3)**, módulo único `:app`, pacote
  `com.tiago.androidassistant`.
- **Android:** `compileSdk 37`, `targetSdk 37`, `minSdk 26`, `buildToolsVersion 37.0.0` (era 35/35/36.0.0 até 24/12/2026; ver [ADR 0022](0022-target-sdk-37.md)), JDK 17
  (`sourceCompatibility`/`targetCompatibility` e `jvmTarget` 17), Gradle 9.6.1 (era 8.14.3 até o [ADR 0028](0028-agp-9-r8-otimizado.md)) e JDK 17 via
  `mise.toml`. Bibliotecas AndroidX fixadas em versões da época do `compileSdk 35` (ver
  [gradle/libs.versions.toml](../../gradle/libs.versions.toml)).
- **ABIs:** `arm64-v8a` (aparelhos) e `x86_64` (emulador); `armv7`/`x86` ficam fora do filtro.
- **DI manual:** `AppContainer` por processo, guardando só o `applicationContext` e montando
  repositórios, portas e motores sob demanda (`by lazy`). Sem Hilt/Koin.
- **Corrotinas/Flow:** `AssistantController` expõe `StateFlow<AssistantState>`, o LLM emite um
  `Flow<ChatChunk>` e as preferências vêm do DataStore. O controlador roda em
  `Dispatchers.Default.limitedParallelism(1)` para serializar o estado e manter wake word/VAD fora
  da main thread.
- **Portas e adaptadores:** `core/` define a máquina de estados e portas (`Microphone`,
  `VoiceEngineLoader`, `AudioFocus`, `WakeCue`); as implementações Android ficam em
  `LumePorts.kt` e nos pacotes `audio/`, `data/`, `llm/`, `service/`, `voice/`.
- **Escrita/leitura de código por agentes:** LSP Kotlin via Serena (ver [ADR 0013](0013-serena-e-registro.md)).

## Alternativas e consequências

- **Multi-módulo / Hilt ou Koin:** não adotados. O módulo único e o `AppContainer` mantêm o build
  e o entendimento simples para um app pessoal; o custo é acoplamento explícito no container, que
  deve ser reavaliado se o projeto crescer. Não há registro formal de avaliação dessas
  alternativas (`verificar`).
- **ABIs extras:** empacotar `x86_64` soma ~65 MB ao APK debug (~131 MB no total); se o tamanho
  pesar, remover `x86_64` é a saída indicada no README (o emulador local é arm64).
- **Validação:** `mise run check` (`testDebugUnitTest` + `assembleDebug` + `lintDebug`) foi a
  validação usada nos PRs; o CI repete esse comando (ver [ADR 0011](0011-ci-e-fluxo-pr.md)).

## Links

- [README — Arquitetura](../../README.md#arquitetura)
- [README — Requisitos](../../README.md#requisitos)
- [README — Versões](../../README.md#versões)
