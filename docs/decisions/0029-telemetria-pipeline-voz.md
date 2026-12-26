# ADR 0029 — Telemetria do pipeline de voz no Sentry (spans, logs e erros tratados com vocabulário fechado)

- **Status:** em andamento. Implementada e coberta por testes JVM (`mise run check`); dados reais
  no Sentry (transação, log, erro tratado, sessões) e dashboards/alertas criados no projeto:
  `verificar`.
- **Registrado em:** 26/12/2026
- **Evidências:** [Telemetry.kt](../../app/src/main/java/com/tiago/androidassistant/observability/Telemetry.kt),
  [SentryTelemetry.kt](../../app/src/main/java/com/tiago/androidassistant/observability/SentryTelemetry.kt),
  [SentrySetup.kt](../../app/src/main/java/com/tiago/androidassistant/observability/SentrySetup.kt),
  [AssistantController.kt](../../app/src/main/java/com/tiago/androidassistant/core/AssistantController.kt),
  [AssistantService.kt](../../app/src/main/java/com/tiago/androidassistant/service/AssistantService.kt),
  [AppContainer.kt](../../app/src/main/java/com/tiago/androidassistant/AppContainer.kt); testes
  [`TelemetryTest`](../../app/src/test/java/com/tiago/androidassistant/observability/TelemetryTest.kt),
  [`SentryTelemetryTest`](../../app/src/test/java/com/tiago/androidassistant/observability/SentryTelemetryTest.kt)
  (SDK real na JVM, DSN falso, callbacks do scrubber),
  [`SentrySetupTest`](../../app/src/test/java/com/tiago/androidassistant/observability/SentrySetupTest.kt)
  (sampler, sessões) e os testes `telemetria …` do
  [`AssistantControllerTest`](../../app/src/test/java/com/tiago/androidassistant/core/AssistantControllerTest.kt);
  guia e especificação de dashboards/alertas em [docs/sentry.md](../sentry.md).

## Contexto

Com o [ADR 0018](0018-sentry.md) o Sentry recebia só crashes, ANR, nativos e tracing automático a
10% no release. No projeto não havia issues nem dados úteis: o `log(...)` do controlador e do
serviço ia só para o Logcat, e as falhas de LLM/STT/TTS/download/microfone/ferramentas viravam
avisos na tela. O plano free (Developer: 5k erros/mês, 5M spans, 5 GB de logs, 10 dashboards,
alertas por e-mail) comporta bem mais visão, desde que nada sensível saia (regras do 0018).

## Decisão

- **Porta única com vocabulário fechado.** `Telemetry` (`observability/`) com
  `startTransaction(SpanOp)`, `event(TelemetryEvent, TelemetryAttrs)` e
  `error(ErrorCategory, Throwable)`. Nenhum método aceita `String`: ops, eventos, chaves (`lume.*`)
  e valores são enums com códigos fixos; o resto é número ou booleano. Listas completas e o que é
  proibido em [docs/sentry.md](../sentry.md#telemetria-do-pipeline-de-voz). Código fora de
  `observability/` não chama `Sentry.*`.
- **No-op sem DSN.** `AppContainer.telemetry` é `SentryTelemetry` só com `Sentry.isEnabled()`;
  senão `Telemetry.None`. A `SentryTelemetry` também confere o SDK a cada chamada. Build sem DSN
  segue sem inicializar o SDK (inalterado).
- **Nunca quebra o fluxo.** Controlador e serviço usam `telemetry.safe()` (engole qualquer exceção);
  a `SentryTelemetry` põe cada chamada ao SDK num `runCatching`. A ordem e a lógica do pipeline não
  mudam: a instrumentação só observa (contagens, tempos e códigos).
- **Spans manuais:** transação `voice.turn` por turno (origem, desfecho, foco, bloqueio, contagens
  de LLM/ferramentas/retries, primeiro token e primeiro áudio) com filhos `voice.capture`,
  `voice.stt` (motor `on_device`/`litellm`, fallback), `voice.llm` (um por pedido: primeiro token,
  `tool_calls`, retries, tipo de erro, status HTTP e classe, orçamento), `voice.tool` (risco,
  destino, decisão, confirmado, resultado; **nunca o nome**), `voice.confirm` (resposta) e
  `voice.tts` (primeiro áudio, erro). Transação `voice.prepare` para `ensureModels`. Não ficam
  presas ao escopo do Sentry (`bindToScope=false`: turnos rodam em corrotinas).
- **Logs estruturados** (`Sentry.logger()`) + breadcrumb `lume` para eventos de ciclo de vida
  (sessão, modelos, microfone/foco, STT fallback, LLM retry/falha/timeout, TTS, ferramentas,
  confirmação, desbloqueio, serviço iniciou/parou/restaurou/retry/foreground recusado, com motivos
  fixos). Até 30 logs/h por evento; breadcrumbs sem limite (buffer local).
- **Erros tratados:** exceção **inesperada** (fora de `LlmException`, `MicrophoneException`,
  `IOException`) num `catch`/`runCatching` do pipeline vira `captureException` de um `HandledError`
  com mensagem `<categoria>: <classe>`, o stack trace original e causas só com a classe;
  tag `lume.error_category` e fingerprint fixo. A mensagem original nunca sai. Até 5/h por
  categoria e 50/dia por processo (cota de 5k/mês). Falhas esperadas viram só evento/log.
- **Sampling:** `tracesSampler` amostra `voice.turn`/`voice.prepare` a **100%** (volume pessoal:
  milhares de spans/mês contra 5M), filhos seguem o pai e o resto (app start, Activities) segue o
  `tracesSampleRate` (1.0 debug, 0.1 release). O sampler tem precedência sobre a taxa no SDK 8.69.1.
- **Release Health:** `isEnableAutoSessionTracking = true` explícito (padrão do SDK) com `release`
  sempre definida: crash-free sessions/users sem configuração extra. A sessão segue o primeiro
  plano do processo; a escuta só pelo serviço não abre sessão (limite aceito, documentado).
- **Scrubber continua a última barreira** ([ADR 0018](0018-sentry.md)); teste garante que todos os
  códigos passam intactos por ele (span com descrição alterada seria descartado).
- **Dashboards e alertas:** especificados em [docs/sentry.md](../sentry.md#dashboards-e-alertas-recomendados)
  (2 dashboards, 7 alertas por e-mail); criação no Sentry fica fora deste PR (via MCP, pelo usuário).

## Alternativas consideradas

- **Chamar `Sentry.*` direto no controlador:** descartado; sem tipo fechado, uma string do usuário
  entraria por engano num atributo, e o código de produto dependeria do SDK nos testes.
- **Métricas (`Sentry.metrics()`):** API nova no SDK; spans com atributos já dão agregações no
  Explore/dashboards sem mais um produto na cota. Pode ser revista.
- **Nome da ferramenta como atributo:** descartado; nomes de MCP/scripts do Home Assistant são
  configuração do usuário e podem descrever a casa. Fica só o risco/decisão/destino.
- **Manter o tracing manual a 10%:** com pouco uso, quase nenhum turno apareceria.
- **`captureException` para toda falha:** gastaria a cota com falhas esperadas (rede, 4xx/5xx,
  microfone ocupado) e mandaria mensagens com host/URL.

## Consequências

- O Sentry passa a mostrar latências e desfechos de cada turno, falhas do LLM por classe de status,
  uso de ferramentas por risco, confirmações, desbloqueios e ciclo de vida do serviço, sem conteúdo.
- Crash/erro tem breadcrumbs `lume` com a sequência de eventos do pipeline.
- Erros tratados chegam com título `HandledError: <categoria>: <classe>` (o tipo da exceção original
  fica na mensagem e no fingerprint, não no tipo do evento).
- Data Safety: nenhum tipo de dado novo (continua "Informações e desempenho do app": registros de
  falhas e diagnóstico, já declarados com o Sentry); ver o PR.
- [Política de Privacidade](../legal/privacy-policy.md) 1.1 (26/12/2026): seção 6 passa a citar
  sessões, o tracing das etapas da interação sem amostragem (só tempos, contagens e códigos) e os
  avisos de erros tratados; o HTML foi regenerado e é publicado pelo GitHub Pages no merge.

## Pendências

- Turno real com DSN em emulador/aparelho e conferência no Sentry de transação, log, erro tratado
  e sessões (`verificar`).
- Criar os dashboards e alertas de [docs/sentry.md](../sentry.md#dashboards-e-alertas-recomendados)
  no projeto `tiheat/lume-android-assistant` (`pendente`, via MCP pelo usuário).
- A32 com o build do dia a dia (`pendente`, junto do 0018).
