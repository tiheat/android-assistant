# ADR 0018 — Sentry: erros, crashes, ANR, tracing e logs com privacidade de app de voz

- **Status:** aprovada. Implementada, coberta por testes JVM e verificada de ponta a ponta em
  emulador (API do Sentry, 23/12/2026). Validação no A32 e primeiro build de release com DSN
  (PR #34): `pendente`.
- **Registrado em:** 23/12/2026
- **Evidências:** [app/build.gradle.kts](../../app/build.gradle.kts),
  [gradle/libs.versions.toml](../../gradle/libs.versions.toml),
  [AndroidManifest.xml](../../app/src/main/AndroidManifest.xml),
  [AssistantApplication.kt](../../app/src/main/java/com/tiago/androidassistant/AssistantApplication.kt),
  [SentrySetup.kt](../../app/src/main/java/com/tiago/androidassistant/observability/SentrySetup.kt),
  [SentryScrubber.kt](../../app/src/main/java/com/tiago/androidassistant/observability/SentryScrubber.kt),
  testes [`SentryScrubberTest`](../../app/src/test/java/com/tiago/androidassistant/observability/SentryScrubberTest.kt)
  e [`SentrySetupTest`](../../app/src/test/java/com/tiago/androidassistant/observability/SentrySetupTest.kt)
  (taxas, Replay desligado, Data Collection desligada, callbacks),
  guia [docs/sentry.md](../sentry.md)
- **Atualização (26/12/2026):** telemetria manual do pipeline de voz (spans, logs, erros tratados,
  sampler com voz a 100% e sessões explícitas) no [ADR 0029](0029-telemetria-pipeline-voz.md); as
  regras de privacidade deste ADR continuam valendo e o `SentryScrubber` segue a última barreira.

## Contexto

O app não tinha monitoramento de erros: crashes, ANRs e falhas nativas (sherpa-onnx/ONNX Runtime)
no aparelho só apareciam via `adb logcat`. O app é um assistente de voz: a tela, a memória e a rede
carregam áudio, transcrições, comandos, prompts, histórico, respostas do LLM, a URL base do
LiteLLM e a API key ([ADR 0002](0002-segredos-identidade.md)). Nada disso pode sair para um
serviço de monitoramento.

## Decisão

- **SDK:** `io.sentry:sentry-android-core` + `sentry-android-ndk` 8.69.1 (última estável no Maven
  Central em 23/12/2026), declarados explicitamente. O `sentry-android-replay` não entra.
- **Plugin Gradle:** `io.sentry.android.gradle` 6.30.0, só para o mapping do R8. Desligados:
  instrumentação por bytecode (OkHttp levaria a URL do LiteLLM; File I/O, caminhos), Logcat,
  auto-instalação, relatório de dependências, source context, símbolos nativos e telemetria do
  plugin.
- **Inicialização manual:** `io.sentry.auto-init=false` no manifest; `AssistantApplication` chama
  `SentrySetup.init` no `onCreate`, antes de qualquer Activity/Service/Receiver.
- **DSN fora do git:** `SENTRY_DSN` (ambiente) ou `sentry.dsn` (`local.properties`) →
  `BuildConfig.SENTRY_DSN`. Vazio = SDK não inicializa (CI de PR, forks, testes instrumentados).
- **Environment / release:** `development` em debug e `production` em release, com override por
  `SENTRY_ENVIRONMENT`/`sentry.environment`; `release` =
  `<applicationId>@<versionName>+<versionCode>`, hoje `com.tiago.lume@...` (até o rebrand,
  `com.tiago.androidassistant@...`; [ADR 0021](0021-rebrand-lume.md)).
- **Sinais:** erros e crashes (`sampleRate` 1.0), crashes nativos, ANR (padrão do SDK), tracing
  automático (app start, Activities) com `tracesSampleRate` **1.0 em debug e 0.1 em release**
  (desde o [ADR 0029](0029-telemetria-pipeline-voz.md), as transações do pipeline de voz a 100% pelo `tracesSampler`),
  logs só pela API `Sentry.logger()`. `tracePropagationTargets` vazio: nenhum header de trace sai
  para o LiteLLM.
- **Privacidade:**
  - `sendDefaultPii=false` e toda a Data Collection desligada: usuário/IP, cookies, headers de
    request/response, query, corpos HTTP, GraphQL e caminhos de arquivo.
  - Sem screenshot e sem view hierarchy; Session Replay com taxas 0 e sem o módulo.
  - `SentryScrubber` em `beforeSend`, `beforeSendTransaction`, `beforeBreadcrumb` e
    `logs.beforeSend`. Troca URLs, `Bearer`/`Basic`, chaves `sk-…`, pares `chave=valor` com nomes
    sensíveis (`api_key`, `token`, `secret`, `password`, `auth`, `dsn`…; o valor de
    `Authorization` sai com o esquema), hosts de mensagens de rede, host sem esquema com porta
    (`litellm.lan:4000`) ou com TLD local/comum (`.lan`, `.local`, `.ts.net`, `.com`…), IPv4,
    IPv6 e e-mails por marcadores e corta textos em 500 caracteres. `Bearer`/`Basic` soltos só
    caem quando o valor tem cara de credencial (não troca "basic usage"). Vale para mensagem,
    exceção, tags, extras e contexts livres de eventos e transações; o context `response` sai e o
    nome do aparelho (`device.name`) é apagado. Descarta breadcrumbs
    HTTP e de console/Logcat e spans cuja descrição tenha conteúdo sensível. Do usuário fica só o
    ID aleatório de instalação do SDK, com `geo` vazio explícito (sem ele o servidor inferia
    cidade/região pelo IP da conexão, visto na verificação); `request` e `server_name` saem do
    evento.
  - No projeto: **"Prevent Storing of IP Addresses" ligado** (`scrubIPAddresses=true`, aprovado
    pelo usuário), além dos data scrubbers padrão do servidor.
  - Regra para código novo em [docs/sentry.md](../sentry.md): nada de texto do usuário, do LLM ou
    das Configurações em chamadas da API do Sentry.
- **Session Replay: fora (decisão do usuário).** A tela mostra transcrições, respostas e
  Configurações, e o mascaramento do Replay é best-effort (inclusive no Compose).
- **Stack traces:** o release sai com R8 desde o [ADR 0025](0025-r8-minify-release.md) (linhas
  mantidas, `SourceFile` renomeado). O plugin envia o mapping no `assembleRelease` quando houver
  `SENTRY_AUTH_TOKEN`; sem token, localmente não envia, avisa no Gradle e o build não falha; no
  `release.yml` a falta do token falha o run.
- **CI (decisão do usuário):** o build de release fica no job da outra frente
  ([ADR 0019](0019-build-de-release.md), [PR #34](https://github.com/tiheat/lume-android-assistant/pull/34), `workflow_dispatch`). Este ADR só fixa o contrato:
  - env `SENTRY_DSN` (obrigatória para monitorar);
  - env `SENTRY_ENVIRONMENT` (opcional, padrão `production`);
  - env `SENTRY_AUTH_TOKEN` (upload do mapping; só em secret do GitHub, nunca no git);
  - org/projeto fixos no Gradle (`tiheat`/`lume-android-assistant`; era `android-assistant` até o
    [ADR 0021](0021-rebrand-lume.md)); release derivada de
    `versionName`/`versionCode`.
  Secrets nunca em `pull_request`; `ci.yml` e o CI instrumentado não recebem DSN. Conferido
  depois do merge do #34: `mise run release-inspect` dá `sentry_plugin=false` com o minify
  desligado (o plugin só registra as tarefas de mapping com R8) e `sentry_plugin=true` com
  `isMinifyEnabled = true` (teste local, não commitado).

## Obrigatoriedade no release (24/12/2026)

- A partir de 24/12/2026 o Sentry é **obrigatório** no fluxo de release (`release.yml`, ver
  [ADR 0019](0019-build-de-release.md)): todo run (tag `vX.Y.Z`, ad-hoc e `dry_run`) falha antes do
  build se o environment `release` não tiver `SENTRY_DSN`; com minify/R8 ligado exige também
  `SENTRY_AUTH_TOKEN` e o plugin do Sentry (mapping). O input `require_sentry` foi removido: não há
  release sem DSN. Os dois secrets já existem no environment `release`.
- Fora do release nada muda: debug, CI de PR, e2e e `release-smoke` seguem sem DSN e sem SDK (o
  Gradle não exige DSN). O release v0.1.1 já criado não foi alterado; a regra vale para os próximos.
- Guardrail: `.github/scripts/test_release_sentry.py` (em `mise run release-version-test`).

## Alternativas consideradas

- **Init automático pelo manifest (`io.sentry.dsn`):** descartado; os callbacks de scrubbing
  precisam de código.
- **`sentry-android` completo / auto-instalação pelo plugin:** traria o Replay e integrações
  (OkHttp, Timber) que coletam URL e texto de log.
- **Instrumentação do OkHttp com scrubbing de URL:** descartada por ora; o ganho (spans de rede)
  não compensa o risco de vazar a URL do LiteLLM. Spans manuais do pipeline de voz (STT/LLM/TTS,
  só durações e estados) entraram no [ADR 0029](0029-telemetria-pipeline-voz.md).

## Consequências

- Crashes, ANRs e falhas nativas do aparelho aparecem no projeto `tiheat/android-assistant`
  enquanto o build tiver DSN.
- Mensagens de exceção chegam com marcadores (`[url]`, `[host]`, `[ip]`, `[Filtered]`), o que pode
  esconder detalhe útil de diagnóstico de rede; o detalhe continua no Logcat do aparelho.
- O APK ganha as libs do SDK, inclusive `libsentry.so`/`libsentry-android.so` (~0,9 MB por ABI).

## Verificação (23/12/2026)

- Projeto `tiheat/android-assistant` criado pela CLI do Sentry (plataforma `android`, time
  `tiheat`), com aprovação do usuário; DSN lido pela CLI e posto só no `local.properties`.
- Build debug com o DSN num emulador separado (AVD `Pixel_10_Pro_XL` read-only, API 35, arm64).
  Gatilho temporário no `MainActivity` (extra `sentry_test_error`, `IllegalStateException`
  depois de 3 s) — **removido antes do commit**.
- Chegou: issue **ANDROID-ASSISTANT-1** — `IllegalStateException: Sentry test error 1798047346`
  (<https://tiheat.sentry.io/issues/7914942731/>), `handled: false`, environment `development`,
  release `com.tiago.androidassistant@0.1.0+1`. Stack trace legível
  (`MainActivity.onCreate$lambda…`, `MainActivity.kt:29`).
- Evento sem PII: `user` só com o ID de instalação (`ip_address`, e-mail e nome nulos), sem
  `request`, breadcrumbs só `app.lifecycle`/`ui.lifecycle`/`device.event`/`network.event`. O
  primeiro evento veio com `geo` (cidade) inferido no servidor; com o `geo` vazio no scrubber, o
  segundo (`Sentry test error 1798047445`, mesmo issue) chegou com `geo: null`.
- Tracing: 3 transações `MainActivity` (`ui.load`) no dataset de spans.

## Pendências

- Validação no A32 com o build do dia a dia (debug com `sentry.dsn` no `local.properties`):
  `pendente`.
- Primeiro build de release com `SENTRY_DSN` pelo job do PR #34 (environment `production`,
  tracing 0.1): `pendente`. O minify foi ligado ([ADR 0025](0025-r8-minify-release.md)): conferir o
  upload do mapping e um erro novo desofuscado no primeiro release (`verificar`).
- Issue de teste ANDROID-ASSISTANT-1 pode ser resolvida no Sentry.
- Revisão do PR #35 (P2/P3): tags, extras e contexts limpos; host sem esquema e IPv6 cobertos;
  `Bearer`/`Basic` sem falso positivo; `SentrySetupTest` adicionado.
