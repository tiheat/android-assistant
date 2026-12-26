# ADR 0017 — Testes e2e: categorias, injeção debug-only e CI em emulador

- **Status:** em andamento — suíte, scripts e workflow implementados no
  [PR #33](https://github.com/tiheat/lume-android-assistant/pull/33)
  ([issue #30](https://github.com/tiheat/lume-android-assistant/issues/30)); smoke, completo, ciclo de
  vida e release verdes no emulador local (API 37 arm64); smoke do CI (API 35) verde no PR
  depois da correção do foco de áudio (ver *Pendências*); o completo em matriz 26/30/35 só roda depois do merge (`workflow_dispatch`
  e `schedule` exigem o workflow na `main`); a 1ª matriz pós-merge falhou e foi corrigida no PR
  `fix/e2e-matrix` (decisão 19; novo run `verificar`); suíte no A32 (D-01/D-02, C-05) e validação
  manual ([validacao-manual-aparelho.md](../validacao-manual-aparelho.md), fora do e2e) pendentes
  com o usuário.
- **Registrado em:** 23/12/2026
- **Evidências:** [docs/e2e-roteiro-device.md](../e2e-roteiro-device.md) (catálogo e roteiro),
  [.github/workflows/android-instrumented.yml](../../.github/workflows/android-instrumented.yml),
  [.github/scripts/](../../.github/scripts/) (`run-instrumented.sh`, `e2e-lifecycle.sh`,
  `release-smoke.sh`, `ci-*.sh`), [app/src/androidTest/…/e2e/](../../app/src/androidTest/java/com/tiago/androidassistant/e2e/),
  [TestHooks (debug)](../../app/src/debug/java/com/tiago/androidassistant/TestHooks.kt) /
  [TestHooks (release)](../../app/src/release/java/com/tiago/androidassistant/TestHooks.kt),
  [LlmFailureMatrixTest](../../app/src/test/java/com/tiago/androidassistant/core/LlmFailureMatrixTest.kt),
  [E2eCatalogTest](../../app/src/test/java/com/tiago/androidassistant/e2e/E2eCatalogTest.kt),
  [mise.toml](../../mise.toml) (`e2e-smoke`, `e2e-full`, `e2e-device`, `e2e-lifecycle`, `release-smoke`)

## Contexto

A issue #30 pede uma suíte e2e executável por comando (local/CI) que cubra o fluxo wake → captura
→ STT → LLM → TTS → volta a escutar e os cenários de falha (voz, rede/LLM, ciclo de vida, foco de
áudio, configurações em runtime), com relatório de falhas, métricas de não-regressão, smoke de
release e roteiro no Galaxy A32 para o que depende de áudio real. Já havia ~34 instrumentados
(motores reais com WAV) e um workflow de emulador; faltavam categorias, UI, serviço real com
fakes, servidor LLM fake no aparelho, ciclo de vida, release e métricas.

## Decisão

1. **Framework:** AndroidX Test (JUnit4) + Compose UI Test + UI Automator, no mesmo processo do
   app. Maestro/caixa-preta não injeta áudio nem LLM; Robolectric não roda sherpa/ORT/TTS/serviços.
   Lógica pura e a matriz de rede ficam em JVM (rápidas).
2. **Categorias** (`e2e/Categories.kt`), filtradas pelo runner: `@Smoke` (PR/push),
   `@Full` (nightly; o filtro é `notAnnotation=DeviceOnly`), `@DeviceOnly` (A32, `-e deviceOnly
   true`). Toda classe instrumentada tem exatamente uma; `E2eCatalogTest` garante isso e que o
   catálogo do roteiro cita testes que existem.
3. **Injeção só no debug:** `TestHooks` em `src/debug` (microfone, LLM, TTS, configurações,
   bloqueio, prazos, controlador inteiro) e um homônimo constante em `src/release`; o
   `AppContainer` monta o controlador com eles, então serviço, painel e tela principal usam as
   mesmas peças fakes. Substitui a troca por reflexão do `WakeFollowUpDeviceTest`. As
   configurações do usuário não são gravadas (exceto "sempre ouvindo", salvo e restaurado).
4. **Fakes:** microfone por fila de WAV (~2x tempo real; ruído/silêncio/inversões gerados no teste
   a partir dos WAVs já versionados), TTS fake determinístico no fluxo (real em
   `VoicePipelineDeviceTest`, T-02 e D-01), LLM real (`OpenAiChatClient`) contra MockWebServer SSE
   em `127.0.0.1` (cleartext só no debug). Nenhum LLM real nem segredo nos testes.
5. **Sem barge-in por voz** (mantido): o microfone fica fechado durante a fala (eco no KWS); o
   cenário de barge-in testa a interrupção explícita (invocação/"Cancelar"). **Atualizado pelo [ADR 0031](0031-interacao-continua-e-modalidade.md):** com o texto da resposta completo, a fala segue em cauda com o KWS reaberto (barge-in pela wake word, com defesas contra eco) e o texto digitado é aceito; o microfone continua fechado enquanto o texto ainda chega.
6. **Sem retry automático no app** (**superado pelo [ADR 0020](0020-politica-de-retry.md)**: 1 retry só antes de resposta aproveitável; a decisão de `retryOnConnectionFailure=true` abaixo continua; texto original abaixo): a falha vira aviso e o
   próximo turno reconecta. Registrado o comportamento do transporte: o OkHttp reenvia o POST
   **uma vez** quando a conexão cai antes de qualquer resposta (`retryOnConnectionFailure`
   padrão), então um pedido pode chegar duas vezes ao LiteLLM. **Decisão do usuário (aprovada,
   23/12/2026): manter `retryOnConnectionFailure=true`** — recupera conexões velhas do pool (troca
   de rede no celular) e o risco de pedido duplicado é aceito. `LlmFailureMatrixTest` trava a
   decisão (teste dedicado) e conta os pedidos com o reenvio. Uma política de retry mais ampla
   (onde pode e onde **não** deve haver retry: LLM, STT, TTS, download de modelos) será proposta
   numa sessão/PR separados (feita: [ADR 0020](0020-politica-de-retry.md); cenários L-15..L-18).
7. **Orçamento do LiteLLM:** HTTP 422 com `"type": "budget_exceeded"` (spike do LiteLLM) vira aviso
   próprio ("Orçamento de uso do LLM esgotado… aumente o limite (budget) da chave…"), distinto do
   429; detectado pelo tipo no corpo, que nunca vai para a tela (`LlmException.Http.isBudgetExceeded`).
8. **Correção encontrada pelos testes:** o cancelamento do `OpenAiChatClient` usava
   `invokeOnCompletion`, que só dispara quando a leitura bloqueada termina; com o servidor travado,
   "Cancelar" e o teto da resposta esperavam o `readTimeout` (60 s). Agora um filho no IO chama
   `call.cancel()` no cancelamento (L-09/L-14).
9. **CI (GitHub, repo público, runners padrão grátis):** `ubuntu-latest` + `android-emulator-runner`
   x86_64 com KVM. PR/push: smoke no API 35 com AVD em cache + passe de permissão negada + smoke de
   release na mesma sessão. Nightly (diário 06:23 UTC) e manual: suíte completa + ciclo de vida
   (`install -r`, `kill -9`, tela apagada, boot simulado via `adb root`) em matriz API 26/30/35;
   release no 35. Só o AVD do 35 vai para o cache (limite de 10 GB por repositório e 14 GB de
   disco no runner); 26/30 criam o AVD a cada noite. `wakeSurface` só no 35 (assistente digital
   só no Android 12+). Classe inteira pulada continua falhando, com exceções explícitas por API.
10. **Permissão negada:** revogar mata o processo do teste, então U-04 roda num passe próprio
    (`am instrument`) com a permissão revogada antes, e o script confere que executou.
11. **Relatório:** em falha, screenshot, pilha, logcat e `dumpsys` (serviços/notificações) em
    `files/e2e-artifacts/`; o script puxa com `run-as`, junta logcat completo, métricas, sondagem
    do TTS, ciclo de vida e release em `app/build/e2e-artifacts/` (artifact do CI + resumo no job).
12. **Métricas:** latência por etapa e PSS (`E2E_METRIC`) com tetos folgados por perfil
    (`emulator`/`device`) em `assets/e2e/metrics-baseline.json` e tolerância por argumento; bateria
    só no A32 (`batterystats`, roteiro). Os tetos pegam regressão grosseira, não ruído.
13. **Release:** `-PreleaseDebugSigning=true` (flag do [ADR 0019](0019-build-de-release.md), que
    substituiu o `-PreleaseSmoke=true` original) assina o release com a chave de debug **só para
    instalar** (nunca distribuir); o smoke confere libs nativas das duas ABIs, instala por cima do debug (mesma
    assinatura, reaproveita os modelos), abre, escuta e invoca sem `UnsatisfiedLinkError`/crash.
14. **minSdk 26 mantido:** nada nesta frente exigiu subir.
15. **Foco de áudio no Android 15+:** o sistema só concede foco a app em primeiro plano ou com
    serviço em foreground. O primeiro smoke do CI (API 35) falhou nos cenários que ligavam o
    controlador sem tela visível (aviso "Áudio ocupado…", sem fala nem tom); o `E2eHarness` agora
    abre a tela principal antes de escutar, como em produção (FGS ou tela/painel visível) e como o
    `AndroidPortsDeviceTest` já fazia. No API 37 local o foco era concedido mesmo assim.
16. **Aparelho do usuário volta como estava:** os scripts guardam o assistente padrão e o "sempre
    ouvindo" no início e restauram num `trap` de saída; o teste de serviço também guarda o valor em
    arquivo e o restaura num próximo run se a instrumentação morrer antes do `@After`. O
    `release-smoke.sh` reinstala o debug no fim. O roteiro pede o A32 sem PIN (o
    `wm dismiss-keyguard` não destrava PIN) ou que o usuário desbloqueie quando a tela acender.
17. **Actions por tag, não por SHA:** mantida a convenção dos workflows existentes (`ci.yml`,
    `design-guardrails.yml`: `@vN` de publicadores conhecidos, `permissions: contents: read`, sem
    secrets). Pinar por SHA sem Dependabot congelaria correções de segurança; fica como endurecimento
    futuro junto com Dependabot para `github-actions`.
18. **Filtro `paths` mantido:** PR só de docs não sobe o emulador (~15 min). A `main` não tem
    proteção de branch nem rulesets (consultado em 23/12/2026), então nenhum check obrigatório fica
    pendente. Se o smoke virar check obrigatório, trocar o filtro por um job de detecção de
    mudanças que pula o smoke (job pulado conta como sucesso).

19. **Matriz completa pós-merge (run [51397572481](https://github.com/tiheat/lume-android-assistant/actions/runs/51397572481)):**
    falhou nos 3 jobs; corrigido no PR `fix/e2e-matrix` (`verificar` o novo run).
    - **C-04 (26/30/35):** o script fazia `am force-stop` antes do `BOOT_COMPLETED` simulado; o
      force-stop deixa o pacote em *stopped* e o sistema não entrega broadcast a pacote parado
      (no API 35: `BOOT_COMPLETED … receiversSize:0`). No boot real o app não está parado. Agora o
      broadcast vai com `--include-stopped-packages`; o force-stop fica (zera processo e serviço
      sticky, sem falso positivo do C-02) e a falha passa a mostrar o `stopped=` e o resultado do
      `am broadcast`. C-05 (reboot real) segue só no A32 (`REAL_REBOOT=true`).
    - **C-02 (API 30, falso positivo):** `run-as … kill -9` respondeu `kill: unknown pid` e não
      matou nada (pid 8923 -> 8923), mas o C-02 passou. Agora o `adb root` (quando há) vale para
      C-02 e C-04, o kill vai como root, e o C-02 espera o pid antigo sumir e exige pid novo. Sem
      root (A32), se o `run-as` não matar o processo, o C-02 sai **SKIP** com o motivo, não PASS
      nem FAIL: não há outro jeito sem root de matar só o processo mantendo o serviço sticky (`am
      kill` não mata FGS; `am force-stop` para o serviço e o sticky não volta). No CI o C-02 roda
      com root. `USE_ROOT=false` simula o aparelho no emulador. Se o `run-as kill` funciona no
      A32 (Android 13): `verificar` no próximo `mise run e2e-device`.
    - **`VoicePipelineDeviceTest` (API 30):** não era latência: o `AppsFilter` bloqueava o app de
      ver `com.google.android.tts` (visibilidade de pacotes do Android 11 com targetSdk 35), o
      `TextToSpeech` não iniciava (`TTS_PROBE … init=false engine=null`), o controlador ia de
      `Thinking` direto a `Listening` e o teste esperava `Speaking` por 60 s. **Bug de produção
      no Android 11** (resposta sem voz): o manifest ganhou `<queries>` com
      `android.intent.action.TTS_SERVICE`. No API 35 o bind passou pelo `system_server` e
      funcionou sem isso; no 26 não há filtro. O teste agora falha na hora se voltar a ouvir sem
      falar (com o aviso do controlador), e o T-01 falha se o sistema tem motor TTS que o app não
      enxerga (antes o T-02 só pulava e escondia o problema). No API 26 o
      `pm query-services --brief` não lista o motor (run 51404979413: `motores(sistema)=[]`,
      `init=true`), então essa checagem fica inerte lá, sem falso positivo; o API 26 não tem
      visibilidade de pacotes.
    - **S-08 no API 35 (run [51411422798](https://github.com/tiheat/lume-android-assistant/actions/runs/51411422798)):**
      depois da falha do microfone, o teste chamava `controller.start()` direto; o `onSessionEnd`
      da sessão que falhou (assíncrono: lê o DataStore e só depois encerra) parou o serviço ~230
      ms depois do erro, e o `onDestroy` (`controller.stop()`) derrubou a sessão nova
      (`Error → Preparing → "Carga cancelada" → Stopped`; o teste esperou `Listening` 60 s). A
      mesma janela existe em produção: "Tentar de novo" (UI → `AssistantService.start`) logo
      depois do erro. Correção no app: a sessão que termina sai de `session` antes do
      `onSessionEnd` e o serviço só encerra se `controller.hasActiveSession()` for falso. O S-08
      agora tenta de novo pelo serviço, como a UI, e exige a escuta e o serviço de pé 2 s depois;
      teste JVM novo no `AssistantControllerTest`. Sem aumentar timeout.
    - **Evidência local** (emulador API 30 `google_apis` arm64, 23/12/2026): ciclo de vida C-01..C-04
      PASS; A/B do boot: sem a flag `stopped=true` e o receiver não recebe, com a flag recebe e o
      pacote sai de *stopped*; `run-as kill -9` responde `unknown pid` e o processo segue vivo. A/B
      do TTS: sem `<queries>`, T-01 e `VoicePipelineDeviceTest` falham na hora ("Sem voz: Falha
      ao inicializar o TTS (status=-1)"); com `<queries>`, `TTS_PROBE api=30 init=true` e os 3
      testes passam. CI x86_64 nas 3 APIs: `verificar`.

19a. **Seed de modelos por arquivo (API 26)** (24/12/2026): o run 51625057353 (job "E2E completo
    (emulador API 26)", 159570194193) falhou antes dos testes: o `tar -x` do toybox do API 26
    tentava `chown 1001:1001` (uid/gid do runner, gravados pelo tar do host) como app e dava
    `Operation not permitted`, sem extrair nada. `run-instrumented.sh` agora copia só os arquivos
    faltando/divergentes, um a um, com `run-as sh -c 'cat > files/models/<rel>'` (o app grava com
    o próprio uid, sem chown; `cat >` trunca e substitui divergentes). A verificação por
    `stat -c %s` continua e `die` aborta se a cópia ou o tamanho falhar. Escolhido por ser o mais
    simples: não depende de opções do toybox tar nem de root. Evidência local: emulador API 30
    arm64 (cópia de 1.087.958 bytes íntegra por `cmp`, substituição de arquivo divergente,
    subdiretórios); API 26 só no CI (`verificar`).

20. **E2e é só teste automatizado** (pedido do usuário, 23/12/2026: "ou é teste automatizado ou não
    é"): o catálogo de `docs/e2e-roteiro-device.md` só tem cenários Smoke/Full/DeviceOnly/Host/JVM
    com teste ou script citado; `E2eCatalogTest` cobra isso. Saíram do catálogo os antigos D-03
    (roteiro com LiteLLM real) e M-03 (bateria), que não tinham teste; C-05 (reboot real) virou
    Host, porque o script verifica sozinho (a pessoa só desbloqueia). O que é conferido por uma
    pessoa ficou em [docs/validacao-manual-aparelho.md](../validacao-manual-aparelho.md) (preparação
    do A32, checklist `MA-xx` com o LiteLLM real, memória/bateria, registro das evidências), com a
    skill de usuário `validar-aparelho` (fora do repo, `~/.config/opencode/skills/`) para um agente
    conduzir o processo.

## Alternativas consideradas

- **Gradle Managed Devices / ATD:** API ≥ 27 (não cobre o minSdk 26) e a imagem ATD não tem
  apps Google/TTS/SystemUI completos; fica opcional.
- **Firebase Test Lab / self-hosted A32 no CI:** custo/cota e segredo (FTL); risco de executar
  código de PR em runner próprio num repo público (self-hosted). Fora do escopo inicial (etapa 7
  da proposta); o A32 segue pelo roteiro `mise run e2e-device`.
- **Reboot real no CI:** caro e instável no emulador do runner; o boot é simulado com
  `BOOT_COMPLETED` como root e o reboot real fica no roteiro (`REAL_REBOOT=true`).

## Consequências

- `mise run check` ganha `LlmFailureMatrixTest` e `E2eCatalogTest` (JVM). O smoke do PR fica em
  ~10–15 min no CI (`verificar` no primeiro run); o nightly em matriz, ~40–60 min por API.
- Cada cenário novo precisa de ID no catálogo e de categoria na classe (o teste JVM cobra).
- A sondagem `TTS_PROBE` registra por API se a imagem `google_apis` tem pt-BR (sem doc oficial);
  a fala real só roda quando há.

## Pendências

- **Primeiro smoke no CI** (PR #33): o 1º run ([51386876827](https://github.com/tiheat/lume-android-assistant/actions/runs/51386876827),
  API 35 x86_64) falhou em 4 de 12 testes (V-01, V-05, L-01, L-04) por foco de áudio recusado no
  Android 15 (decisão 15); passaram U-04 (permissão negada), S-01/S-03, U-01, L-09,
  `VoiceInteractionManifestDeviceTest` e o release R-01..R-04. Corrigido no mesmo PR: o run [51392956692](https://github.com/tiheat/lume-android-assistant/actions/runs/51392956692) (`a91f59e`) ficou **verde** (smoke + permissão negada + release).
- **Completo em matriz 26/30/35:** o 1º run pós-merge ([51397572481](https://github.com/tiheat/lume-android-assistant/actions/runs/51397572481))
  falhou em C-04 (3 APIs) e no `VoicePipelineDeviceTest` (API 30); causas e correções na decisão
  19. Novo run `gh workflow run android-instrumented.yml -f suite=full` depois do merge do
  `fix/e2e-matrix` (`verificar`).
- **Política de retry ampla** (LLM, STT, TTS, modelos; onde não deve haver retry): [ADR 0020](0020-politica-de-retry.md)
  (PR #36). O reenvio do OkHttp em queda de conexão já foi decidido (mantido, decisão 6).
- Calibração dos tetos de métrica com dados reais do CI e do A32 (`verificar`).
- Suíte no A32: D-01/D-02 (áudio real) e C-05 (reboot real). Validação manual (LiteLLM real,
  inclusive orçamento baixo; memória e bateria) pelo
  [passo a passo](../validacao-manual-aparelho.md), com registro no PR/issue.
- Opcional (etapa 7): Gradle Managed Devices, Firebase Test Lab ou runner self-hosted só por
  `workflow_dispatch`.
