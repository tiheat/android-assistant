# Sentry: monitoramento de erros e do pipeline de voz

Decisão e estado: [ADR 0018](decisions/0018-sentry.md) (SDK e privacidade) e
[ADR 0029](decisions/0029-telemetria-pipeline-voz.md) (telemetria do pipeline de voz). Este documento é o guia de uso.

## O que é enviado

| Sinal | Estado | Observação |
| --- | --- | --- |
| Erros e crashes JVM | ligado | `sampleRate` 1.0 |
| Crashes nativos (sherpa-onnx, ONNX Runtime) | ligado | `sentry-android-ndk` |
| ANR | ligado | padrão do SDK |
| Release Health (sessões) | ligado | `isEnableAutoSessionTracking = true` explícito; sessão = app em primeiro plano |
| Tracing automático | ligado | app start e Activities: 1.0 em debug, 0.1 em release |
| Tracing do pipeline de voz | ligado | transações manuais `voice.turn` e `voice.prepare` a **100%** (`tracesSampler`, [ADR 0029](decisions/0029-telemetria-pipeline-voz.md)) |
| Logs | ligado | só eventos fixos de `LumeTelemetry` (`Sentry.logger()`), até 30/h por evento; sem Logcat/Timber |
| Erros tratados | ligado | exceções **inesperadas** capturadas com mensagem fixa (`HandledError`), até 5/h por categoria e 50/dia |
| Breadcrumbs `lume` | ligado | os mesmos eventos fixos, sem limite (ficam só no buffer local até um erro) |
| Session Replay | **fora** | módulo `sentry-android-replay` não entra no APK |
| Screenshot / view hierarchy | desligado | a tela mostra transcrição, resposta e Configurações |

Nunca é enviado: áudio, transcrição, comando, prompt, histórico, respostas do LLM, chaves de API,
URL base do LiteLLM nem qualquer conteúdo de Configurações. Nenhum código do app passa esses dados
para a API do Sentry; como última barreira, o `SentryScrubber` limpa todo evento, transação,
breadcrumb e log (detalhes no ADR). Do usuário vai só o ID aleatório de instalação, com `geo`
vazio para o servidor não inferir a localização; o projeto tem "Prevent Storing of IP Addresses"
ligado.

**Regra para código novo:** a única porta de telemetria é a interface `Telemetry`
(`observability/Telemetry.kt`). Não chame `Sentry.*` direto (`captureMessage`, `logger()`,
`setTag`/`setExtra`/`setContext`, breadcrumbs, `startTransaction`) fora de `observability/`. A
`Telemetry` só aceita enums com código fixo, números e booleanos; evento, span, atributo ou valor
novo entra no enum **e** nas tabelas abaixo, no mesmo PR.

## Telemetria do pipeline de voz

Camada: [`Telemetry.kt`](../app/src/main/java/com/tiago/androidassistant/observability/Telemetry.kt)
(vocabulário e porta), [`SentryTelemetry.kt`](../app/src/main/java/com/tiago/androidassistant/observability/SentryTelemetry.kt)
(SDK) e `Telemetry.None` (sem DSN: nada é chamado). `AppContainer.telemetry` escolhe pelo
`Sentry.isEnabled()`; o `AssistantController` e o `AssistantService` embrulham em `safe()`, então
uma exceção da telemetria nunca quebra o fluxo (teste `telemetria que lanca em tudo nao quebra o
turno`). Tudo passa depois pelo `SentryScrubber`.

### Proibido (nunca entra em span, log, tag, breadcrumb ou erro)

Áudio; transcrição; comando digitado; prompt de sistema; histórico; resposta do LLM; nome,
argumentos ou resultado de ferramenta; motivo/frase de desbloqueio ou confirmação; URL, host, IP
ou porta (LiteLLM, MCP); API key; nome de modelo ou alias configurável; nome do aparelho; qualquer
valor de Configurações (exceto o motor de STT, como enum fixo); mensagem crua de exceção.

### Transações e spans

| Op (= descrição) | Tipo | Quando | Atributos (`data`; na raiz alguns viram tag) |
| --- | --- | --- | --- |
| `voice.turn` | transação | um turno: wake word/invocação/texto/retomada até o fim da fala | `lume.trigger`†, `lume.outcome`†, `lume.focus_granted`†, `lume.locked`†, `lume.speak`, `lume.tools_enabled`, `lume.tools_offered`, `lume.llm_requests`, `lume.tool_rounds`, `lume.retry_count`, `lume.first_token_ms`, `lume.first_audio_ms`, `lume.pending_age_ms` |
| `voice.prepare` | transação | `ensureModels` de uma sessão (checagem/download) | `lume.download_mode`, `lume.models_downloaded`, `lume.result` |
| `voice.capture` | filho | VAD até o fim da fala | `lume.speech_detected`, `lume.audio_ms`, `lume.result` |
| `voice.stt` | filho | transcrição | `lume.stt_engine`†, `lume.stt_fallback`, `lume.audio_ms`, `lume.result` |
| `voice.llm` | filho (1 por pedido/volta) | stream do LLM | `lume.round`, `lume.first_token_ms`, `lume.tool_calls`, `lume.retry_count`, `lume.result`, `lume.error_kind`, `lume.http_status`, `lume.http_status_class`, `lume.budget_exceeded` |
| `voice.tool` | filho (1 por ferramenta) | execução | `lume.tool_risk`, `lume.tool_target`, `lume.tool_decision`, `lume.tool_confirmed`, `lume.result` |
| `voice.confirm` | filho | "sim"/"não" por voz | `lume.confirm_answer`, `lume.result` |
| `voice.tts` | filho (1 por trecho falado) | fala; sobrepõe o `voice.llm` (a fala consome o stream) | `lume.first_audio_ms`, `lume.tts_error`, `lume.result` |

† também tag da transação (`lume.trigger`, `lume.outcome`, `lume.stt_engine`, `lume.locked`,
`lume.focus_granted`). Status do span: `ok`, `cancelled`, `deadline_exceeded` (timeout) ou
`internal_error`. `lume.first_token_ms` no `voice.turn` conta do primeiro pedido ao LLM; no
`voice.llm`, do próprio pedido. `lume.first_audio_ms` no `voice.turn` conta do fim do STT (ou do
início do turno por texto); no `voice.tts`, do início do trecho.

### Valores permitidos

| Atributo | Valores |
| --- | --- |
| `lume.trigger` | `wake_word`, `invoke`, `text`, `unlock_resume` |
| `lume.outcome` | `completed`, `cancelled`, `timeout`, `error`, `llm_error`, `not_configured`, `no_speech`, `empty_transcript`, `empty_reply`, `unlock_required`, `unlock_not_confirmed`, `confirm_denied` |
| `lume.result` | `ok`, `empty`, `no_speech`, `error`, `timeout`, `cancelled`, `denied`, `budget`, `deferred` |
| `lume.stt_engine` | `on_device`, `litellm` |
| `lume.error_kind` | `http`, `network`, `timeout`, `protocol`, `stream`, `other` |
| `lume.http_status_class` | `s1xx` … `s5xx`, `other` (`lume.http_status`: número) |
| `lume.tool_risk` | `read`, `read_private`, `write_reversible`, `sensitive`, `unknown` |
| `lume.tool_decision` | `allow`, `deny`, `confirm`, `unlock` |
| `lume.tool_target` | `mcp`, `local`, `unknown` |
| `lume.confirm_answer` | `yes`, `no`, `ambiguous`, `silence`, `error` |
| `lume.session_kind` | `continuous`, `one_shot` |
| `lume.download_mode` | `allow_metered`, `unmetered_only` |
| `lume.reason` | `start`, `invoke`, `restore`, `stop_by_user`, `task_removed`, `session_ended`, `no_permission`, `restore_skip`, `restore_wait_unmetered`, `restore_start`, `destroyed` |
| `lume.stage` | microfone: `open`, `read`; `session.failed`: `prepare`, `listen` |
| `lume.failure_kind` | `microphone`, `llm`, `io`, `unexpected` |
| `*_ms`, `lume.round`, `lume.tool_calls`, `lume.tools_offered`, `lume.attempt`, `lume.delay_ms`, `lume.http_status` | número |
| `lume.locked`, `lume.speak`, `lume.focus_granted`, `lume.tools_enabled`, `lume.stt_fallback`, `lume.speech_detected`, `lume.tool_confirmed`, `lume.tts_error`, `lume.models_downloaded`, `lume.budget_exceeded`, `lume.restoring` | booleano |

### Eventos (log com corpo = código, atributo `lume.event` e breadcrumb `lume`)

| Evento | Nível | Atributos |
| --- | --- | --- |
| `session.started` | info | `lume.session_kind`, `lume.download_mode` |
| `session.failed` | error | `lume.stage`, `lume.failure_kind` |
| `models.ready` / `models.failed` | info / error | `lume.models_downloaded` (+ `lume.download_mode`) |
| `mic.failed` | warn | `lume.stage` |
| `audio_focus.denied` | warn | — |
| `surface.failed` | warn | — |
| `stt.fallback` / `stt.failed` | warn / error | — |
| `llm.retry` | info | `lume.attempt`, `lume.delay_ms` |
| `llm.failed` | error | `lume.error_kind`, `lume.http_status`, `lume.http_status_class`, `lume.budget_exceeded` |
| `llm.turn_timeout` | warn | `lume.llm_requests` |
| `tts.failed` | warn | — |
| `tool.denied` / `tool.failed` / `tool.timeout` | warn | `lume.tool_risk`, `lume.tool_target`, `lume.tool_decision` |
| `tool.round_limit` | warn | `lume.tool_rounds` |
| `confirm.answered` / `confirm.failed` | info / warn | `lume.confirm_answer` |
| `unlock.required` | info | `lume.tool_calls` |
| `unlock.resumed` | info | `lume.pending_age_ms`, `lume.session_kind` |
| `unlock.expired` / `unlock.discarded` / `unlock.cancelled` / `unlock.not_confirmed` | info / warn | — |
| `service.started` / `service.stopped` / `service.restore` | info | `lume.reason` |
| `service.foreground_failed` | warn | `lume.reason`, `lume.restoring` |
| `service.retry_scheduled` | warn | `lume.reason`, `lume.attempt`, `lume.delay_ms` |

### Erros tratados

Exceção **inesperada** (fora de `LlmException`, `MicrophoneException` e `IOException`, que são
esperadas e viram só evento) num `catch`/`runCatching` do pipeline vira um evento de erro:
`HandledError` com mensagem `<categoria>: <classe original>` (ex.:
`tool_run_unexpected: java.lang.IllegalStateException`), o stack trace original e causas reduzidas a
`StrippedCause` (só a classe). Tag `lume.error_category`; fingerprint
`["lume.handled", <categoria>, <classe>]`. Categorias: `session_unexpected`,
`interaction_unexpected`, `text_turn_unexpected`, `resume_unexpected`, `stt_unexpected`,
`llm_unexpected`, `tts_unexpected`, `tool_definitions_unexpected`, `tool_assess_unexpected`,
`tool_run_unexpected`, `confirm_unexpected`, `surface_unexpected`, `service_unexpected`.

### Sampling e volume

`tracesSampler`: op `voice.turn`/`voice.prepare` → 1.0; trace com pai decidido → segue o pai;
resto (automáticas) → `tracesSampleRate` (1.0 debug, 0.1 release). Uso pessoal: dezenas de
turnos/dia × ~5–8 spans ≈ poucos milhares de spans/mês (cota: 5M). Logs: até 30/h por evento.
Erros tratados: até 5/h por categoria e 50/dia por processo (cota: 5k/mês, dividida com crashes).

### Release Health

`isEnableAutoSessionTracking` fica explícito em `true` e a `release` é sempre definida, o que basta
para crash-free sessions/users no Android (a sessão acompanha o app em primeiro plano, fecha após
30 s em segundo plano). Limite conhecido: a escuta contínua com o app fechado (só o serviço)
**não abre sessão**; crashes nessa fase aparecem em Issues, mas não contam no crash-free rate.

## Como verificar no Sentry

Com um build debug com `sentry.dsn` (environment `development`), faça um turno por voz e um por
texto; depois:

- **Transação:** Explore → Traces (ou Performance), filtro `span.op:voice.turn`; abra um trace e
  veja os filhos `voice.capture`/`voice.stt`/`voice.llm`/`voice.tts` com os atributos `lume.*`.
- **Logs:** Explore → Logs, `lume.event:llm.failed` (ou outro evento); o corpo é o código fixo.
- **Erro tratado:** Issues, `lume.error_category:*` ou título `HandledError`.
- **Sessões:** Releases → a release `com.tiago.lume@…` mostra sessões e crash-free.
- CLI: `sentry issue list tiheat/lume-android-assistant --period 1h` (abaixo).

Confira em cada item que nenhum valor foge às tabelas acima.

## Dashboards e alertas recomendados

Todos com filtro de `environment` (`production` por padrão; `development` para conferir no
emulador) e `release` como filtro global da página. Dataset "Spans" (queries de atributos
`lume.*` em `span.op`), "Logs" e "Errors". Plano Developer: até 10 dashboards; a proposta usa 2.

**Dashboard 1 — "Lume · Pipeline de voz"**

| Widget | Dataset / tipo | Query | Agregação / group by |
| --- | --- | --- | --- |
| Turnos por desfecho | Spans, barras empilhadas (série temporal) | `span.op:voice.turn` | `count()` por `lume.outcome` |
| Turnos por origem | Spans, pizza/tabela | `span.op:voice.turn` | `count()` por `lume.trigger` |
| Taxa de sucesso | Spans, big number | `span.op:voice.turn` | `count_if(lume.outcome, equals, completed) / count()` (ou duas queries) |
| Latência do turno | Spans, linha | `span.op:voice.turn lume.trigger:wake_word` | `p50(span.duration)`, `p95(span.duration)` |
| Primeiro áudio após o comando | Spans, linha | `span.op:voice.turn has:lume.first_audio_ms` | `p50/p95(lume.first_audio_ms)` |
| Primeiro token do LLM | Spans, linha | `span.op:voice.llm lume.round:1` | `p50/p95(lume.first_token_ms)` |
| Duração do STT por motor | Spans, linha | `span.op:voice.stt` | `p50/p95(span.duration)` por `lume.stt_engine` |
| Fallback do STT | Spans, big number | `span.op:voice.stt lume.stt_engine:litellm` | `count_if(lume.stt_fallback, equals, true)` |
| Falhas do LLM | Spans, tabela | `span.op:voice.llm !lume.result:ok` | `count()` por `lume.result`, `lume.error_kind`, `lume.http_status_class` |
| Ferramentas | Spans, tabela | `span.op:voice.tool` | `count()` por `lume.tool_risk`, `lume.tool_decision`, `lume.result` |
| Confirmação por voz | Spans, pizza | `span.op:voice.confirm` | `count()` por `lume.confirm_answer` |
| Erro de TTS | Spans, big number | `span.op:voice.tts lume.tts_error:true` | `count()` |

**Dashboard 2 — "Lume · Saúde do app"**

| Widget | Dataset / tipo | Query | Agregação / group by |
| --- | --- | --- | --- |
| Crash-free sessions / users | Release Health | — | `crash_free_rate(session)`, `crash_free_rate(user)` por `release` |
| Issues novas por release | Errors, tabela | `is:unresolved` | `count()` por `issue`, `release` |
| Erros tratados por categoria | Errors, barras | `lume.error_category:*` | `count()` por `lume.error_category` |
| Eventos de falha | Logs, barras | `severity:[error,warn]` | `count()` por `lume.event` |
| Serviço: início/parada | Logs, tabela | `lume.event:[service.started,service.stopped,service.restore,service.retry_scheduled]` | `count()` por `lume.event`, `lume.reason` |
| Modelos | Spans, tabela | `span.op:voice.prepare` | `count()` e `p95(span.duration)` por `lume.models_downloaded`, `lume.result` |
| Microfone e foco | Logs, série | `lume.event:[mic.failed,audio_focus.denied]` | `count()` por `lume.event` |

**Alertas (e-mail)**

| Alerta | Tipo | Condição | Filtro |
| --- | --- | --- | --- |
| Issue nova | Issue alert | primeira ocorrência de uma issue | `environment:production` |
| Regressão | Issue alert | issue resolvida volta a ocorrer | `environment:production` |
| Crash-free sessions baixo | Metric/Release Health | crash-free sessions < 99% em 24 h | `environment:production` |
| LLM falhando | Metric (spans) | `count()` de `span.op:voice.llm lume.result:[error,budget,timeout]` > 5 em 1 h | `environment:production` |
| Orçamento do LLM esgotado | Metric (spans) ou log | `count()` de `span.op:voice.llm lume.result:budget` > 0 em 1 h | `environment:production` |
| Turnos falhando | Metric (spans) | `count()` de `span.op:voice.turn lume.outcome:[error,llm_error,timeout]` > 5 em 1 h | `environment:production` |
| Erro tratado em pico | Issue alert | issue com tag `lume.error_category` com > 10 eventos em 1 h | `environment:production` |

Os nomes de campo e funções de agregação seguem o Explore atual do Sentry; se o editor do
dashboard não aceitar `count_if`, use duas queries (total e `lume.outcome:completed`) e a fórmula.

## Configuração local (desenvolvimento)

O DSN não fica no git. No `local.properties` (já ignorado pelo git):

```properties
sentry.dsn=https://<chave>@o<org>.ingest.us.sentry.io/<projeto>
# opcional; padrão: development (debug) / production (release)
# sentry.environment=dev-tiago
```

O DSN do projeto: `sentry dsn list tiheat/lume-android-assistant` (CLI do Sentry) ou **Project Settings
→ Client Keys (DSN)**. Depois, `mise run install` normalmente. Sem `sentry.dsn`, o SDK não
inicializa e nada é enviado.

A variável de ambiente `SENTRY_DSN` tem precedência sobre o `local.properties`
(e `SENTRY_ENVIRONMENT` sobre `sentry.environment`).

## Contrato com o build de release (CI)

O workflow de release ([ADR 0019](decisions/0019-build-de-release.md), `.github/workflows/release.yml`) só precisa passar variáveis de ambiente ao
Gradle:

| Variável | Obrigatória | Efeito |
| --- | --- | --- |
| `SENTRY_DSN` | sim; obrigatório no release (o `release.yml` falha sem ele), opcional local/CI | vai para `BuildConfig.SENTRY_DSN`; vazia = SDK desligado |
| `SENTRY_ENVIRONMENT` | não | padrão `production` no release |
| `SENTRY_AUTH_TOKEN` | obrigatório no release com minify | liga o upload automático do mapping do R8 no `assembleRelease`; localmente, sem token não há upload e o build não falha; no release.yml a falta do token falha o run |

- Projeto: **Lume - Android Assistant** (slug `lume-android-assistant`, org `tiheat`; o nome de exibição ainda precisa ser ajustado no Sentry), renomeado em [ADR 0021](decisions/0021-rebrand-lume.md). O **DSN não muda** com o rename: ele usa o ID numérico do projeto, não o slug, então `SENTRY_DSN` e os secrets continuam valendo.
- Org e projeto são fixos no `app/build.gradle.kts` (`tiheat` / `lume-android-assistant`).
- `release` é derivada do build: `com.tiago.lume@<versionName>+<versionCode>` (vem de `BuildConfig.APPLICATION_ID`; releases antigos, `com.tiago.androidassistant@...`, ficam como histórico).
- `SENTRY_DSN` e `SENTRY_AUTH_TOKEN` ficam só em secrets do GitHub, usados em jobs de `main` /
  `workflow_dispatch`; nunca em `pull_request` (PR de fork não recebe secrets).
- O `ci.yml` (PRs) e o CI instrumentado não recebem DSN: os APKs de teste não reportam.

## Stack traces legíveis

- O release sai com R8 (`isMinifyEnabled = true`, [ADR 0025](decisions/0025-r8-minify-release.md)):
  sem o mapping, os frames chegam ofuscados. O plugin do Sentry (`io.sentry.android.gradle`) gera o
  UUID do mapping e o envia no `assembleRelease` quando `SENTRY_AUTH_TOKEN` existir; sem token o
  build local segue com aviso (`skipping upload`) e o `release.yml` falha. Confira um erro novo
  depois do primeiro release minificado (`verificar`).
- Símbolos nativos (`uploadNativeSymbols`) estão desligados: os `.so` de terceiros vêm do AAR sem
  símbolos de depuração.

## Conferir que chegou

```bash
sentry issue list tiheat/lume-android-assistant --period 1h
sentry issue view <SHORT-ID> --json --fields shortId,title,permalink
```
