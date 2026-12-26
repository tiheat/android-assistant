# Sentry: monitoramento de erros

Decisão e estado: [ADR 0018](decisions/0018-sentry.md). Este documento é o guia de uso.

## O que é enviado

| Sinal | Estado | Observação |
| --- | --- | --- |
| Erros e crashes JVM | ligado | `sampleRate` 1.0 |
| Crashes nativos (sherpa-onnx, ONNX Runtime) | ligado | `sentry-android-ndk` |
| ANR | ligado | padrão do SDK |
| Tracing | ligado | 1.0 em debug, 0.1 em release; só transações automáticas (app start, Activities) |
| Logs | ligado | só chamadas explícitas a `Sentry.logger()`; sem integração com Logcat/Timber |
| Session Replay | **fora** | módulo `sentry-android-replay` não entra no APK |
| Screenshot / view hierarchy | desligado | a tela mostra transcrição, resposta e Configurações |

Nunca é enviado: áudio, transcrição, comando, prompt, histórico, respostas do LLM, chaves de API,
URL base do LiteLLM nem qualquer conteúdo de Configurações. Nenhum código do app passa esses dados
para a API do Sentry; como última barreira, o `SentryScrubber` limpa todo evento, transação,
breadcrumb e log (detalhes no ADR). Do usuário vai só o ID aleatório de instalação, com `geo`
vazio para o servidor não inferir a localização; o projeto tem "Prevent Storing of IP Addresses"
ligado.

**Regra para código novo:** não chame `Sentry.captureMessage`, `Sentry.logger()`,
`Sentry.setExtra`/`setTag`/`setContext` nem breadcrumbs manuais com texto do usuário, do LLM ou das
Configurações. Use mensagens fixas e atributos não sensíveis (estado, código HTTP, duração).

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
