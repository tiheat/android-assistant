# ADR 0021 — Rebrand para Lume (nome, applicationId, ícone e splash)

- **Status:** em andamento (implementado na branch `chore/rebrand-lume`; renames do GitHub e do
  projeto no Sentry feitos; reinstalação no A32 `verificar`)
- **Registrado em:** 23/12/2026
- **Evidências:** [app/build.gradle.kts](../../app/build.gradle.kts),
  [strings.xml](../../app/src/main/res/values/strings.xml),
  [themes.xml](../../app/src/main/res/values/themes.xml),
  [ic_launcher_foreground.xml](../../app/src/main/res/drawable/ic_launcher_foreground.xml),
  [ic_launcher.xml](../../app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml),
  [VoiceSystemPrompt.kt](../../app/src/main/java/com/tiago/androidassistant/llm/VoiceSystemPrompt.kt),
  [VoiceSystemPromptTest.kt](../../app/src/test/java/com/tiago/androidassistant/llm/VoiceSystemPromptTest.kt),
  [MainActivity.kt](../../app/src/main/java/com/tiago/androidassistant/MainActivity.kt),
  [ícone e splash no design](../design/README.md#ícone-e-splash-do-lume),
  prints em [`docs/design/lume-v2/previews/rebrand-lume/`](../design/lume-v2/previews/rebrand-lume/),
  [issue #29](https://github.com/tiheat/lume-android-assistant/issues/29) (publicação na Play Store)

## Contexto

O app se chamava "Assistente" (projeto "Android Assistant"), mas a direção visual já é o Lume
([ADR 0009](0009-design-lume-v2.md)): a carinha, a cor única, o painel. Antes de publicar na Play
Store ([issue #29](https://github.com/tiheat/lume-android-assistant/issues/29)) é a hora de alinhar
nome, identificador e ícone, porque o `applicationId` é **imutável depois de publicado**.

## Decisão

1. **Nomes.**
   - App instalado: **Lume**. Vale para o rótulo do launcher, `voice_service_label` (lista de
     assistentes digitais), título da notificação do serviço, "Lume ouvindo", canais de
     notificação, textos de Configurações que citavam "Assistente" como nome do app
     (`settings_samsung_steps`, `settings_assistant_role_off`, `settings_preview_title`) e
     `rootProject.name`.
   - Projeto: **Lume - Android Assistant**. Repositório GitHub `tiheat/lume-android-assistant`;
     Sentry: org `tiheat`, slug `lume-android-assistant`, nome "Lume - Android Assistant" (já
     renomeados).
   - A wake word **"Hey Jarvis" não muda** ([ADR 0004](0004-wake-word.md)).
   - **Identidade no prompt:** o `VoiceSystemPrompt.BASE` abre com "Você se chama Lume e é o
     assistente de voz pessoal deste celular" e manda se apresentar como Lume quando perguntarem o
     nome; o prompt do usuário segue acrescentado ao final, sem remover a identidade.
2. **`applicationId` = `com.tiago.lume` (opção B).** O `namespace` e o package Kotlin continuam
   `com.tiago.androidassistant`: nenhum `.kt` ou diretório foi movido.
   - **A (manter `com.tiago.androidassistant`)** — rejeitada: o id ficaria para sempre com o nome
     antigo; trocar depois da publicação é impossível.
   - **C (mover também o package Kotlin para `com.tiago.lume`)** — rejeitada: ganho só estético
     (o package não aparece para o usuário nem na Play), com diff enorme (todos os arquivos,
     testes, docs e links) e risco de conflito com PRs abertos.
   - **B (só o `applicationId`)** — escolhida: o que é visível/imutável muda, o código fica
     intacto. App ainda **não publicado**, então não há custo de migração na Play.
   - Dependências do id atualizadas: scripts `.github/scripts/*.sh` (`PKG`/`E2E_PKG`, `am start`
     com o nome completo da classe porque o `.X` relativo passaria a resolver no id novo),
     `run-as`/`am instrument` no `mise.toml`, comandos adb dos docs e o `release` do Sentry
     (`com.tiago.lume@<versionName>+<versionCode>`, vem de `BuildConfig.APPLICATION_ID`).
   - Seguem no package Kotlin: `RUNNER_CLASS`/`ANNOTATION_PKG`, `voice_interaction_service.xml`
     (nomes de classe completos), `taskAffinity`, actions e extras de Intent.
3. **Custo para o aparelho:** o app novo é outro pacote. Instala ao lado do antigo, **sem migrar
   dados** (`allowBackup=false`): permissões, configuração, API key (Keystore), modelos de voz
   (~110 MB, baixam de novo) e assistente padrão precisam ser refeitos. O app antigo
   (`com.tiago.androidassistant`) é desinstalado à mão.
4. **Ícone: conceito A, a carinha do Lume, no tema Creme** (superado em parte pelo
   [ADR 0023](0023-icone-por-tema.md): o ícone do launcher agora acompanha o tema do app). Adaptativo (`background` Creme com
   brilhos pêssego/sálvia, `foreground` com a carinha, `monochrome` para ícone temático do
   Android 13+), ícone de notificação com a carinha vazada (branco com alpha) e arte da Play
   Store 512 px em `docs/design/brand/lume-playstore-512.png` (fora do APK). A cor
   `ic_launcher_background` saiu (sem uso).
5. **Splash:** `androidx.core:core-splashscreen` 1.2.0, tema `Theme.Lume.Splash` só na
   `MainActivity` (`installSplashScreen()` antes do `super.onCreate`), fundo Creme `#FBF3EA`
   (claro) / `#1B1411` (escuro), carinha estática (variante clara e escura) e
   `postSplashScreenTheme` = `Theme.Lume`. A `AssistActivity` (`Theme.Lume.Assist`, painel
   translúcido) **não** tem splash. Temas renomeados: `Theme.AndroidAssistant` → `Theme.Lume`.
6. **Outros:** wake locks `Lume:listening`/`Lume:wakeScreen`; `core/AndroidAssistantPorts.kt` →
   `core/LumePorts.kt` (mesmo package); Sentry `projectName` = `lume-android-assistant`; guard do
   `release.yml` e do [ADR 0019](0019-build-de-release.md) = `tiheat/lume-android-assistant`.

## O que não muda

- Alias do Keystore `android_assistant_settings_key` (trocar perderia a API key já salva).
- Package/namespace Kotlin `com.tiago.androidassistant` e o package do Design System.
- Wake word "Hey Jarvis".
- Links históricos de PR/issue/commit nos ADRs anteriores (o GitHub redireciona), o release
  histórico citado no [ADR 0018](0018-sentry.md) e o LICENSE.

## Consequências

- Reinstalação com perda de dados no A32 (item 3).
- Releases do Sentry antigos (`com.tiago.androidassistant@...`) ficam como histórico; os novos
  usam `com.tiago.lume@...`. O DSN **não muda** com o rename do projeto (usa o ID do projeto).
- Clones antigos precisam atualizar o `origin` (o redirect do GitHub cobre o intervalo).

## Renames externos e ações manuais

Já feitos pelo usuário em 23/12/2026, antes do merge:

- **GitHub:** repositório renomeado para `tiheat/lume-android-assistant`. Evidência: o `origin`
  local já aponta para `https://github.com/tiheat/lume-android-assistant.git` e o redirect do nome
  antigo funciona (por isso os links históricos dos ADRs anteriores seguem válidos). O guard do
  `release.yml` e do [ADR 0019](0019-build-de-release.md) já usa o nome novo.
- **Sentry:** slug `lume-android-assistant` e nome "Lume - Android Assistant". Evidência:
  `sentry project view tiheat/lume-android-assistant` mostra os dois. O DSN e os secrets não
  mudam (o DSN usa o ID do projeto, não o slug).
- **Links:** os links para PRs e issues nos ADRs e docs passaram a usar
  `github.com/tiheat/lume-android-assistant` (mesmos recursos; o nome antigo redireciona).

Pendentes (`verificar`):

1. **A32:** reinstalar como `com.tiago.lume`, refazer permissões, configuração e assistente padrão
   e desinstalar `com.tiago.androidassistant`. As validações de UI do PR rodaram no emulador (o
   A32 estava com a tela bloqueada por PIN, o que impede os testes de UI e os prints).
