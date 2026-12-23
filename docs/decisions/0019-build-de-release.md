# ADR 0019 — Build de release manual no GitHub Actions

- **Status:** em andamento (workflow, assinatura opcional e environment `release` protegido
  implementados no [PR #34](https://github.com/tiheat/lume-android-assistant/pull/34); primeiro run no
  GitHub, keystore de produção e Sentry pendentes)
- **Registrado em:** 23/12/2026
- **Evidências:** [.github/workflows/release.yml](../../.github/workflows/release.yml),
  [.github/scripts/release-build.sh](../../.github/scripts/release-build.sh),
  [app/build.gradle.kts](../../app/build.gradle.kts) (versão por propriedade e `signingConfigs`),
  [mise.toml](../../mise.toml) (`release`, `release-inspect`),
  [README — Build de release](../../README.md#build-de-release-manual),
  [issue #29 — publicação na Play Store](https://github.com/tiheat/lume-android-assistant/issues/29)

## Contexto

Até aqui o CI só gerava o APK debug ([ADR 0011](0011-ci-e-fluxo-pr.md)). O `release` não tinha
`signingConfig` (o `assembleRelease` saía sem assinatura e não instalava), o minify estava
desligado (`isMinifyEnabled = false`) e `versionCode`/`versionName` eram fixos (`1`/`0.1.0`). A
publicação na Play ([issue #29](https://github.com/tiheat/lume-android-assistant/issues/29)) precisa de
AAB assinado com versionamento, e a integração do Sentry (outra frente, ainda fora da `main`) lê
`SENTRY_DSN` do ambiente/`local.properties` e envia o mapping do R8 com `SENTRY_AUTH_TOKEN` pelo
plugin Gradle. Não existe keystore de produção nem conta na Play ainda.

## Decisão

- **Workflow `release.yml` só por `workflow_dispatch`:** nunca em `pull_request` (nem de fork) nem
  em push; só quem tem escrita no repositório dispara, e o job tem
  `if: github.repository == 'tiheat/lume-android-assistant'` para não rodar em forks.
  `permissions: contents: read`, checkout com `persist-credentials: false`. Todas as actions são
  fixadas por SHA (com a versão em comentário) e o `jdx/mise-action` roda com `cache: false`.
- **Dois jobs e environment `release`:** o job `plan` (sem secrets, sem environment) valida os
  inputs, resolve o `ref` para um SHA e escreve no resumo o pedido (quem disparou, ref, commit,
  inputs). O job `release` usa `environment: release`, recebe os secrets só depois da aprovação e
  compila exatamente o SHA fixado pelo `plan`. O environment foi criado via API em 23/12/2026 com
  *required reviewers* = `tiheat` (*prevent self-review* desligado: um mantenedor só), *deployment
  branches* = só `main` e *admins bypass* desligado; os passos para recriar/conferir estão no
  [README](../../README.md#environment-release-já-configurado). Os secrets ficam no environment
  (`gh secret set … --env release`), não no repositório.
- **Inputs:** `ref` (branch/tag/SHA, validado por regex), `artifact` (`apk`, `aab` ou `both`),
  `version_name` e `version_code` (validados; repassados como `-PversionName`/`-PversionCode`,
  que o Gradle também valida; com keystore de produção, `version_code` é obrigatório, porque o
  padrão `1` do `build.gradle.kts` só serve para builds manuais e a Play exige que ele cresça a
  cada envio — o job não consulta a Play), `signing` (`auto`, `release`, `debug`), `require_sentry` e
  `dry_run` (compila e valida sem enviar mapping ao Sentry e sem publicar artefato).
- **Secrets, todos opcionais, só em GitHub Actions secrets** (nunca no git, nem em PR de fork, que
  não recebe secrets): `ANDROID_KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`,
  `KEY_PASSWORD`, `SENTRY_DSN`, `SENTRY_AUTH_TOKEN`. Cada passo recebe por `env` só o que usa; os
  scripts testam presença (`secrets.X != ''`) e nunca imprimem valores.
- **Assinatura:** com os quatro secrets do keystore, o job decodifica o keystore em
  `$RUNNER_TEMP` (`umask 077`), confere senha e alias com `keytool` e `KEY_PASSWORD` assinando um
  JAR descartável com `jarsigner` (em PKCS12 o `keytool` ignora a senha da chave; o `jarsigner`
  não), com erro claro em cada caso, passa
  `ANDROID_KEYSTORE_PATH` + senhas ao Gradle e apaga o arquivo no fim. Sem eles, `signing=auto`
  cai na **chave de debug gerada no runner** (`-PreleaseDebugSigning=true`, que também vence um
  `ANDROID_KEYSTORE_PATH` presente) com aviso no run;
  `signing=release` falha se faltar algum secret; keystore incompleto (1–3 dos 4) sempre falha.
  Localmente, sem variável nem propriedade, o `assembleRelease` continua sem assinatura.
- **Sentry:** `SENTRY_DSN` vai ao build quando existe (vazio = app sem Sentry; `require_sentry`
  falha se faltar). Antes do build, `mise run release-inspect` vê se existem os tasks
  `minifyReleaseWithR8` (minify ligado) e do plugin do Sentry; `SENTRY_AUTH_TOKEN` só chega ao
  Gradle com minify ligado, plugin aplicado, token presente e sem `dry_run`. Com minify ligado e
  sem token/plugin, o run avisa (ou falha com `require_sentry`). Hoje o minify está desligado e o
  plugin não está na `main`: o token nunca é usado.
- **Artefato:** só APK e/ou AAB e `SHA256SUMS`; o job confere a assinatura (`apksigner verify`,
  `jarsigner -verify`) e publica como artifact `release-<formato>-<sha>-<assinatura>` com
  **14 dias** de retenção. Resumo no job summary (assinatura, DSN presente/ausente, minify,
  mapping enviado, SHA-256).
- **Mapping do R8 nunca no artifact:** o repositório é público e qualquer usuário logado baixa
  artifacts. Com minify ligado, o mapping vai ao Sentry (token + plugin) ou é descartado com aviso
  de que os stack traces daquele build ficam sem desofuscação; só o checksum dele vai ao resumo.
- **Cache:** `setup-gradle` com `cache-read-only: true` e `actions/cache/restore` só para o AAR do
  sherpa: o build de release não grava no cache do Gradle/Actions, que runs de PR restauram (o
  `BuildConfig` com o DSN poderia ir para o build cache).
- **Comandos via mise:** `mise run release` e `mise run release-inspect` chamam
  `.github/scripts/release-build.sh`, que o workflow e o dev usam do mesmo jeito.

## Alternativas e consequências

- **Keystore obrigatório:** mais seguro para a Play, mas sem keystore ainda o job não geraria nada
  instalável. O fallback para a chave de debug é explícito (aviso, nome do artefato termina em
  `-debug`, `signing=release` para exigir). Cada runner gera uma chave de debug nova: o APK de um
  run não atualiza a instalação de outro run nem a de um build debug local (desinstale antes).
- **Assinar o AAB fora do CI** (manualmente, com o keystore só na máquina): evitaria guardar o
  keystore no GitHub, mas não automatiza a issue #29. Com Play App Signing, o keystore do CI é só a
  *upload key*, que o Google permite redefinir se vazar.
- **Secrets no nível do repositório (sem environment):** mais simples, mas qualquer workflow de
  qualquer branch com escrita os receberia. O environment limita os secrets ao job aprovado a
  partir da `main`. A aprovação não protege contra quem tem o token do dono (a API aprova
  deployments): sessões de agente não devem aprovar o `release`.
- **Mapping como artifact separado:** artifacts não têm acesso mais restrito que o próprio
  repositório; guardar o mapping fora do Sentry (ex.: release privada ou bucket) fica para quando
  houver necessidade.
- **Artefatos em repositório público:** o APK leva o DSN do Sentry (como qualquer APK
  distribuído). Não publique ali um build que não possa ser público.
- **Fora do escopo, para a [issue #29](https://github.com/tiheat/lume-android-assistant/issues/29):**
  envio à Play (faixas, Play App Signing), checagem automática de `versionCode` contra a Play e
  símbolos nativos (`ndk.debugSymbolLevel` para os `.so` do sherpa/ORT, no AAB e no Sentry).
- **Detecção pelo nome dos tasks:** depende dos nomes do AGP (`minifyReleaseWithR8`) e do plugin do
  Sentry (`uploadSentryProguardMappingsRelease`/`generateSentryProguardUuidRelease`, conferidos no
  jar 6.30.0); a detecção do plugin precisa ser confirmada quando o Sentry estiver na `main`
  (`verificar`).

## Validação

- Local (macOS, este PR): `actionlint` 1.7.12 com `shellcheck` 0.12.0 sem achados;
  `mise run release-inspect` retorna `minify=false`/`sentry_plugin=false` e `minify=true` com o
  minify ligado temporariamente; `RELEASE_ARTIFACT=both RELEASE_DEBUG_SIGNING=true
  RELEASE_VERSION_CODE=7 RELEASE_VERSION_NAME=0.1.1-ci mise run release` gerou APK (assinado com
  `CN=Android Debug`, `versionCode='7' versionName='0.1.1-ci'`) e AAB (`jarsigner -verify` ok);
  com um keystore PKCS12 de teste em `ANDROID_KEYSTORE_PATH`, o APK saiu assinado pelo certificado
  de teste; alias errado é detectado pelo `keytool`, senha vazia e `versionCode` inválido falham no
  Gradle com mensagem clara; `mise run check` verde.
- Revisão do PR #34 (sem P0/P1): environment, mapping fora do artifact, `KEY_PASSWORD`, actions por
  SHA e `version_code` obrigatório com keystore corrigidos. Os passos "Prepara o keystore" e
  "Confere artefatos" foram executados localmente, extraídos do YAML: `KEY_PASSWORD` errado em
  PKCS12 e base64 inválido falham com a mensagem certa; o artifact sai só com APK, AAB e
  `SHA256SUMS`. `actionlint` + `shellcheck` sem achados.
- **Pendente (`verificar`):** primeiro run no GitHub depois do merge (o `workflow_dispatch` só
  aparece com o arquivo na branch padrão), run com keystore real, run com Sentry integrado e minify
  ligado (upload do mapping), instalação do APK release no A32.

## Integração com outras frentes

- **Numeração:** 0017 = testes e2e ([PR #33](https://github.com/tiheat/lume-android-assistant/pull/33)),
  0018 = Sentry, 0019 = este build de release, 0020 = política de retry.
- **Uma só flag de assinatura debug:** o PR #33 (merge `5410817`) assinava o release-smoke com
  `-PreleaseSmoke=true`; no rebase deste PR, conforme combinado com a frente e2e, o `if` do
  `releaseSmoke` saiu do `build.gradle.kts` e `.github/scripts/release-smoke.sh`, o
  [ADR 0017](0017-testes-e2e-ci.md) e o [roteiro e2e](../e2e-roteiro-device.md) passaram a usar
  `-PreleaseDebugSigning=true`. A flag vence o keystore (`ANDROID_KEYSTORE_PATH`), para o smoke
  continuar instalando por cima do debug mesmo com keystore no ambiente.
- **Rebase sobre o #33:** só `docs/decisions/README.md` conflitou (linha da tabela e item de "Em
  andamento"); os dois lados foram mantidos. `mise.toml` mesclou sem conflito.

## Links

- [ADR 0002 — Segredos](0002-segredos-identidade.md)
- [ADR 0011 — CI e fluxo de PR](0011-ci-e-fluxo-pr.md)
- [ADR 0014 — HTTPS em release](0014-https-rede.md)
- [Issue #29 — Publicação na Play Store](https://github.com/tiheat/lume-android-assistant/issues/29)
