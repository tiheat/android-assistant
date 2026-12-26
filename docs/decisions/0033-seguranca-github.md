# ADR 0033 — Segurança no GitHub: dependências e code scanning

- **Status:** em andamento (toggles do repositório ligados em 26/12/2026; workflows neste PR; primeira execução do
  grafo, da dependency review e do CodeQL de `java-kotlin` `verificar`)
- **Registrado em:** 26/12/2026
- **Evidências:** [.github/dependabot.yml](../../.github/dependabot.yml),
  [.github/workflows/dependencies.yml](../../.github/workflows/dependencies.yml),
  [.github/workflows/codeql.yml](../../.github/workflows/codeql.yml)

## Contexto

O repositório é público, então os recursos de segurança do GitHub são gratuitos. Antes desta
mudança só o secret scanning e a push protection estavam ligados. Dependabot alerts e security
updates estavam desligados e o dependency graph não continha o Gradle. O GitHub não lê
`build.gradle.kts` nem `libs.versions.toml` sozinho: o Gradle só entra no grafo por envio
(dependency submission). Das dependências do projeto, ele só via os `uses:` dos workflows.

## Decisão

1. **Configurações do repositório (feitas pela API, sem PR):** Dependabot alerts, Dependabot
   security updates e private vulnerability reporting ligados. Os padrões genéricos e o validity
   check do secret scanning **não ligaram** pela API nesta conta pessoal (provavelmente exigem
   Secret Protection pago); ficam de fora.
2. **Grafo do Gradle por workflow próprio** (`dependencies.yml`, `gradle/actions/dependency-submission`)
   em vez do "Automatic dependency submission" do GitHub: assim ele roda com o JDK e o Gradle do
   `mise.toml` e com o Android SDK do CI, e envia também as dependências transitivas. Roda em push na
   `main` e em PR que não vem de fork.
3. **Dependency review em PR**, no mesmo workflow: falha se o PR adicionar dependência com
   vulnerabilidade `high` ou `critical`.
4. **Version updates do Dependabot** (`dependabot.yml`): Gradle e GitHub Actions, toda semana, com
   grupos para androidx, Kotlin e actions. O `mise.toml` (JDK, Gradle) não é suportado pelo
   Dependabot e segue manual; o Renovate cobriria os três e fica como alternativa se isso incomodar.
5. **CodeQL em setup avançado** (`codeql.yml`): `actions` e `python` sem compilar; `java-kotlin`
   compila o debug pelo `mise run build`, sem build cache nem daemon, para o extrator ver a
   compilação. Roda em PR, em push na `main` e toda semana.
6. **AI Scan:** fica desligado por enquanto. Ele só cobre linguagens que o CodeQL não cobre (aqui,
   os scripts shell de `.github/scripts`) e consome Code Security AI credits na conta pessoal.
   Ligar o de PR depois de definir um budget (`pendente`, decisão do usuário).

7. **Bouncy Castle forçado no classpath de build.** A primeira dependency review achou o
   `bcprov-jdk18on` 1.80.2 (uma critical e duas high: GHSA-9pwp-9qqc-pr26, GHSA-qp49-qgx5-5m26,
   GHSA-cggx-vw4r-j93f, corrigidas no 1.85). Ele vem do AGP 9.5.3, que é a última versão estável,
   e só entra no build, não no APK: no classpath do buildscript (assinatura) e no do Android lint
   (`androidLintTool`). O `buildscript` do `build.gradle.kts` raiz e uma regra de resolução no
   `app/build.gradle.kts` forçam `bcprov`, `bcpkix` e `bcutil` na versão `bouncycastle` do catálogo
   (1.87) até o AGP atualizar. Com isso, `mise run
   check` e `RELEASE_DEBUG_SIGNING=true RELEASE_ARTIFACT=both mise run release` passaram, e o
   `apksigner verify` (v2) e o `jarsigner -verify` do AAB conferiram.
8. **Alerta já existente:** o Dependabot achou o `datasets` (pip, medium) em
   `tools/wakeword/requirements.txt`, ferramenta de treino da wake word, fora do app. Fica para
   um PR próprio (`pendente`).

## Consequências

- Alertas de vulnerabilidade passam a cobrir as dependências do Gradle (diretas e transitivas)
  depois do primeiro envio do grafo na `main`.
- Os PRs ganham três checks novos. Torná-los obrigatórios no ruleset `Main`, junto com o CI e o
  guardrail, fica para depois que os nomes estiverem estáveis (`pendente`).
- Fixar as actions por SHA, zizmor e OpenSSF Scorecard ficam como próximos passos (`pendente`).
