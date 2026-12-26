# Registro de decisões (ADRs)

Registro versionado das decisões, planos, validações e pendências do projeto. Reúne num só lugar
o que antes ficava espalhado entre README, `docs/design/`, `AGENTS.md`, descrições de PRs e notas
de sessão.

**Estado consultado em:** 26/12/2026 (horário local, UTC-3), `main` em `0b93404` (rotação/ADR 0029;
ADRs 0028/0029 já na `main`, validação do v5 no PR #96 em revisão).
**Fontes:** código e docs da `main`, PRs e runs (`gh`), notas de estado do projeto (Project
knowledge, 26/12/2026) e a especificação aprovada do Lume v2, versionada em
[`docs/design/lume-v2/`](../design/lume-v2/README.md) pelo PR #23 (as propostas locais
`docs/design-proposals/` seguem fora do repositório).

## Por que `docs/decisions/` e não `docs/adr/`

Foi escolhido um registro leve em `docs/decisions/`: um **índice com o estado atual** (este arquivo)
mais **ADRs curtos e numerados** em português. Os ADRs são a fonte dos detalhes, contexto,
alternativas/consequências e evidências; este índice resume o estado, aponta pendências e linka os
ADRs (sem repetir números/fatos). Não há ferramenta externa nem build envolvido — é Markdown
versionado junto do código.

## Convenções

- **Status** de cada ADR/frente: `aprovada` (decidida e implementada/aceita no repositório),
  `validada` (validada no dispositivo indicado), `em andamento` (iniciada e ainda não concluída ou
  fora da `main`) ou `pendente` (aguarda decisão do usuário/trabalho futuro). Quando um ADR tem
  mais de uma frente, o status de cada frente aparece no próprio ADR/tabela.
- **`verificar`** não é status: marca um fato/estado ainda não confirmado no repositório, PR ou CI
  na data da consulta; não trate como validado até ter evidência.
- Cada ADR linka as evidências (arquivos, docs, PRs). Links de PR usam a URL do GitHub.
- **Regra do mesmo PR:** ao mudar uma decisão/plano/estado, atualize o ADR existente (ou crie o
  próximo) **e** este índice no mesmo PR que implementa, com links.
- **Em andamento (voz/LLM):** PR #12 (STT; o PR #10, TTS, foi mergeado em `5aa38d7`); a regra de qual ADR/índice cada frente
  atualiza está no item 3 de *Como manter o registro vivo* e no `AGENTS.md`.

## ADRs

| ADR | Tema | Status |
| --- | --- | --- |
| [0001](0001-stack-base.md) | Stack e arquitetura base | aprovada |
| [0002](0002-segredos-identidade.md) | Segredos, identidade e privacidade | aprovada |
| [0003](0003-llm-litellm.md) | LLM via LiteLLM (OpenAI-compatible, SSE) | aprovada (validação no A32: verificar) |
| [0004](0004-wake-word.md) | Wake word openWakeWord `hey_jarvis` (histórico) | validada (A32) — substituída pelo [0027](0027-wake-word-oi-lume-microwakeword.md) na issue #90: Hey Jarvis/openWakeWord e KWS sherpa removidos do app |
| [0005](0005-stt.md) | STT on-device e frente via LiteLLM | on-device aprovada; LiteLLM em andamento (PR #12 em revisão, já no padrão Lume; A32 pendente) |
| [0006](0006-tts.md) | TTS Android + sanitização e frente via LiteLLM | Android/sanitização validada (A32); LiteLLM implementado (PR #10 mergeado em `5aa38d7`, seção Voz no DS; A32 pendente) |
| [0007](0007-sempre-ouvindo.md) | Modo Sempre ouvindo (FGS, wake lock, restauração) | validada (A32) |
| [0008](0008-assistente-painel-continuidade.md) | Assistente padrão, painel, wake surface e continuidade | validada (A32)¹; confirmação da tela bloqueada no A32 pendente; sem histórico anterior com o aparelho bloqueado mergeado ([PR #15](https://github.com/tiheat/lume-android-assistant/pull/15), `0dc0c0e`; A32 pendente) |
| [0009](0009-design-lume-v2.md) | Design: direção Lume e Lume v2 | aprovada; implementada no PR #23 (merge `b902890`); cor única do Lume em todas as fases (23/12/2026, `fix/lume-color`); mini ondas do selo animam só ao ouvir (25/12/2026, `feat/animate-listening-icon`); círculos de fundo, Lume (orbe) e anéis animados — opção A "Equilibrada" aprovada pelo usuário (26/12/2026, `feat/animar-circulos-fundo`, issue #82); A32 pendente; contraste de `outlineStrong`/`onPrimary` sobre `tertiary` aceito pelo usuário |
| [0010](0010-design-system-guardrails.md) | Design System: tokens, guardrails e previews | aprovada; DS + migração com baseline vazia no PR #23 (merge `b902890`) |
| [0011](0011-ci-e-fluxo-pr.md) | CI GitHub Actions e fluxo de PR | aprovada; falha intermitente corrigida no PR #16 (`1ba0f8a`); CI da `main` pós-#16 verde; CI instrumentado (wake surface) mergeado no PR #22 (`f884372`) |
| [0012](0012-modelos-e-binarios.md) | Modelos e binários fora do git | aprovada |
| [0013](0013-serena-e-registro.md) | Serena e registro de decisões | aprovada |
| [0014](0014-https-rede.md) | Rede: HTTPS obrigatório em release, cleartext só em debug | aprovada (PR #17 mergeado em `0ce39c6`) |
| [0015](0015-licencas-e-atribuicoes.md) | Licenças de terceiros, atribuição e avisos (código próprio Apache-2.0) | em andamento — licença própria Apache-2.0 com `LICENSE` (PR #24 mergeado em `e00cfa9`); avisos e textos completos no APK (PR #18 mergeado em `a35f3f2`); WAVs de teste agora sintetizados por TTS da OpenAI (pendência do macOS resolvida); tela in-app pendente |
| [0016](0016-assistente-android-12-voice-service.md) | Assistente digital só no Android 12+ e religamento do serviço de voz sob evidência | em andamento (PR #20 mergeado em `bcbd069`); validação A32, Android 8–11/update API 29–30 e prints pendentes |
| [0017](0017-testes-e2e-ci.md) | Testes e2e: categorias, injeção debug-only e CI em emulador (issue #30) | em andamento — suíte/CI implementados; smoke verde no CI; matriz completa pós-merge falhou (C-04, TTS no Android 11) e foi corrigida em `fix/e2e-matrix` (novo run `verificar`); roteiro no A32 pendente |
| [0018](0018-sentry.md) | Sentry: erros, crashes, ANR, tracing e logs sem dados sensíveis (sem Session Replay) | aprovada — verificada em emulador (issue ANDROID-ASSISTANT-1); Sentry obrigatório no release desde 24/12/2026; A32 e primeiro release com DSN pendentes |
| [0019](0019-build-de-release.md) | Build de release, versionamento e publicação na Play (tag `vX.Y.Z`, `version.properties`, upload ao internal obrigatório em toda tag, sem opção de pular, e promoção manual) | em andamento ([PR #34](https://github.com/tiheat/lume-android-assistant/pull/34) + fluxo de tag/Play deste PR; upload key, service account, primeiro AAB manual, environment `release-prod` e símbolos nativos pendentes; R8 no [0025](0025-r8-minify-release.md)) |
| [0020](0020-politica-de-retry.md) | Política de retry de rede/LLM (1 retry pré-resposta; nunca em read timeout/stream cortado/4xx/422) | em andamento ([PR #36](https://github.com/tiheat/lume-android-assistant/pull/36); e2e no emulador/aparelho `verificar`; 0018 reservado ao Sentry) |
| [0021](0021-rebrand-lume.md) | Rebrand para Lume: nome, `applicationId` `com.tiago.lume` (package Kotlin intacto), ícone A (Creme fixo) e splash | em andamento (implementado no PR do rebrand; repo e projeto do Sentry renomeados; reinstalação no A32 `verificar`) |
| [0022](0022-target-sdk-37.md) | Target/compile SDK 37 (Android 17): exigência da Play (≥36), AGP 8.13 com suppress, permissão de rede local, `versionName` 0.1.1 (depois 0.1.2, 0.1.3, 0.1.4, 0.1.5 e 0.1.6) | em andamento (teclado: `adjustNothing` na MainActivity; build, testes JVM e smoke e2e no emulador API 37; A32 e Play `verificar`) |
| [0023](0023-icone-por-tema.md) | Ícone do launcher acompanha o tema (activity-alias por tema, `DONT_KILL_APP`; splash e notificação ficam Creme) | em andamento (JVM e emulador API 30 verdes; correção do fechamento ao trocar de tema na próxima versão, emulador API 37 verde; launcher visual e A32 `verificar`) |
| [0024](0024-ferramentas-agente-fase-2.md) | Ferramentas do agente, fase 2: `tool_calls` no SSE, laço no app (4 voltas, 8 s/ferramenta, 120 s), modo bloqueado só leitura (guarda do app), alias por estado (`leve`/`medio`), perfis separados opt-in, `buscar_web` | em andamento (validado contra o LiteLLM real em emulador/JVM, `allowed_tools` aplicado; voz e A32/S23 `verificar`) |
| [0025](0025-r8-minify-release.md) | R8 no release: minify/ofuscação (full mode), `shrinkResources`, keep só para JNI do sherpa-onnx/ORT, mapping ao Sentry | em andamento (check, `release-smoke` API 37 e LLM fake/download no API 30 verdes; dex −84%, APK −5,3%; Whisper com fala, upload do mapping e A32 `verificar`; entra no 0.1.4, que vai ao teste interno para essa validação; o 0.1.3 saiu sem R8) |
| [0026](0026-ferramentas-agente-fases-3-4.md) | Ferramentas do agente, fases 3 e 4: `solicitar_desbloqueio` e pedido pendente (2 min, mesmo período de bloqueio, `requestDismissKeyguard` + `ACTION_USER_PRESENT`, retomada desbloqueada sem confirmação extra), escrita por risco (reversível × sensível pelos argumentos; desconhecida = sensível) e confirmação por voz no aparelho (5 s após a cauda de 300 ms; silêncio/ambíguo = não) | em andamento (JVM e emulador; LiteLLM/HA reais, bouncer e voz no A32/S23 `verificar`) |
| [0027](0027-wake-word-oi-lume-microwakeword.md) | Wake word "oi, lume" com microWakeWord (modelo próprio Apache-2.0, dados permissivos, treino no Mac) | em andamento — **v3 integrado como única wake word, experimental** (issue #90: frontend Kotlin bit a bit com o pymicro-features, LiteRT 1.4.2, modelo de 61 KB no APK, selo "Experimental" na principal); v3 ~45% de recall a 0,5 na voz real e falsos aceites em frases parecidas com "lume" (riscos aceitos); retreino **v5 (issue #91) treinado e avaliado, não pronto** (recall real held-out 100% mas FA/h pior em ruído/música e filmes/séries, recall sintético 65%; próximo v6; detalhes no ADR); validação do app no A32 `verificar` |
| [0028](0028-agp-9-r8-otimizado.md) | AGP 9.5.3 + Gradle 9.6.1 (Kotlin embutido, sem suppress do `compileSdk` 37); R8 com redução de recursos otimizada e reempacotamento de classes (padrões do AGP 9, sem opt-out); tabela de símbolos nativos no AAB (`SYMBOL_TABLE`, NDK 30.0 fixado; só o JNI Java do ORT contribui) | em andamento (check, `release-inspect` e smokes no emulador API 37; dex −3,4%; Play Console da próxima versão e A32 `verificar`) |
| [0029](0029-telemetria-pipeline-voz.md) | Telemetria do pipeline de voz no Sentry: porta `Telemetry` com vocabulário fechado (enums/números/booleanos), spans `voice.turn`/`voice.prepare` a 100%, logs e erros tratados com teto, Release Health explícito, dashboards/alertas especificados | em andamento (JVM e `check` verdes; dados reais no Sentry e dashboards/alertas `verificar`) |
| [0030](0030-transparencia-modo-agentico.md) | Modo agêntico transparente (issues #79/#80): fala intermediária, cartão de ações (descrição natural + desfecho, sem JSON/argumentos/resultados) e resposta final em itens separados; histórico do LLM e privacidade da tela bloqueada inalterados; uma voz por turno no TTS LiteLLM (troca remota → aparelho no máximo uma vez, só por falha) | em andamento (JVM, guardrail e prints no emulador; voz LiteLLM e telas no S23/A32 `verificar`) |
| [0031](0031-interacao-continua-e-modalidade.md) | Interação contínua (issues #84/#85/#94/#98; slot único no composer: Enviar/microfone/ouvindo/Parar; painel sem botões): turno liberado quando o texto completa (fala em cauda, `SpeakingListening`), novo pedido interrompe a fala, Parar (composer/base/notificação), modalidade da entrada (só voz fala; texto digitado nunca usa TTS), fala transcrita no campo do composer com hint "Transcrevendo…" e envio automático (#98), estratégia de eco e orelhas = disponível para ouvir/receber mensagem (issues #84/#85) | em andamento (JVM e e2e no emulador; eco real, fone/Bluetooth e teclado no aparelho `verificar`) |
| [0032](0032-estado-na-rotacao.md) | Estado sobrevive à rotação sem `configChanges`: principal por altura disponível (deitado: coluna do Lume + conversa com campo; avisos abaixo do Lume; sem selo de espera com conversa; teclado esconde avisos/botões só com < 600 dp livres — #83), rascunho e ações de Configurações num `SettingsViewModel` (lido uma vez, `viewModelScope`), conversa sem pular ao fim ao recriar, `LumeExpandable` saveable, painel não repede o desbloqueio | em andamento (check e `E2eRotationDeviceTest` no emulador API 37; A32 `verificar`) |

¹ Wake surface em background e continuidade da conversa validadas no A32; tela bloqueada validada
em emulador, confirmação no A32 pendente (`verificar`). Qualidade do Whisper tiny medida offline no
áudio real do A32 (fraca com voz real) — [ADR 0005](0005-stt.md).

## Estado atual

### Validado no Galaxy A32 (Android 13)

- **Wake word openWakeWord `hey_jarvis` (limiar 0,5)** — calibração e evidências no
  [ADR 0004](0004-wake-word.md); **substituída** pelo "oi, Lume" (issue #90, [ADR 0027](0027-wake-word-oi-lume-microwakeword.md)),
  que ainda não foi validado no A32 pelo app.
- **TTS Android + prompt/sanitização** (`VoiceSystemPrompt` + `SpeechTextSanitizer`) — evidências
  no [ADR 0006](0006-tts.md).
- **Modo Sempre ouvindo** (restauração no boot/atualização, inclusive tela bloqueada) —
  [ADR 0007](0007-sempre-ouvindo.md).
- **Painel aberto pela wake word com o app fora da tela (background)** e **continuidade da
  conversa** por novo "Hey Jarvis" com o painel aberto — [ADR 0008](0008-assistente-painel-continuidade.md).
- **Tela bloqueada** no wake surface: validada em emulador; confirmação no A32 pendente —
  [ADR 0008](0008-assistente-painel-continuidade.md).

### CI da main — falha intermitente corrigida no PR #16

- O push do merge `0174211` (PR #3) teve o workflow **CI** **falhando** em
  `SettingsRepositoryTest > "escuta sempre ligada sobrevive a um novo processo"`
  (`IllegalStateException`, `FileStorage.kt:52`; 250 testes, 1 failed, 1 skipped) — run
  [51209144399](https://github.com/tiheat/lume-android-assistant/actions/runs/51209144399); o workflow
  **Design System guardrails** passou no mesmo push
  ([51209144453](https://github.com/tiheat/lume-android-assistant/actions/runs/51209144453)).
- **Falha intermitente:** o mesmo código passou em `0ea5b16` (não há mudança em `app/` entre
  `0174211` e `0ea5b16`; o CI do PR #3 `c13a27e` também passou). O CI e os guardrails passaram no
  push `0ea5b16`
  ([51210321194](https://github.com/tiheat/lume-android-assistant/actions/runs/51210321194),
  [51210321320](https://github.com/tiheat/lume-android-assistant/actions/runs/51210321320)).
- **Corrigida no PR #16 (mergeado em `1ba0f8a`):** correção do teste
  (`SettingsRepositoryTest`/DataStore com `cancelAndJoin()`, sem mudança de produção); detalhes no
  [ADR 0011](0011-ci-e-fluxo-pr.md#falha-intermitente-de-ci-corrigida-no-pr-16). **CI da `main`
  pós-#16 (`1ba0f8a`): verde** — CI
  ([51212704893](https://github.com/tiheat/lume-android-assistant/actions/runs/51212704893)) e guardrails
  ([51212704992](https://github.com/tiheat/lume-android-assistant/actions/runs/51212704992)).

### Implementado e coberto por testes

- **Licença do código próprio em Apache-2.0 (PR #24, mergeado em `e00cfa9`):** `LICENSE` na raiz com o texto oficial
  completo e o apêndice `Copyright 2026 Tiago Almeida`; README, `THIRD_PARTY_NOTICES.md` + cópia
  no APK, ADR 0015 e `ThirdPartyNoticesTest` atualizados. A Apache-2.0 cobre **somente** o código
  próprio e não altera nem concede direitos sobre terceiros/modelos; os três modelos openWakeWord
  seguem CC BY-NC-SA 4.0 (uso não comercial, atribuição e share-alike), baixados em runtime, fora
  do APK e do repositório — uso comercial do app exigiria trocar a wake word por licença
  permissiva (ex.: microWakeWord, Apache-2.0) ou usar modelo próprio. Coberto por
  `mise run check`, `mise run design-check` e `compileDebugAndroidTestKotlin`.
  [ADR 0015](0015-licencas-e-atribuicoes.md).
- **Lume v2 + Design System — PR #23 mergeado (`b902890`):** DS, 4 temas × claro/escuro, modo de
  aparência, telas/painel migrados (inclui o `AssistantRoleCard` do #20 no DS), baseline vazia,
  prints e P2-9/10/11 da revisão; falta validação no A32. Decisões no
  [ADR 0009](0009-design-lume-v2.md) (inclui a aceitação, pelo usuário, do contraste abaixo do
  mínimo de `outlineStrong` e de `onPrimary` sobre `tertiary`); guardrails/migração no
  [ADR 0010](0010-design-system-guardrails.md). O PR #10 (TTS, mergeado) portou a seção Voz e o
  PR #12 (STT) portou "Transcrição da fala" para o padrão de Configurações do DS
  ([docs/design/lume-v2/README.md](../design/lume-v2/README.md#configurações-extensíveis)).
- **Rede/HTTPS em release (PR #17, mergeado em `0ce39c6`; rebaseado após o #14):** manifest principal com
  `usesCleartextTraffic="false"`, overlay debug com `true`, validação/repositório/cliente
  rejeitando `http://` em release com mensagem em pt-BR e testes dos endpoints LLM/TTS/STT.
  Coberto por `mise run check`, `compileDebugAndroidTestKotlin` e manifests mesclados (release
  `false` / debug `true`); falta validação manual em aparelho com build release — `verificar`.
  [ADR 0014](0014-https-rede.md).
- **TTS sem `onDone` e download automático em rede medida (PR #19, mergeado em `ba73065`):**
  watchdog por trecho no TTS com recriação do `TextToSpeech` (15–60 s por frase além dos 120 s
  totais) e download automático de modelos adiado em rede medida (aviso + retry), sem bloquear o
  uso manual na UI. Coberto por `mise run check` e `compileDebugAndroidTestKotlin`; falta
  validação no A32 com o TTS real morrendo/atualizando e troca 4G→Wi-Fi — `verificar`.
  [ADR 0006](0006-tts.md), [ADR 0007](0007-sempre-ouvindo.md),
  [ADR 0012](0012-modelos-e-binarios.md).
- **Correções P2 do serviço de voz — PR #20 (mergeado em `bcbd069`):** assistente digital
  desligado até o Android 11 (com limpeza de estado `ENABLED` legado e orientação se o stub seguir
  como reconhecedor), religamento do serviço de voz só sob evidência na wake word e fallback sem
  notificações só por voz/log — [ADR 0016](0016-assistente-android-12-voice-service.md) e
  [ADR 0008](0008-assistente-painel-continuidade.md). Validação no A32, Android 8–11/update
  API 29–30 e prints pendentes (`verificar`).
- **CI instrumentado — PR #22 mergeado (`f884372`)** (`ci/instrumented-wake-surface`):
  `android-instrumented.yml` com gatilhos em PR/push da `main` (filtro de `paths`), semanal e sob
  demanda, `wake_surface`, cache de AVD e dos modelos de voz (~114 MB, incluindo KWS), seed via
  `run-as`/`filesDir` e verificação dos XMLs que falha se uma classe inteira for pulada (ver
  [ADR 0011](0011-ci-e-fluxo-pr.md)); primeiro run no CI verde (run 51221949430): seed OK com
  11 arquivos, 34 testes executados, 3 pulados permitidos e 0 falhas.

### Em andamento

- **Wake word "oi, Lume" (issue #90, `openchamber/feat-wakeword-oi-lume`)**: microWakeWord v3 como
  única wake word, **experimental**; `MicroFrontend` (port Kotlin bit a bit do micro_frontend),
  `MicroWakeWordDetector` + LiteRT 1.4.2, modelo de 61 KB no APK (sem download), selo
  "Experimental" na principal; openWakeWord/Hey Jarvis, KWS sherpa, ORT Java e seus downloads,
  testes e licenças removidos (modelos antigos apagados do aparelho na 1ª carga). Paridade Kotlin ×
  Python em JVM e no emulador; A32 `verificar` (passos no
  [ADR 0027](0027-wake-word-oi-lume-microwakeword.md#integração-no-app-issue-90)). Retreino na #91.

- **Telemetria do pipeline de voz no Sentry** (`openchamber/feat-observabilidade-sentry`): porta
  `Telemetry` em `observability/` (no-op sem DSN, `safe()` nunca quebra o fluxo) com spans
  `voice.turn` (filhos capture/stt/llm/tool/confirm/tts) e `voice.prepare` a 100%, logs
  estruturados de ciclo de vida, erros inesperados como `HandledError` sem mensagem original, tetos
  de volume e sessões explícitas. Dados reais no Sentry e dashboards/alertas de
  [docs/sentry.md](../sentry.md#dashboards-e-alertas-recomendados) `verificar`.
  [ADR 0029](0029-telemetria-pipeline-voz.md).
- **Estado na rotação** (`fix/estado-rotacao`, PR #78 + issue #83): deitado, coluna do Lume ao
  lado da conversa com o campo (a conversa e o orbe sumiam atrás dos controles); avisos abaixo do
  Lume; com conversa, sem o selo de espera; teclado esconde avisos e botões só com altura livre
  < 600 dp (tablet mantém); girar não perde o rascunho de
  Configurações nem cancela salvar/testar/prévia (agora num `SettingsViewModel`), não pula a
  conversa para o fim, mantém seções recolhíveis abertas e o painel não pede o desbloqueio de novo.
  Sem `configChanges`. A32 `verificar`. [ADR 0032](0032-estado-na-rotacao.md).

- **Interação contínua e modalidade** (`openchamber/feat-interacao-continua`, issues #84/#85): com o
  texto da resposta completo, a fala segue em cauda e a sessão já aceita wake word e texto (o novo
  pedido cala a fala; eco: microfone fechado se a resposta cita a wake word e áudio descartado antes
  de capturar); Parar no composer, na base e na notificação; texto digitado nunca fala (modalidade
  na origem, também na retomada do desbloqueio); orelhas do orbe = disponível. Eco real, fone/BT e
  teclado no aparelho `verificar`. [ADR 0031](0031-interacao-continua-e-modalidade.md).

- **AGP 9 e R8 otimizado** (`openchamber/chore-agp-9-r8-otimizado`): AGP 9.5.3 + Gradle 9.6.1 com
  Kotlin embutido, sem o suppress do `compileSdk` 37; o R8 passa a usar a redução de recursos
  otimizada e o reempacotamento de classes apontados pelo Play Console na 0.1.5, e o AAB leva a
  tabela de símbolos nativos (só o JNI Java do ORT tem símbolos; sherpa/ORT já vêm stripped).
  Play Console da próxima versão e A32 `verificar`. [ADR 0028](0028-agp-9-r8-otimizado.md).

- **Ferramentas do agente — fases 3 e 4** (`openchamber/feat-agentic-phases-3-4`): bloqueado, o
  agente chama `solicitar_desbloqueio` (ou pede uma ferramenta não permitida) e o app fala "Preciso
  que você desbloqueie o celular para …", guarda o pedido pendente (texto original, 2 min, mesmo
  período de bloqueio), pede o desbloqueio pelo painel (`requestDismissKeyguard`, reserva
  `ACTION_USER_PRESENT`) e retoma num turno desbloqueado que replaneja do zero, sem confirmação
  extra para esse pedido; cancelado fala "Tudo bem, não vou fazer", expirado/tela apagada descarta
  com nota. Desbloqueado, escrita reversível executa e sensível (scripts, fechadura, garagem,
  alarme, câmeras, avisos, apagar; desconhecida) pede um "sim" por voz reconhecido no aparelho
  (janela de 5 s; silêncio/ambíguo = não). Ajuste opt-in de ações simples com o celular bloqueado.
  JVM e emulador; LiteLLM/HA reais, bouncer e voz no A32/S23 `verificar`.
  [ADR 0026](0026-ferramentas-agente-fases-3-4.md), [docs/design/lume-v2/README.md](../design/lume-v2/README.md#confirmação-e-desbloqueio).

- **Modo agêntico transparente — issues #79/#80** (`openchamber/feat-agente-transparencia`): a
  conversa mostra em itens separados a fala intermediária (frase de espera, "Tentando de novo…",
  preâmbulo, pergunta de confirmação, aviso falado), um cartão por volta de ferramentas (descrição
  de `ToolPolicy.actionLabel` + desfecho: executando, executado, aguardando confirmação/desbloqueio,
  recusado, não autorizado, falhou, tempo esgotado, interrompido) e a resposta final; o histórico do
  LLM e o painel bloqueado não mudam. Causa da voz diferente: fallback por trecho do TTS LiteLLM
  (cooldown que acaba no meio do turno ou trecho já baixado depois de uma falha); agora a voz é
  fixa no turno. JVM, guardrail e prints no emulador; S23 (logcat `Voz do turno`) e A32 `verificar`.
  [ADR 0030](0030-transparencia-modo-agentico.md), [docs/design/lume-v2/README.md](../design/lume-v2/README.md#conversa-do-modo-agêntico).

- **Ferramentas do agente — fase 2** (`openchamber/feat-agentic-tools-phase2`): o cliente de chat monta
  `tool_calls` do SSE, o app roda o laço de ferramentas (até 4 voltas, 8 s por ferramenta, teto de
  120 s, frase curta de espera falada), executa MCP por `/mcp-rest/tools/call` e a busca web
  (`buscar_web`) pelo LiteLLM, e a guarda do app (`ToolPolicy`) só deixa leitura — bloqueado ou
  não, escrita/sensível/desconhecida é recusada com resultado de erro e aviso. Modo padrão com uma
  chave e alias pelo estado (`leve` bloqueado, `medio` desbloqueado); perfis separados opt-in em
  Configurações → Agente; 422 `budget_exceeded` também falado. Validado contra o LiteLLM real
  (emulador + JVM, `allowed_tools` aplicado); voz, perfis separados e A32/S23 `verificar`. [ADR 0024](0024-ferramentas-agente-fase-2.md),
  [docs/design/lume-v2/README.md](../design/lume-v2/README.md#agente).

- **Rebrand para Lume** (`chore/rebrand-lume`): app "Lume", projeto "Lume - Android Assistant" (repo e Sentry `lume-android-assistant`), `applicationId` `com.tiago.lume`, ícone adaptativo/monocromático/notificação com a carinha (Creme fixo) e splash com `core-splashscreen`. Repo do GitHub e projeto do Sentry (slug e nome) já renomeados (23/12/2026); falta a reinstalação no A32 (sem migração de dados) (`verificar`). [ADR 0021](0021-rebrand-lume.md), [docs/design/README.md](../design/README.md#ícone-e-splash-do-lume).

- **Testes e2e e CI em emulador (issue #30)** — [ADR 0017](0017-testes-e2e-ci.md): categorias
  `@Smoke`/`@Full`/`@DeviceOnly`, `TestHooks` só no debug, servidor LLM fake (SSE) no aparelho,
  cenários de voz/rede/ciclo de vida/UI/TTS/release com IDs no
  [catálogo e roteiro](../e2e-roteiro-device.md), smoke em todo PR e nightly em matriz API
  26/30/35. Mensagem própria para orçamento estourado do LiteLLM (422 `budget_exceeded`) e
  correção do cancelamento do cliente do LLM travado. Primeiro run do CI `verificar`; roteiro no
  A32 pendente.

- **Build de release manual** ([PR #34](https://github.com/tiheat/lume-android-assistant/pull/34)):
  `release.yml` só por `workflow_dispatch`, job com secrets no environment `release` (aprovação,
  só `main`), APK/AAB com versão por input, keystore de produção opcional por secrets (fallback na
  chave de debug do runner, avisado), `SENTRY_DSN`/`SENTRY_AUTH_TOKEN` só por secret, o token
  apenas com minify ligado, e mapping do R8 nunca no artifact. Primeiro run no GitHub, keystore
  real e upload de mapping pendentes — [ADR 0019](0019-build-de-release.md); base para a [issue #29](https://github.com/tiheat/lume-android-assistant/issues/29).

- **Release por tag e publicação na Play** (24/12/2026, [ADR 0019](0019-build-de-release.md)):
  `version.properties` como fonte do `versionName` (série `0.1.0`), `versionCode` derivado
  (`major*10000+minor*100+patch`), tag `vX.Y.Z` na `main` dispara o build assinado e o envio ao
  internal pela Play Developer API (quando há `PLAY_SERVICE_ACCOUNT_JSON`), GitHub Release da tag sem assets (job `github-release`, `contents: write` só nele), promoção para
  closed/produção em `promote.yml` com environment `release-prod` e confirmação digitada; aprovador
  único `tiheat`. Os `.der` do Console são certificados públicos do Play App Signing (não são a
  upload key). **Pendente:** upload key e secrets, service account, primeiro AAB manual, política de
  tags `v*` e environment `release-prod`, primeiro run no GitHub e **símbolos nativos antes da
  produção**; o R8 foi ligado no [ADR 0025](0025-r8-minify-release.md) (upload do mapping no
  primeiro run `verificar`).

- **Sentry — `feat/sentry`:** SDK 8.69.1 com init manual, DSN fora do git, Data Collection
  desligada, `SentryScrubber` em todo envio e sem Session Replay (decisão do usuário); o build de
  release do PR #34 só passa `SENTRY_DSN`/`SENTRY_ENVIRONMENT`/`SENTRY_AUTH_TOKEN`. Projeto
  `tiheat/android-assistant` criado com "Prevent Storing of IP Addresses"; erro de teste confirmado
  no Sentry a partir do emulador. Pendentes: A32 e primeiro release com DSN.
  [ADR 0018](0018-sentry.md), [docs/sentry.md](../sentry.md).

- **TTS via LiteLLM — PR #10 mergeado (`5aa38d7`)** (`feat/tts-litellm`): com HTTPS de release via
  `OpenAiEndpoints.audioSpeech`/`cleartextPolicy` ([ADR 0014](0014-https-rede.md)) e a seção Voz portada para o DS da Lume. A revisão final não
  achou P0/P1; os P2/P3 estão corrigidos, inclusive os redirects que trocam de protocolo, agora
  bloqueados também no cliente do LLM ([ADR 0014](0014-https-rede.md); o PR #12 faz o mesmo no
  cliente de transcrição). Falta a validação no A32. Detalhes no [ADR 0006](0006-tts.md) e em [docs/tts-litellm.md](../tts-litellm.md),
  sem duplicar aqui.
- **STT via LiteLLM — PR #12 em revisão** (`feat/stt-litellm`, rebaseado sobre `5aa38d7`):
  transcrição opt-in pelo LiteLLM (`openai/gpt-transcribe`), padrão no aparelho, reserva no
  Whisper local com pausa de 60 s após falha de rede, sobre `OpenAiEndpoints`/`cleartextPolicy`
  ([ADR 0014](0014-https-rede.md)), sem seguir redirecionamentos no cliente de transcrição e com a
  seção **Transcrição da fala** no padrão Lume/DS. Atualiza o [ADR 0005](0005-stt.md) e este
  índice; falta validação no A32. Detalhes no ADR e em [docs/stt.md](../stt.md).
- **Privacidade na tela bloqueada — [PR #15](https://github.com/tiheat/lume-android-assistant/pull/15)
  mergeado (`0dc0c0e`)** (`fix/lockscreen-no-history`):
  com o aparelho bloqueado ou a tela apagada, o LLM recebe só as trocas do período de bloqueio
  atual no mesmo painel; desbloqueado, o histórico normal volta. `mise run check` e
  `compileDebugAndroidTestKotlin` verdes; **validação no A32 pendente**. Detalhes no
  [ADR 0008](0008-assistente-painel-continuidade.md), sem duplicar aqui.
- **Outros PRs que tocam `docs/decisions/`:** o **#13**
  ([ADR 0004](0004-wake-word.md): dump de áudio de diagnóstico opt-in) foi mergeado em `2cafbee`.
  Numeração dos ADRs novos: **#17 = 0014**, **#18 = 0015** e **#20 = 0016**, já mergeados; os
  demais seguem os ADRs existentes. O **#22** (CI de wake surface) foi mergeado em `f884372`; o **#23**
  (Lume v2/Design System) foi mergeado em `b902890` e o **#24** (licença Apache-2.0 do código
  próprio, [ADR 0015](0015-licencas-e-atribuicoes.md)) em `e00cfa9`.
- **Correções P2 da revisão geral — PR #21 mergeado (`840fb38`)** (`fix/p2-llm-audio-robustness`):
  backlog de áudio conta só blocos enfileirados; erro no SSE e `finish_reason` anormal viram
  `LlmException.Stream`; avisos HTTP amigáveis por status sem expor corpo/SSE bruto (detalhe só
  em log de build debug); modelo corrompido com tamanho certo recuperado por SHA-256 após falha
  nativa, com carga saudável de VAD/Whisper em paralelo e reparo concorrente coordenado.
  `mise run check` e `compileDebugAndroidTestKotlin` passaram no PR.
  [ADR 0003](0003-llm-litellm.md), [ADR 0005](0005-stt.md),
  [ADR 0012](0012-modelos-e-binarios.md).

### Aguardando decisão do usuário

- ~~**Wake word:** manter "Hey Jarvis" ou adotar uma nova?~~ Decidido (26/12/2026): "oi, Lume"
  (microWakeWord v3, experimental) e Hey Jarvis removido — [ADR 0027](0027-wake-word-oi-lume-microwakeword.md).
- **"Aparecer sobre outros apps" (`SYSTEM_ALERT_WINDOW`):** o PR #23 só mostra estado e atalho
  em Configurações (sem pedir automaticamente); pedir automaticamente segue não adotado —
  [ADR 0008](0008-assistente-painel-continuidade.md), `verificar` decisão final.
- **Assistente após parada forçada e Android ≤ 11 (PR #20):** aceitar que o botão de assistente só
  se recupere na próxima wake word fora da tela? Manter o assistente digital desligado até o
  Android 11 ou, no futuro, subir `minSdk`/implementar reconhecedor real? Calibrar a carência de
  30 s com os logs do A32 — [ADR 0016](0016-assistente-android-12-voice-service.md).

- **Política de retry ampla** (onde pode e onde não deve haver retry: LLM, STT, TTS, modelos):
  proposta numa sessão separada. Já decidido: manter o reenvio do OkHttp em queda de conexão
  (`retryOnConnectionFailure=true`) — [ADR 0017](0017-testes-e2e-ci.md).

### Validações pendentes (não são decisões de produto)

- Suíte e2e no A32 (D-01/D-02 com áudio real, reboot real C-05) —
  [docs/e2e-roteiro-device.md](../e2e-roteiro-device.md) — e validação manual (LiteLLM real,
  memória, bateria; não é e2e) — [docs/validacao-manual-aparelho.md](../validacao-manual-aparelho.md),
  [ADR 0017](0017-testes-e2e-ci.md).

- Confirmação no A32 da tela bloqueada no wake surface e da qualidade/desempenho do Whisper e do
  "oi, Lume" (recall, falsos aceites, CPU/bateria com tela ligada/apagada e sempre ouvindo) no aparelho ([ADR 0027](0027-wake-word-oi-lume-microwakeword.md#integração-no-app-issue-90), [ADR 0005](0005-stt.md),
  [ADR 0008](0008-assistente-painel-continuidade.md)).
- Validação no A32 das frentes STT/TTS LiteLLM (os prints do TTS estão no PR #10; os do STT estão
  no PR #12); validação no A32 do Lume v2 (PR #23 mergeado: temas/modo,
  carinha/animações, painel com Abrir/Fechar/toque fora/swipe, inclusive bloqueado).
- Validação no A32 do PR #19: TTS real morrendo/atualizando (watchdog/recriação do motor) e
  troca 4G→Wi-Fi na restauração automática ([ADR 0006](0006-tts.md),
  [ADR 0007](0007-sempre-ouvindo.md), [ADR 0012](0012-modelos-e-binarios.md)).
- PR #20 (mergeado em `bcbd069`): no A32, reboot, forçar parada, update e troca de assistente (e
  reexecutar `VoiceServiceRebindDeviceTest`); em Android 8–11, o app fora de *Assistente digital*,
  o ditado de outros apps funcionando e a limpeza de `ENABLED` explícito num update real
  (API 29/30); prints das previews do `AssistantRoleCard`
  ([ADR 0016](0016-assistente-android-12-voice-service.md)).

### Pull requests

PRs #1–#9, #11, #14 (merge `4b8953f`), #16 (merge `1ba0f8a`), #17 (merge `0ce39c6`), #18
(merge `a35f3f2`), #19 (merge `ba73065`), #20 (merge `bcbd069`), #21 (merge `840fb38`), #13
(merge `2cafbee`), #15 (merge `0dc0c0e`), #23 (merge `b902890`), #24 (merge `e00cfa9`), #22
(merge `f884372`) e #10 (merge `5aa38d7`) estão **mergeados**. Aberto na consulta (`gh`,
26/12/2026): **#12** (STT LiteLLM, em revisão). Este registro nasceu no PR #11 (merge `0ea5b16`).
Com o PR #23 mergeado, a Nunito (SIL OFL 1.1) já está nos avisos de terceiros; a tela in-app de
licenças segue pendente ([ADR 0015](0015-licencas-e-atribuicoes.md)).

O PR aberto que edita `docs/decisions/README.md` e ADRs — **#12** (ADR 0005 e índice, rebaseado
sobre `5aa38d7`) — mantém suas atualizações ao rebasear; os detalhes ficam no PR/ADR e aqui fica só
o estado resumido, sem duplicar.

| PR | Título | Estado |
| --- | --- | --- |
| [#1](https://github.com/tiheat/lume-android-assistant/pull/1) | feat(wake): openWakeWord com diagnóstico e calibração | mergeado |
| [#2](https://github.com/tiheat/lume-android-assistant/pull/2) | feat(tts): respostas de voz sem markdown, emojis e links | mergeado |
| [#3](https://github.com/tiheat/lume-android-assistant/pull/3) | feat(voice): abre painel do assistente ao detectar wake word fora da tela | mergeado (`0174211`) |
| [#4](https://github.com/tiheat/lume-android-assistant/pull/4) | test: adiciona testes de borda para módulos existentes | mergeado |
| [#5](https://github.com/tiheat/lume-android-assistant/pull/5) | ci: adiciona workflows do GitHub Actions e documenta o CI | mergeado |
| [#6](https://github.com/tiheat/lume-android-assistant/pull/6) | chore(serena): adiciona configuração do Serena | mergeado |
| [#7](https://github.com/tiheat/lume-android-assistant/pull/7) | chore(design): guardrails de tokens do Design System, previews e documentação | mergeado |
| [#8](https://github.com/tiheat/lume-android-assistant/pull/8) | ci: roda workflows em PR para main e push apenas na main | mergeado |
| [#9](https://github.com/tiheat/lume-android-assistant/pull/9) | test(audio): corrige flake do fan-out no AudioCaptureTest | mergeado |
| [#10](https://github.com/tiheat/lume-android-assistant/pull/10) | feat(tts): voz natural pelo LiteLLM com estilos do Lume e fallback on-device | mergeado (`5aa38d7`; ADR 0006; seção Voz no DS; A32 pendente) |
| [#11](https://github.com/tiheat/lume-android-assistant/pull/11) | docs(decisions): cria registro versionado de decisões, ADRs e estado atual | mergeado (`0ea5b16`) |
| [#12](https://github.com/tiheat/lume-android-assistant/pull/12) | feat(stt): transcrição via LiteLLM com reserva no aparelho e correções do Whisper | **aberto** (em revisão; Transcrição da fala no padrão Lume; A32 pendente) |
| [#13](https://github.com/tiheat/lume-android-assistant/pull/13) | fix(wake): gravação de áudio de diagnóstico vira opt-in (desligada por padrão em debug) | mergeado (`2cafbee`) |
| [#14](https://github.com/tiheat/lume-android-assistant/pull/14) | docs(decisions): correções da revisão do registro (CI real, Lume v2 aprovado, responsabilidades) | mergeado (`4b8953f`) |
| [#15](https://github.com/tiheat/lume-android-assistant/pull/15) | fix(privacy): não envia histórico anterior ao LLM com o aparelho bloqueado | mergeado (`0dc0c0e`; ADR 0008; A32 pendente) |
| [#16](https://github.com/tiheat/lume-android-assistant/pull/16) | test(data): corrige flake de FileStorage no SettingsRepositoryTest | mergeado (`1ba0f8a`) |
| [#17](https://github.com/tiheat/lume-android-assistant/pull/17) | fix(network): exige HTTPS em release e libera cleartext só em debug | mergeado (`0ce39c6`) |
| [#18](https://github.com/tiheat/lume-android-assistant/pull/18) | docs(licenças): adiciona avisos de terceiros, atribuição e pendências (ADR 0015) | mergeado (`a35f3f2`) |
| [#19](https://github.com/tiheat/lume-android-assistant/pull/19) | fix(voice): corrige TTS sem onDone e download automático em rede medida (P2-6, P2-8) | mergeado (`ba73065`) |
| [#20](https://github.com/tiheat/lume-android-assistant/pull/20) | fix(voice): assistente digital só no Android 12+ e religamento do serviço de voz sob evidência | mergeado (`bcbd069`) |
| [#21](https://github.com/tiheat/lume-android-assistant/pull/21) | fix: corrige achados P2 de áudio, SSE, erros HTTP e modelos | mergeado (`840fb38`) |
| [#22](https://github.com/tiheat/lume-android-assistant/pull/22) | ci(instrumented): roda wake surface no CI e falha classe pulada | mergeado (`f884372`; ADR 0011) |
| [#23](https://github.com/tiheat/lume-android-assistant/pull/23) | feat(ui): Lume v2 + Design System em todo o app | mergeado (`b902890`; ADR 0009/0010; A32 pendente; #10 portou Voz e #12 porta Transcrição da fala) |
| [#24](https://github.com/tiheat/lume-android-assistant/pull/24) | docs(licenças): licencia código próprio em Apache-2.0 | mergeado (`e00cfa9`; ADR 0015) |

## Como manter o registro vivo

1. **No mesmo PR que implementa** uma decisão, plano ou mudança de estado, adicione um ADR novo
   (próximo número) ou atualize o ADR existente e a tabela/estado atual deste índice.
2. **Sem duplicar:** detalhes de design e convenções ficam em `docs/design/README.md` (ou doc
   referenciado); ADRs guardam decisão/contexto/evidências; este índice resume e linka. Se um
   número/fato já está no ADR, não repita aqui.
3. **Responsabilidades por frente:** PRs de STT via LiteLLM atualizam o
   [ADR 0005](0005-stt.md); PRs de TTS via LiteLLM atualizam o [ADR 0006](0006-tts.md); ambos
   atualizam este índice no mesmo PR (em andamento: PR #12; o PR #10 já foi mergeado).
4. Atualize o status quando houver merge (`aprovada`), validação no A32/emulador (`validada`) ou
   início/conclusão de frente (`em andamento` → `aprovada`/`validada`), e remova a pendência
   resolvida da lista acima.
5. Se algo ainda for incerto, registre explicitamente como `verificar` em vez de afirmar; não use
   `verificar` como status.
6. O `AGENTS.md` traz a regra resumida do projeto e o
   [.github/pull_request_template.md](../../.github/pull_request_template.md) traz o item de
   checklist para isso valer em todos os PRs.
