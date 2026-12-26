# ADR 0019 — Build de release, versionamento e publicação na Play

- **Status:** em andamento (workflow, assinatura opcional e environment `release` do
  [PR #34](https://github.com/tiheat/lume-android-assistant/pull/34); versionamento por
  `version.properties`, release por tag, upload ao internal e promoção manual neste PR; primeiro run
  no GitHub, upload key, service account e primeiro AAB manual pendentes; R8 ligado no
  [ADR 0025](0025-r8-minify-release.md); tabela de símbolos nativos no AAB pelo [ADR 0028](0028-agp-9-r8-otimizado.md), upload ao Sentry pendente)
- **Registrado em:** 23/12/2026 (atualizado em 24/12/2026, incl. quantum-ready hybrid signing)
- **Evidências:** [.github/workflows/release.yml](../../.github/workflows/release.yml),
  [.github/workflows/promote.yml](../../.github/workflows/promote.yml),
  [.github/scripts/github-release.sh](../../.github/scripts/github-release.sh),
  [.github/scripts/release-build.sh](../../.github/scripts/release-build.sh),
  [.github/scripts/release-version.sh](../../.github/scripts/release-version.sh),
  [.github/scripts/play-publish.py](../../.github/scripts/play-publish.py),
  [version.properties](../../version.properties),
  [app/build.gradle.kts](../../app/build.gradle.kts) (versão derivada e `signingConfigs`),
  [mise.toml](../../mise.toml) (`release`, `release-inspect`, `release-version-test`),
  [README — Build de release e publicação](../../README.md#build-de-release-e-publicação-na-play),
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

### Versionamento e fluxo de publicação (24/12/2026)

Aprovado pelo usuário; o restante desta seção ("Build manual…") descreve o job de build que o fluxo reutiliza.

- **`version.properties` é a fonte de verdade do `versionName`** (`X.Y.Z`, série pré-1.0 iniciando em
  `0.1.0`). O `versionCode` é derivado: `major*10000 + minor*100 + patch` (`0.1.0` → 100;
  limites major ≤ 210, minor/patch ≤ 99, que cabem no teto de 2,1 bi da Play). O `build.gradle.kts` e
  o `release-version.sh` implementam a mesma fórmula (testados em `mise run release-version-test`);
  `-PversionName`/`-PversionCode` continuam existindo só para builds ad-hoc.
- **Tag `vX.Y.Z` na `main` dispara o release** (`push` de tag + `workflow_dispatch` com `ref` = tag).
  O job `plan`, sem secrets, exige: tag no formato exato; commit da tag ancestral de `origin/main`;
  `versionName` da tag = `version.properties` no commit tagueado; `versionCode` maior que o de toda
  outra tag `vX.Y.Z` existente (monotonia local). Em tag, `version_name`/`version_code` por input são
  recusados, e num push de tag `artifact=both` e `signing=release` são fixos (sem a upload key o run
  falha com mensagem). O `release` confere ainda `versionName`/`versionCode` do APK com `aapt2`.
- **Envio inicial ao internal testing** pelo último passo do job (`play-publish.py upload`), depois
  do artifact (o AAB assinado sobrevive a uma recusa da Play). Antes de enviar, o script abre um
  *edit*, lê todos os `versionCode` das faixas e dos bundles e exige que o novo seja maior; só então
  sobe o AAB, confere o `versionCode` do bundle, atribui à faixa `internal` e faz commit. Com
  `dry_run`, faz as mesmas conferências e **descarta o edit**. Builds ad-hoc (ref que não é tag)
  nunca vão à Play.
- **Toda tag envia ao internal, sempre (25/12/2026):** o input `play_upload` (`auto`/`yes`/`no`) foi
  **removido**. Em tag (push ou `workflow_dispatch` com `ref` = `vX.Y.Z`) o `plan` fixa
  `play_upload=yes`: não há como pular nem "avisar e seguir". Sem o secret `PLAY_SERVICE_ACCOUNT_JSON`
  o job `release` **falha antes do build** (também em `dry_run`, que valida a credencial); tag com
  `artifact=apk` ou `signing=debug` falha no `plan`, porque não haveria o que enviar (a Play recusa a
  chave de debug). Antes do build, o passo "Valida a credencial da Play antes do build" roda
  `play-publish.py check --version-code N`: obtém o token, abre e descarta um *edit* (prova que a
  service account enxerga o app) e exige o `versionCode` inédito; sem AAB, sem enviar nada. Se a Play
  recusar o upload final, o AAB assinado segue no artifact para envio manual no Console e o re-run
  (após corrigir) conclui o envio e cria a GitHub Release. A criação da tag continua **manual** na
  `main` (nenhum workflow cria tag ao mudar `version.properties`) e a promoção para
  closed/produção continua em `promote.yml`; o app segue privado (internal/closed).
- **Validar a credencial sem subir versão:** `gh workflow run release.yml --ref main -f ref=v0.1.2
  -f dry_run=true` (precisa da aprovação do environment `release`). Compila, roda o `check` e valida o
  AAB com `upload --dry-run`; nada é enviado, publicado ou criado. Como a `v0.1.2` já está na Play, o
  run acusa "versionCode 102 não é maior que o maior já conhecido (102)": a linha anterior
  `credencial e acesso ao app ok` no log do passo já prova que o JWT/OAuth e a permissão no app
  funcionam. O envio automático pelo CI nunca rodou (a v0.1.2 foi enviada à mão): o primeiro envio
  real será o da próxima tag (`verificar`).
- **GitHub Release por tag, sem assets (24/12/2026):** job `github-release` (`needs: [plan,
  release]`), só em modo tag, nunca em ad-hoc nem `dry_run`, e só quando o job `release` terminou com
  sucesso (build assinado e, havendo envio, upload ao internal). **Se a Play recusar, não sai
  release:** a GitHub Release sinaliza versão publicada e a tag ficaria apontando para algo que não
  chegou aos testadores; o AAB assinado continua no artifact e o re-run depois de corrigir a Play
  cria a release (decisão do lead: mais coerente que publicar release de versão não enviada).
  O job faz checkout de `github.workflow_sha` (commit do workflow em execução), não do commit da
  tag: num dispatch de tag anterior ao script, o commit da tag não tem `github-release.sh` (o v0.1.0
  falhou assim, exit 127; a release foi criada à mão); em push de tag `workflow_sha` é o próprio commit
  da tag. O SHA da tag segue como argumento (notas); `test_workflow_checkout.py` guarda isso.
  `.github/scripts/github-release.sh` usa `gh` com `GH_TOKEN=github.token`: `gh release create
  --verify-tag --generate-notes` com notas curtas (versionName, versionCode, commit, link do run) e,
  se a release já existe, só garante o título (`gh release edit --title`), preservando notas e
  assets, sem duplicar. **Nunca anexa arquivos**: nenhum APK/AAB/mapping/checksum (o artifact do
  Actions, 14 dias, continua sendo o único lugar do binário; repositório público). **Permissão:**
  `contents: write` só nesse job (sem secrets, sem environment); o workflow e o job `release`
  seguem `contents: read`. Testes em `test-github-release.sh` com um `gh` falso (criação,
  re-run idempotente, nenhum arquivo passado ao `gh`, tag/versão inválidas).
- **Promoção é um fluxo separado** (`promote.yml`, `workflow_dispatch`, nunca automático): `plan` sem
  secrets valida tag na `main`, versão e a **confirmação digitada** (`promover <tag> para <faixa>`);
  o job `promote` usa o environment **`release-prod`** (aprovação do `tiheat`, só `main`), não compila
  nada e promove o mesmo `versionCode` já presente na faixa de origem (padrão `internal`) para
  `alpha`/closed ou `production`. Produção exige `user_fraction` (rollout gradual; 1 = 100%).
- **Aprovador único:** `tiheat`, nos dois environments. O environment `release` ganha a política de
  deployment para **tags `v*`** (push de tag usa `refs/tags/...`, que a política "só `main`" recusaria);
  a defesa contra tag fora da `main` é o `plan`, que roda antes do job com secrets. A criação do
  `release-prod` e da política de tags é manual (comandos no README).
- **App privado** (internal/closed) por enquanto; produção só depois do R8 (ver pendências).

### Play App Signing x upload key

Fontes: [Play Console Help — Use Play App Signing](https://support.google.com/googleplay/android-developer/answer/9842756)
e [Google Security Blog, 25/03/2026 — "Security for the Quantum Era"](https://blog.google/security/security-for-the-quantum-era-implementing-post-quantum-cryptography-in-android/)
(URL conferida em 24/12/2026).

- **Upload key (nossa):** o keystore de `ANDROID_KEYSTORE_BASE64` (PKCS12, RSA 4096; a Play pede RSA
  ≥ 2048 bits em Java keystore) só prova à Play que o AAB vem de nós. É **separada** das chaves de
  assinatura do app e continua clássica: não há upload key pós-quântica nos docs atuais.
  **Não há cadastro prévio de upload key:** num app novo em que a Play gera as chaves de assinatura
  (hoje quantum-ready hybrid), a página *Assinatura de apps* não tem campo para o certificado de
  upload, e **a chave que assina a primeira release vira a upload key**
  ([developer.android.com — Configure a new app](https://developer.android.com/studio/publish/app-signing#configure-new-app)).
  Logo, o primeiro AAB assinado com o nosso keystore, enviado à mão, define a upload key. O
  certificado público (`lume-upload-certificate.pem`, guardado fora do repositório) só é usado depois,
  para **pedir reset da upload key** (seção *Upload key certificate* → *Request upload key reset*, que
  só aparece com a upload key já existente) ou num fluxo de app existente com upload key separada;
  o keystore nunca é enviado. Se a upload key vazar, o Google permite redefini-la, e as chaves do app
  não mudam.
- **Estado observado no Console (24/12/2026, print do usuário, `com.tiago.lume`):** *Chave de
  assinatura do app* **"Em uso"** com o selo **"Pronta para criptografia pós-quântica (Beta)"**, seções
  *Chave clássica* e *Chave de criptografia pós-quântica*, botões *Mudar chave* e *Baixar
  certificados*, *Chaves de assinatura do app anteriores* com primeiro uso em 24/12/2026 11:34, 0% de
  base instalada e **nenhuma seção de upload key**. Nenhuma chave foi enviada pelo usuário: a Play
  gerou todas as chaves de assinatura do app.
- **Chaves de assinatura do app (do Google):** com Play App Signing, o Google gera e guarda as chaves
  e reassina o que chega aos usuários. Apps novos entram automaticamente no **quantum-ready hybrid
  signing** (beta), com **três** chaves/certificados, e não uma única chave clássica:

  | Certificado | Chave | Usada por |
  | --- | --- | --- |
  | `deployment_cert.der` | RSA 4096 clássica | blocos de assinatura para aparelhos **Android 16 ou anteriores** |
  | `hybrid_classical_cert.der` | RSA 4096 clássica (nova) | blocos **híbridos** (Android 17+, APK Signature Scheme v3.2) |
  | `hybrid_pqc_cert.der` | **ML-DSA-65** (OID `2.16.840.1.101.3.4.3.18` em *Public Key Algorithm* e *Signature Algorithm*) | blocos **híbridos** (Android 17+) |

  Android 17+ verifica pelo v3.2 (clássica + PQC juntas); Android 16− verifica só a clássica. A
  assinatura **v4** do Play **não é compatível** com o quantum-ready hybrid signing. O blog diz que,
  mais tarde, será possível escolher as próprias chaves clássica/ML-DSA para o upgrade híbrido
  delegado à Play; isso seria chave de assinatura do app, não upload key.
- **Certificados baixados do Console em 24/12/2026:** os três `.der` acima são **certificados
  públicos** dessas chaves de distribuição: não têm chave privada, **não servem para assinar upload**
  e não foram copiados para o repositório. Identidade comum: `C=US, ST=California, L=Mountain View,
  O=Google Inc., OU=Android, CN=Android` (autoassinados), validade 24/12/2026 a 24/12/2056.
- **Terceiros (Firebase, Google Sign-In, App Links/`assetlinks.json`):** com quantum-ready é preciso
  cadastrar os fingerprints dos **três** certificados, não só de um; faltando algum, a verificação
  falha nos aparelhos que usam aquele bloco de assinatura. **Atenção:** o snippet JSON de *Digital
  Asset Links* gerado pelo Console lista **só** o fingerprint do `deployment_cert` (`25:6C:9A:AB…47:32`),
  enquanto a Play Console Help manda cadastrar os três para quantum-ready; o que o `assetlinks.json`
  realmente precisa é `verificar` quando configurarmos App Links (testar com os três e conferir a
  verificação em aparelhos Android 17+ e 16−).

  | Arquivo | SHA-256 |
  | --- | --- |
  | `deployment_cert.der` | `25:6C:9A:AB:8A:F5:9A:14:5D:D5:21:23:89:C1:9C:11:22:13:CD:D1:53:73:35:8D:B5:15:A1:C4:AC:47:47:32` |
  | `hybrid_classical_cert.der` | `41:86:BF:CE:F1:2E:4E:45:E6:DB:49:A1:5C:28:61:D4:4E:38:CC:9F:EF:6A:82:CC:66:67:20:31:0D:55:57:F4` |
  | `hybrid_pqc_cert.der` | `97:F6:20:87:E2:22:C8:66:DD:1E:9D:C6:CC:24:EC:1A:32:6F:25:3A:84:99:1D:79:2E:70:EE:BE:84:FE:B8:31` |

  Fingerprints obtidos com `openssl x509 -inform der -fingerprint -sha256`, conferidos pelo lead; a
  conferência contra a tela *App integrity* do Console segue `verificar` antes de cadastrar em
  terceiros (e se a Play trocar para chave própria ou migrar o app, os fingerprints mudam).

### Build manual (PR #34)

- **Workflow `release.yml` por tag `vX.Y.Z` ou `workflow_dispatch`:** nunca em `pull_request` (nem de
  fork) nem em push de branch; só quem tem escrita no repositório dispara, e o job tem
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
- **Inputs:** `ref` (tag `vX.Y.Z` = modo release; branch/SHA = build ad-hoc, validado por regex),
  `artifact` (`apk`, `aab` ou `both`), `version_name` e `version_code` (só ad-hoc; validados e
  repassados como `-PversionName`/`-PversionCode`; vazios, valem os derivados de
  `version.properties`), `signing` (`auto`, `release`, `debug`) e
  `dry_run` (compila e valida sem enviar mapping ao Sentry, sem publicar artefato e sem enviar à Play).
  Em tag, a Play é consultada antes do build (`check`), no upload e, no `dry_run`, no `upload --dry-run`;
  não há input `play_upload` (veja "Toda tag envia ao internal, sempre").
- **Ad-hoc só na `main` (24/12/2026, revisão do PR #39):** o environment `release` avalia a ref do
  disparo (`main`), não o input `ref`; sem trava, um ad-hoc de branch arbitrária compilaria código não
  revisado com os secrets. O `plan` (sem secrets) recusa, com a mensagem, todo ref cujo commit não
  seja ancestral de `origin/main`. Fica coerente com o fluxo de tag, que já exigia a `main`.
- **Promoção substitui a faixa de destino:** `put_track` troca a lista de releases da faixa. O
  `play-publish.py promote` imprime o que será substituído e recusa trocar release `inProgress`/`halted`
  sem `--replace-rollout` (input `replace_rollout` do `promote.yml`).
- **Python 3.10+:** o `play-publish.py` usa `str | None`; o runner `ubuntu-latest` atende e o script
  falha com mensagem clara em versões antigas. Não fixei Python no `mise.toml` para não instalar mais
  uma ferramenta no CI (`verificar` se o runner mudar de versão).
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
- **Sentry (obrigatório desde 24/12/2026, sem opt-out; o input `require_sentry` foi removido):**
  todo run do `release.yml` (tag, ad-hoc e `dry_run`) falha logo no job, antes do checkout e do
  build, se faltar `SENTRY_DSN`; o build ainda recebe `RELEASE_REQUIRE_SENTRY=true`, que o
  `release-build.sh` confere. Local/`release-smoke` seguem sem DSN. Antes do build, `mise run release-inspect` vê se existem os tasks
  `minifyReleaseWithR8` (minify ligado) e do plugin do Sentry; `SENTRY_AUTH_TOKEN` só chega ao
  Gradle com minify ligado, plugin aplicado, token presente e sem `dry_run`. Com minify ligado e
  sem token/plugin, o run falha. `test_release_sentry.py` (em `release-version-test`) trava esse desenho. Desde o
  [ADR 0025](0025-r8-minify-release.md) o minify está ligado (`release-inspect`: `minify=true`,
  `sentry_plugin=true`): todo run precisa do token.
- **Artefato:** só APK e/ou AAB e `SHA256SUMS`; o job confere a assinatura (`apksigner verify`, com DN/SHA-256 filtrados por `release-cert-info.sh`, que aceita o formato antigo e o das build-tools 37;
  `jarsigner -verify`) e publica como artifact `release-<formato>-<versão>-<sha>-<assinatura>` com
  **14 dias** de retenção. Resumo no job summary (assinatura, DSN presente/ausente, minify,
  mapping enviado, SHA-256).
- **Artifact publicado mesmo se algo falhar depois:** o preparo (`release-artifacts.sh prepare`:
  copia APK/AAB, calcula `SHA256SUMS`, nunca falha por arquivo ausente) e a publicação vêm logo após
  o build, com `!cancelled()` (sem o `success()` implícito) e só se o build deu certo e há arquivos;
  a conferência (`release-artifacts.sh verify`: formatos pedidos, assinatura, versionName/versionCode,
  mapping) roda depois e falha o run, e o envio à Play só roda se ela passou. Assim, no v0.1.1 (bug do
  apksigner antes da cópia) o run ficaria vermelho, mas com o artifact baixável para envio manual ao
  Play Console. Build que falha não publica (não há binário confiável); `dry_run` nunca publica; o
  mapping continua fora do artifact. Travado por `test-release-artifacts.sh` e `test_workflow_artifact.py`.
- **Scripts do release vêm do commit do workflow; o build, do commit da tag:** o job `release` faz
  checkout da tag (`needs.plan.outputs.sha`, usado pelo Gradle/`mise run release`) e um segundo
  checkout de `github.workflow_sha` em `workflow-tools/` (sparse, só `.github/scripts`), de onde saem
  `release-artifacts.sh` (e, pelo `dirname`, `release-cert-info.sh`) e `play-publish.py`. Motivo: o
  re-dispatch do v0.1.1 (tag `5f09452`, anterior aos PRs #49/#51) falhou com exit 127 em "Prepara o
  artefato" e "Confere artefatos e assinatura", pois o commit da tag não tinha os scripts. Tags novas
  já os contêm, mas re-dispatch de tag antiga não pode depender disso. Travado por
  `test_workflow_artifact.py`.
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
- **Pendências antes da produção:** o **R8** foi ligado com regras de keep para sherpa-onnx/ONNX
  Runtime/JNI e o plugin do Sentry envia o mapping ([ADR 0025](0025-r8-minify-release.md); os
  builds de internal até o 0.1.3 saíram sem ofuscação; o R8 entra no 0.1.4). Falta conferir o
  upload do mapping no primeiro run e enviar **símbolos nativos** ao Sentry. No AAB, o release passou a
  levar a tabela de símbolos (`ndk.debugSymbolLevel = SYMBOL_TABLE`, [ADR 0028](0028-agp-9-r8-otimizado.md)),
  mas só o `libonnxruntime4j_jni.so` contribui: os `.so` do sherpa/ORT/Sentry já vêm stripped. O `promote.yml` não bloqueia `production` por isso
  (revisar na [issue #29](https://github.com/tiheat/lume-android-assistant/issues/29)).
- **Mudanças de plataforma Play fora do escopo:** closed track com testadores, declarações
  (Data safety, política de privacidade) e release notes por idioma são manuais no Console.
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

- **Deste PR (24/12/2026):** `actionlint` + `shellcheck` sem achados nos workflows e scripts novos;
  `mise run release-version-test` (19 casos de versão/tag + 11 do `play-publish.py` com a API
  simulada: credencial ausente/inválida, `versionCode` não crescente, dry-run descarta o edit,
  upload, promoção closed/produção gradual, JWT RS256 verificado com `openssl`);
  o passo `plan` do `release.yml` foi extraído do YAML e executado num repositório descartável (push de
  tag válida, tag ≠ `version.properties`, tag fora da `main`, tag menor que outra existente, build
  `version_name` em tag recusado); `test_workflow_play.py` (25/12/2026) executa o `plan` para
  push de tag, dispatch com `ref` = tag e `dry_run` (sempre `play_upload=yes`), tag com `apk`/`debug`
  (falha) e ad-hoc (sempre `no`), e confere no YAML a ausência do input, a falha sem secret e a
  validação da credencial antes do build; `check` coberto em `test_play_publish.py`;
  `RELEASE_ARTIFACT=both RELEASE_DEBUG_SIGNING=true mise run release` gerou APK/AAB com
  `versionCode='100' versionName='0.1.0'`, e `RELEASE_VERSION_NAME=0.1.1-ci` gerou `versionCode='101'`.
- **Não testado (depende do GitHub/Play, `verificar`):** o job `github-release` e a permissão `contents: write` reais (só o script, com `gh` falso), push de tag real, política de deployment de
  tags no environment, aprovação, upload e promoção reais pela Play Developer API (o cliente HTTP só
  foi exercitado com respostas simuladas), `promote.yml` e o `release-prod`.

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
- [ADR 0018 — Sentry](0018-sentry.md) (mapping do R8 e `release` = `applicationId@versionName+versionCode`)
- [Issue #29 — Publicação na Play Store](https://github.com/tiheat/lume-android-assistant/issues/29)
