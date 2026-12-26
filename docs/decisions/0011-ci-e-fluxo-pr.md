# ADR 0011 — CI GitHub Actions e fluxo de PR

- **Status:** aprovada (em uso); falha intermitente de CI corrigida no PR #16 (merge `1ba0f8a`); CI da `main` pós-#16 verde; CI instrumentado (wake surface) mergeado no PR #22 (merge `f884372`)
- **Registrado em:** 22/12/2026
- **Evidências:** [.github/workflows/ci.yml](../../.github/workflows/ci.yml),
  [.github/workflows/design-guardrails.yml](../../.github/workflows/design-guardrails.yml),
  [.github/workflows/android-instrumented.yml](../../.github/workflows/android-instrumented.yml),
  [README — CI](../../README.md#ci-github-actions),
  [PR #5](https://github.com/tiheat/lume-android-assistant/pull/5),
  [PR #8](https://github.com/tiheat/lume-android-assistant/pull/8),
  [PR #9](https://github.com/tiheat/lume-android-assistant/pull/9),
  [PR #16](https://github.com/tiheat/lume-android-assistant/pull/16)

## Contexto

O projeto precisava validar PRs automaticamente sem depender de secrets e sem deixar o CI lento
ou instável; testes instrumentados em emulador são demorados e dependem de download de modelos em
runtime. Além disso, pushes em branches de feature disparavam execuções duplicadas (push +
pull_request).

## Decisão

- **Gatilhos:** `ci.yml` e `design-guardrails.yml` rodam em **`pull_request` para `main`**, em
  **`push` apenas na `main`** (validação pós-merge) e manualmente (**`workflow_dispatch`**). Push
  em branch de feature não dispara, só o PR (PR #8).
- **`ci.yml`:** `ubuntu-latest`; instala JDK 17 e Gradle 9.6.1 (era 8.14.3 até o [ADR 0028](0028-agp-9-r8-otimizado.md)) pelo `mise.toml`
  (`jdx/mise-action`), componentes do Android SDK (`platform-tools`, `platforms;android-37.0`,
  `build-tools;37.0.0`; eram 35 e 36.0.0 até o [ADR 0022](0022-target-sdk-37.md)), cache do Gradle, cache de `app/libs` + `app/build/oww-models` (chave pelo
  hash do `mise.toml`) e roda **`mise run check`** (`testDebugUnitTest` com os modelos reais do
  openWakeWord, `assembleDebug` e `lintDebug`). Publica como artefato o APK debug, relatórios de
  teste e `lint-results-debug.html` (retenção de 7 dias). **Não usa secrets.** Estimativa no
  README: ~3–6 min com cache frio, ~2–4 min com cache.
- **`design-guardrails.yml`:** mesmos gatilhos; roda `mise run design-check` (guardrail do Design
  System, ver [ADR 0010](0010-design-system-guardrails.md)).
- **`android-instrumented.yml`:** reorganizado pelo [ADR 0017](0017-testes-e2e-ci.md) (smoke em
  PR/push, nightly diário em matriz API 26/30/35, ciclo de vida, release e artefatos de falha); o
  texto a seguir descreve a versão anterior (PR #22), que segue valendo para seed/cache/verificação
  dos XMLs. Roda em **`pull_request` para `main`** e **`push` na `main`**
  (filtro `paths`: `app/**`, `gradle/**`, workflow/scripts, `mise.toml` e build raiz), **semanalmente**
  (segunda, 06:23 UTC) e manualmente (**`workflow_dispatch`**), com input `test_class` (validado
  por regex) e input `wake_surface` (padrão `true`); concorrência só cancela PR. Sobe emulador
  API 35 (`google_apis`, `x86_64`, perfil `pixel_6`) com KVM, cache do AVD (`~/.android/avd`) e
  cache dos modelos de voz (~114 MB: Whisper/VAD, openWakeWord e KWS em
  `app/build/device-models`, baixados por `mise run device-models` com tamanho + SHA-256). O
  script `.github/scripts/run-instrumented.sh` instala o APK debug, semeia `filesDir/models` via
  `adb shell run-as` (verifica tamanhos e falha explicitamente se não aplicar) e roda
  `connectedDebugAndroidTest` com `-Pandroid.experimental.testOptions.uninstallIncompatibleApks=true`
  para preservar os dados no reinstall; o runner `DeviceModelsAndroidJUnitRunner` confere o seed
  antes dos testes. Passa `-Pandroid.testInstrumentationRunnerArguments.wakeSurface=true` quando
  `wake_surface` está ligado e, ao final, `.github/scripts/check-instrumented-results.py` lê os
  XMLs e falha se uma classe inteira foi pulada; exige as quatro classes críticas quando não há
  `test_class` (ou a classe escolhida quando há). Só `AlwaysListeningControlDeviceTest` (manual,
  com argumentos próprios) é liberada como pulada. Os testes de device ainda dependem de rede
  para o que não estiver em cache e o run é mais demorado; o A32 segue como alvo de validação
  real. Primeiro run do workflow (PR #22, run 51221949430) verde: seed OK com 11 arquivos,
  34 testes executados, 3 pulados permitidos e 0 falhas; para o suite completo no emulador,
  `WakeFollowUpDeviceTest` restaura o controlador do `AppContainer` e `AndroidPortsDeviceTest`
  abre `MainActivity` para o foco de áudio no Android 15+.
- **`release.yml`:** build de release só por `workflow_dispatch`, com secrets opcionais de keystore
  e Sentry; decisão, inputs e limitações no [ADR 0019](0019-build-de-release.md).
- **Fluxo de PR adotado:** trabalho em branch temática a partir da `main` atual → commits focados
  com o e-mail pessoal → PR para `main` (histórico PRs #1–#17) com descrição de resumo, validação
  e observações. PR de tela inclui prints das previews do Compose e checklist do Design System
  ([ADR 0010](0010-design-system-guardrails.md)); PR sem tela marca "não se aplica". Merge é feito
  depois da revisão; o CI roda no PR e de novo no push da `main`. Não fazer merge de PR sem
  validação/revisão; não commitar segredos ([ADR 0002](0002-segredos-identidade.md)). Para testar
  PRs de nova feature, `workflow_dispatch` continua disponível.
- **Validação:** `actionlint` e parse YAML validados no PR #8; CI e guardrails passaram no PR #3
  (`c13a27e`) e no push da `main` `bd0c195`; `mise run check` passou localmente nos PRs. Os
  workflows foram validados com `mise run check`/`design-check` localmente antes de existir runner
  (PR #5/#7). O push de `0174211` teve falha intermitente no CI (ver abaixo); o mesmo código passou
  em `0ea5b16`, e o CI da `main` pós-#16 (`1ba0f8a`) passou.
- **Correção de flake (PR #9):** `AudioCaptureTest` foi corrigido só no teste (latch contando os
  4 eventos do fan-out e `stop()` em `finally`); 50/50 execuções passaram. Não houve alteração de
  produção.
- **Correção de flake de DataStore (PR #16, merge `1ba0f8a`):** o push da `main` em `0174211`
  (merge do PR #3) falhou em `SettingsRepositoryTest` > "escuta sempre ligada sobrevive a um novo
  processo" (`IllegalStateException` em `FileStorage.kt:52`: múltiplos DataStores ativos no mesmo
  arquivo). Era o teste: `first.cancel()` não aguardava o scope do DataStore terminar de fechar o
  arquivo antes de a segunda instância simulando outro processo ser criada. Corrigido com
  `cancelAndJoin()` no teste e no tearDown dos demais testes DataStore (`SettingsRepositoryTest`,
  `SettingsRepositoryEdgeTest` e `SecretStoreDeviceTest`), sem mudança de produção (o delegate
  `preferencesDataStore` é singleton por processo). 50/50 execuções locais passaram e
  `mise run check` passou no PR #16. O próprio PR #16 também atualizou este ADR e o índice antes
  do merge; a `main` pós-merge (`1ba0f8a`) passou no CI e nos guardrails.

## Falha intermitente de CI (corrigida no PR #16)

- **Push do merge `0174211` (PR #3):** o workflow **CI** falhou em
  `SettingsRepositoryTest > "escuta sempre ligada sobrevive a um novo processo"`
  (`java.lang.IllegalStateException`, `FileStorage.kt:52`; 250 testes, 1 failed, 1 skipped) — run
  [51209144399](https://github.com/tiheat/lume-android-assistant/actions/runs/51209144399). O workflow
  **Design System guardrails** passou no mesmo push
  ([51209144453](https://github.com/tiheat/lume-android-assistant/actions/runs/51209144453)).
- **Falha intermitente:** o mesmo código passou em `0ea5b16` — não há mudança em `app/` entre
  `0174211` e `0ea5b16`, e o CI do PR #3 (`c13a27e`) também passou. O CI e os guardrails passaram
  no push `0ea5b16`
  ([51210321194](https://github.com/tiheat/lume-android-assistant/actions/runs/51210321194),
  [51210321320](https://github.com/tiheat/lume-android-assistant/actions/runs/51210321320)).
- **Status atual:** falha intermitente corrigida no [PR #16](https://github.com/tiheat/lume-android-assistant/pull/16)
  (merge `1ba0f8a`); sem pendência de correção do teste. **CI da `main` pós-#16 (`1ba0f8a`): verde**
  — CI ([51212704893](https://github.com/tiheat/lume-android-assistant/actions/runs/51212704893)) e
  guardrails ([51212704992](https://github.com/tiheat/lume-android-assistant/actions/runs/51212704992)).

## Alternativas e consequências

- **Sem secrets:** simplifica o CI e evita exposição; os modelos/openWakeWord são baixados de URLs
  públicas com SHA-256 e cacheados.
- **Instrumentados no CI:** rodam em PR/push da `main` (com filtro de `paths`), semanalmente e
  sob demanda, com cache de AVD e dos modelos (~114 MB) para reduzir o custo; a suíte completa
  continua mais demorada e dependente de rede para o que não estiver em cache, e a validação no
  A32 segue sendo a real.
- **`push` na `main`:** garante validação pós-merge, com o custo de um run adicional na `main`.

## Links

- [README — CI (GitHub Actions)](../../README.md#ci-github-actions)
- [PR #5 — workflows do GitHub Actions](https://github.com/tiheat/lume-android-assistant/pull/5)
- [PR #8 — gatilhos PR main + push só main](https://github.com/tiheat/lume-android-assistant/pull/8)
- [PR #9 — correção de flake no AudioCaptureTest](https://github.com/tiheat/lume-android-assistant/pull/9)
- [PR #16 — correção do flake de DataStore no SettingsRepositoryTest](https://github.com/tiheat/lume-android-assistant/pull/16)
- [.github/pull_request_template.md](../../.github/pull_request_template.md)
