# ADR 0019 — Build de release manual no GitHub Actions

- **Status:** em andamento (workflow e assinatura opcional implementados neste PR; primeiro run no
  GitHub, keystore de produção e Sentry pendentes)
- **Registrado em:** 23/12/2026
- **Evidências:** [.github/workflows/release.yml](../../.github/workflows/release.yml),
  [.github/scripts/release-build.sh](../../.github/scripts/release-build.sh),
  [app/build.gradle.kts](../../app/build.gradle.kts) (versão por propriedade e `signingConfigs`),
  [mise.toml](../../mise.toml) (`release`, `release-inspect`),
  [README — Build de release](../../README.md#build-de-release-manual),
  [issue #29 — publicação na Play Store](https://github.com/tiheat/android-assistant/issues/29)

## Contexto

Até aqui o CI só gerava o APK debug ([ADR 0011](0011-ci-e-fluxo-pr.md)). O `release` não tinha
`signingConfig` (o `assembleRelease` saía sem assinatura e não instalava), o minify estava
desligado (`isMinifyEnabled = false`) e `versionCode`/`versionName` eram fixos (`1`/`0.1.0`). A
publicação na Play ([issue #29](https://github.com/tiheat/android-assistant/issues/29)) precisa de
AAB assinado com versionamento, e a integração do Sentry (outra frente, ainda fora da `main`) lê
`SENTRY_DSN` do ambiente/`local.properties` e envia o mapping do R8 com `SENTRY_AUTH_TOKEN` pelo
plugin Gradle. Não existe keystore de produção nem conta na Play ainda.

## Decisão

- **Workflow `release.yml` só por `workflow_dispatch`:** nunca em `pull_request` (nem de fork) nem
  em push; só quem tem escrita no repositório dispara, e o job tem
  `if: github.repository == 'tiheat/android-assistant'` para não rodar em forks.
  `permissions: contents: read`, checkout com `persist-credentials: false`.
- **Inputs:** `ref` (branch/tag/SHA, validado por regex), `artifact` (`apk`, `aab` ou `both`),
  `version_name` e `version_code` (validados; repassados como `-PversionName`/`-PversionCode`,
  que o Gradle também valida), `signing` (`auto`, `release`, `debug`), `require_sentry` e
  `dry_run` (compila e valida sem enviar mapping ao Sentry e sem publicar artefato).
- **Secrets, todos opcionais, só em GitHub Actions secrets** (nunca no git, nem em PR de fork, que
  não recebe secrets): `ANDROID_KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`,
  `KEY_PASSWORD`, `SENTRY_DSN`, `SENTRY_AUTH_TOKEN`. Cada passo recebe por `env` só o que usa; os
  scripts testam presença (`secrets.X != ''`) e nunca imprimem valores.
- **Assinatura:** com os quatro secrets do keystore, o job decodifica o keystore em
  `$RUNNER_TEMP` (`umask 077`), confere senha e alias com `keytool` (erro claro se falhar), passa
  `ANDROID_KEYSTORE_PATH` + senhas ao Gradle e apaga o arquivo no fim. Sem eles, `signing=auto`
  cai na **chave de debug gerada no runner** (`-PreleaseDebugSigning=true`) com aviso no run;
  `signing=release` falha se faltar algum secret; keystore incompleto (1–3 dos 4) sempre falha.
  Localmente, sem variável nem propriedade, o `assembleRelease` continua sem assinatura.
- **Sentry:** `SENTRY_DSN` vai ao build quando existe (vazio = app sem Sentry; `require_sentry`
  falha se faltar). Antes do build, `mise run release-inspect` vê se existem os tasks
  `minifyReleaseWithR8` (minify ligado) e do plugin do Sentry; `SENTRY_AUTH_TOKEN` só chega ao
  Gradle com minify ligado, plugin aplicado, token presente e sem `dry_run`. Com minify ligado e
  sem token/plugin, o run avisa (ou falha com `require_sentry`). Hoje o minify está desligado e o
  plugin não está na `main`: o token nunca é usado.
- **Artefato:** APK e/ou AAB, `mapping.txt` quando houver minify e `SHA256SUMS`; o job confere a
  assinatura (`apksigner verify`, `jarsigner -verify`) e publica como artifact
  `release-<formato>-<sha>-<assinatura>` com **14 dias** de retenção. Resumo no job summary
  (assinatura, DSN presente/ausente, minify, mapping enviado, SHA-256).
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
- **Environment `release` com aprovação:** daria escopo e revisão aos secrets; não adotado agora
  para manter o mínimo (repositório de uma pessoa), fica como melhoria para quando houver keystore.
- **Artefatos em repositório público:** qualquer usuário logado no GitHub com leitura pode baixar o
  artifact; o APK leva o DSN do Sentry (como qualquer APK distribuído) e o mapping do R8, se houver.
  Não publique ali um build que não possa ser público.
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
- **Pendente (`verificar`):** primeiro run no GitHub depois do merge (o `workflow_dispatch` só
  aparece com o arquivo na branch padrão), run com keystore real, run com Sentry integrado e minify
  ligado (upload do mapping), instalação do APK release no A32.

## Links

- [ADR 0002 — Segredos](0002-segredos-identidade.md)
- [ADR 0011 — CI e fluxo de PR](0011-ci-e-fluxo-pr.md)
- [ADR 0014 — HTTPS em release](0014-https-rede.md)
- [Issue #29 — Publicação na Play Store](https://github.com/tiheat/android-assistant/issues/29)
