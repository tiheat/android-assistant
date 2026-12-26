# Design System e fluxo de design

Este documento define como o design do app é aplicado, verificado e documentado.

**Direção atual:** [Lume v2](lume-v2/README.md) — especificação aprovada ([design-system.md](lume-v2/design-system.md),
[lume-v2-especificacao.md](lume-v2/lume-v2-especificacao.md)), mapa da implementação, padrão de
Configurações extensíveis e prints.

**Em validação:** [redesign de Configurações em hub + páginas](configuracoes.md) (proposta da
issue #86, com mockups; ainda não implementado).

## Regra principal

**Todo o app usa somente tokens e componentes do Design System.** Fora da camada do Design System não pode haver cores, tipografia, espaçamentos/tamanhos, raios/formas ou movimento hardcoded.

### Camada do Design System

- Pacote: `com.tiago.androidassistant.ui.designsystem`
- Diretório: `app/src/main/java/com/tiago/androidassistant/ui/designsystem/`
- É o único lugar onde tokens crus podem existir: definições de cor (`Color(0x...)`, `Color.*`), dimensões (`.dp`, `.sp`), tipografia (`TextStyle`, `FontFamily`, `FontWeight`, `Typography`), formas (`RoundedCornerShape`, `CircleShape`), movimento (`tween`, `spring`, `Easing`, `durationMillis`) e construção de tema (`MaterialTheme(...)`, `darkColorScheme`/`lightColorScheme`).
- O Design System expõe tokens e componentes para o resto do app. Telas devem consumir esses tokens/componentes; não acessar `MaterialTheme.colorScheme`, `MaterialTheme.typography` ou `MaterialTheme.shapes` diretamente fora da camada.

API dos tokens (implementada no Lume v2):

- cores: `AppTheme.colors.*` (`LumeColors`: superfícies, texto, ações, estados, erro, scrim, glows e `orb`)
- cor do Lume: `AppTheme.colors.orb.lumeA/lumeB`, **uma só por tema/modo**, igual em todas as fases; nunca escolha cor do orbe, do selo de estado ou do progresso por fase/estado (estado = expressão, movimento, texto e selo)
- tipografia: `AppTheme.typography.*` (`LumeTypography`, Nunito)
- espaçamento/tamanhos: `AppTheme.spacing.*` / `AppTheme.sizes.*`
- raios/formas: `AppTheme.shapes.*` (e `AppTheme.radii.*`)
- movimento: `AppTheme.motion.*` (durações) e `AppTheme.animations.*` (specs prontas, já respeitando "remover animações")
- gesto do painel: `AppTheme.gesture.*`; tema ativo: `AppTheme.themeId`, `AppTheme.isDark`

Componentes: `LumeButton`, `LumeTextAction`, `LumeIconButton`, `LumeStatusChip`, `LumeBadge`, `LumeCard`,
`LumeNotice`, `LumeSwitch`/`LumeSwitchRow`, `LumeTextField`, `LumeSegmented`, `LumeThemeCard`,
`LumeMessageBubble`, `LumeInterimBubble` e `LumeActionCard` (conversa do modo agêntico, [ADR 0030](../decisions/0030-transparencia-modo-agentico.md)), `LumeComposer`, `LumeOrb`, `LumeProgressBar`, `LumeTopBar`, `LumeExpandable`,
`LumeSettingsScaffold`/`LumeSettingsSection`/`LumeOptionList`, `LumeAssistSheet`, `LumeAppEnter` e os
ícones `LumeIcons` (ver [lume-v2/README.md](lume-v2/README.md)).

### Baseline

`config/design-system-baseline.txt` está **vazia**: todas as telas legadas (`AssistantScreen`,
`SettingsScreen`, `AssistantRoleSection`, `BatteryOptimization`, `AssistActivity` e o antigo
`ui/theme`, removido) foram migradas para o Design System no Lume v2. Ela continua existindo só
como mecanismo do guardrail; não adicione entradas para código novo.

## Guardrail automatizado

O linter é o teste `DesignSystemGuardrailTest` (`app/src/test/java/com/tiago/androidassistant/designguard/`), executado pelo Gradle.

- `mise run design-check` roda apenas o guardrail.
- `mise run check` roda testes JVM (inclui o guardrail), `assembleDebug` e `lintDebug`; é o comando usado no CI.
- No CI, o workflow `.github/workflows/design-guardrails.yml` roda `mise run design-check` em PRs e pushes.

O que ele verifica fora de `ui/designsystem` (ignorando comentários, strings e imports):

| Regra | Detecta |
| --- | --- |
| `color-literal` | `Color(0x...)`, `Color(...)` |
| `color-static` | `Color.Black`, `Color.White`, `Color.Transparent` etc. |
| `dimension-literal` | `16.dp`, `12.sp`, `Dp(...)`, `TextUnit(...)` |
| `typography` | `TextStyle(...)`, `Typography(...)`, `fontFamily =`, `FontFamily.*`, `FontWeight.*`, `fontSize =`, `letterSpacing =`, `lineHeight =` |
| `shape` | `RoundedCornerShape(...)`, `CutCornerShape(...)`, `CircleShape`, `GenericShape(...)` |
| `motion` | `tween(...)`, `spring(...)`, `keyframes(...)`, `repeatable(...)`, `snap(...)`, `AnimationSpec`, `Easing...`, easings nomeados, `durationMillis =`, `animationSpec =`, `300.milliseconds`/`300.seconds` |
| `material-theme-direct` | `MaterialTheme.colorScheme`, `MaterialTheme.typography`, `MaterialTheme.shapes` |
| `theme-construction` | `MaterialTheme(...)`, `darkColorScheme(...)`, `lightColorScheme(...)`, `dynamicDarkColorScheme(...)`, `dynamicLightColorScheme(...)` |

Para atualizar a baseline depois de uma migração, rode o guardrail: a falha mostra a baseline sugerida com as contagens atuais; copie as linhas atualizadas para `config/design-system-baseline.txt` (nunca adicione contagens para código novo).

## Wake word experimental

A wake word é **"oi, Lume"** (microWakeWord v3, **experimental**, [ADR 0027](../decisions/0027-wake-word-oi-lume-microwakeword.md), issue #90). Na tela principal, no estado de espera da wake word (fase `LISTEN`, sem conversa), o selo de estado "Ouvindo “oi, Lume”" ganha ao lado um **`LumeBadge("Experimental", LumeTone.WARNING)`** (mesmo componente dos selos pequenos de Configurações), na mesma linha e dentro da região viva; o subtítulo pede para falar perto do celular. Regras:

- só em `LISTEN` (`HeroCopy.experimentalWake`); capturando, pensando, falando, erro, sem permissão e preparando ficam sem o selo;
- com conversa, o selo de espera sai (#83) e o "Experimental" sai junto — o aviso fica no estado vazio, onde a pessoa aprende a chamar o Lume;
- painel e notificação só trocam o texto ("Diga “oi, Lume” …"), sem selo novo;
- sai quando um modelo deixar de ser experimental (v5+, issue #91): remover `experimentalWake` e a string `assistant_wake_experimental`.

| Ouvindo — Creme claro | Ouvindo — Maré escuro | Ouvindo com conversa (sem selos) — Creme claro |
| --- | --- | --- |
| ![creme](lume-v2/previews/wake-experimental/listen-creme-light.webp) | ![maré](lume-v2/previews/wake-experimental/listen-mare-dark.webp) | ![conversa](lume-v2/previews/wake-experimental/listen-chat-creme-light.webp) |

Previews: `Principal · ouvindo` (as mesmas do catálogo, `screen=listen` na `DesignPreviewActivity`).

## Estado de tela e rotação

Girar a tela recria a Activity (sem `configChanges`, [ADR 0032](../decisions/0032-estado-na-rotacao.md)). Regras:

- estado de UI que o usuário mexe (texto digitado, aberto/fechado, aba) fica em `rememberSaveable`, inclusive nos componentes do DS (ex.: `LumeExpandable`);
- formulários com rascunho e ações assíncronas (salvar, testar) ficam num ViewModel com o escopo dele, não em `remember`/`rememberCoroutineScope`; ler o que está salvo uma vez só;
- efeitos de "rolar ao fim"/animar na entrada não podem disparar só porque a tela foi recriada;
- `rememberSaveable` que precisa sobreviver à troca retrato ↔ paisagem fica antes de qualquer ramo de layout (a chave é posicional).

**Layout da principal por altura disponível** ([issue #83](https://github.com/tiheat/lume-android-assistant/issues/83)), nunca por tipo de aparelho:

- **Avisos abaixo do Lume** (retrato e paisagem): sem conversa, abaixo do título/subtítulo do orbe grande; com conversa, logo abaixo do cabeçalho compacto.
- **Selo com conversa:** ouvindo a wake word, o cabeçalho compacto não mostra "Ouvindo 'oi, Lume'" (o orbe leva a descrição do estado na região viva). Capturando, confirmando, pensando, falando, erro, sem permissão e preparando seguem com selo; sem conversa o selo fica.
- **Janela baixa** (altura da janela, sem o teclado, abaixo de `AppTheme.sizes.compactHeight` = **480 dp** — celular deitado): **coluna do Lume** (orbe/estado, avisos abaixo, "Sempre ouvindo", rolando; botões principais fixos embaixo) ao lado da **coluna do chat** (conversa com o campo de texto embaixo, juntos).
- **Teclado aberto:** se a altura livre (janela menos teclado e barras) ficar abaixo de `AppTheme.sizes.typingRoomyHeight` = **600 dp**, avisos, "Sempre ouvindo" e botões principais saem até o teclado fechar (celular em retrato ≈ 500–560 dp livres; tablet deitado ≈ 450 dp). Acima (tablet em retrato ≈ 880 dp, janelas altas), ficam. Lado a lado nunca saem: ficam na coluna do Lume, que rola sem apertar o chat.

Antes, empilhado, os controles ocupavam a altura toda e a conversa/orbe sumiam ao girar.

| Antes (deitado, sem orbe) | Deitado, falando — Creme claro | Deitado, ouvindo com conversa — Maré escuro |
| --- | --- | --- |
| ![antes](rotacao/antes-paisagem-inicio-creme-claro.png) | ![falando](rotacao/paisagem-falando-creme-claro.png) | ![ouvindo](rotacao/paisagem-ouvindo-chat-mare-escuro.png) |

| Retrato, ouvindo com conversa (sem selo) | Celular com teclado — Creme claro (saem) | Celular com teclado — Maré escuro (saem) |
| --- | --- | --- |
| ![retrato](rotacao/retrato-ouvindo-chat-creme-claro.png) | ![celular teclado](rotacao/teclado-celular-creme-claro.png) | ![celular teclado escuro](rotacao/teclado-celular-mare-escuro.png) |

| Tablet em retrato com teclado — Floresta escuro (ficam) | Tablet em retrato com teclado — Creme claro (ficam) | Tablet deitado com teclado (≈ 450 dp livres: saem) | Celular deitado com teclado (lado a lado) |
| --- | --- | --- | --- |
| ![tablet teclado escuro](rotacao/teclado-tablet-floresta-escuro.png) | ![tablet teclado](rotacao/teclado-tablet-creme-claro.png) | ![tablet deitado](rotacao/teclado-tablet-deitado-creme-claro.png) | ![celular deitado teclado](rotacao/teclado-celular-paisagem-creme-claro.png) |

Previews: `Principal · … · paisagem`, `Principal · ouvindo com conversa (sem selo)` e `Principal · digitando · celular/tablet` em `LumePreviewCatalog` (sufixo `-typing` na `DesignPreviewActivity`).

## Previews do Compose e prints no PR

Toda PR que mexe em tela (layout, componente, tema, estado visual) precisa mostrar como ficou. O combinado é anexar prints das previews do Compose no corpo do PR.

Como gerar (Android Studio):

1. Adicione ou atualize `@Preview` composables da tela/componente usando os tokens do Design System e dados de exemplo representativos. Prefira manter as previews junto da tela (ou em arquivo `*Preview.kt` no mesmo pacote) e cubra estados relevantes (vazio, carregando, erro, conversa etc.) e tema claro/escuro quando a mudança afetar cores.
2. No Android Studio, abra a preview, use o modo interativo se precisar e renderize no tamanho de dispositivo desejado.
3. Capture a imagem da preview (botão de screenshot da preview ou captura da janela) em PNG/WebP.
4. No PR, preencha a seção **Prints das previews** do template colando/arrastando as imagens com uma legenda curta (tela, estado, tema). Se a mudança não altera telas, marque que não se aplica.

Sem Android Studio (ex.: agentes/CI local): as previews do app chamam o
`LumePreviewCatalog`, e o build de debug traz a `DesignPreviewActivity`, que renderiza qualquer
tela/estado do catálogo em tela cheia para `adb exec-out screencap` — ver
[lume-v2/README.md#prints](lume-v2/README.md#prints). Use um emulador próprio (ex.: instância
`-read-only` do AVD) para não atrapalhar outros testes.

As previews fazem parte do código e passam pelo mesmo guardrail: nada de cores/dimensões hardcoded nelas.

## Fluxo de documentação de design

- **Antes de implementar**: propostas e explorações visuais podem ficar em `docs/design-proposals/` (HTML/imagens) ou em `docs/design/`. Registre a decisão e o racional.
- **Ao implementar**: atualize `docs/design/README.md` ou crie um documento em `docs/design/` quando a mudança introduzir tokens/componentes novos, alterar padrões de layout/navegação ou definir estados de tela. Linke o documento no PR.
- **No PR**: anexe os prints das previews (obrigatório para telas) e descreva decisões de design tomadas; a revisão de design acontece nos prints antes do merge.
  - Prints versionados no repositório (ex.: `docs/design/lume-v2/previews/`) devem ser referenciados no corpo do PR por URL **fixada no commit** (`https://raw.githubusercontent.com/<owner>/<repo>/<sha>/docs/...`), nunca pelo nome do branch. O link de branch quebra quando o branch é apagado depois do merge; commits de PR continuam acessíveis pelo GitHub (`refs/pull/N/head`) mesmo com squash. Depois do merge, a referência estável é o caminho do arquivo na `main`.
- **Ao migrar telas para o Design System**: atualize a documentação da tela/tokens e reduza a baseline em `config/design-system-baseline.txt`.

## Fundo animado (círculos de brilho)

`LumeBackground` desenha os dois círculos `glowA`/`glowB` e, por padrão, os anima de leve (deriva + respiração, tokens `motion.backdrop*` em `LumeMotion`; tabela em [lume-v2/design-system.md](lume-v2/design-system.md)). Estados: animado só com a tela RESUMED e sem "remover animações" (`rememberAmbientMotionEnabled()`); caso contrário, estático idêntico ao anterior. Passe `animate = false` para forçar o estático. Previews: `backdrop` (estático) e `backdrop-motion` no `LumePreviewCatalog` — o catálogo renderiza estático por padrão (prints reproduzíveis) e o sufixo `-motion` liga o movimento. Decisão: [ADR 0009](../decisions/0009-design-lume-v2.md).

### Lume (orbe) e anéis animados — opção A (aprovada)

`LumeOrb` anima, além da expressão por fase, a **respiração** do corpo/halo, os **dois anéis** (externo: alpha 0,18→0,50, raio −3%, 6,2 s; interno: alpha 0,42→0,62, raio +3%, 7,4 s, defasado meio ciclo), um **arco de brilho de 100°** girando no anel externo (16 s) e a **forma orgânica do corpo** (ondas de 2 e 3 lobos ±2,2%/±1,6% em 9 s/−13 s e giro lento em 40 s; a carinha não gira). Opção A "Equilibrada" escolhida pelo usuário entre A/B/C ([proposta](proposta-movimento-lume.md), issue #82). Tokens `motion.orbBreath*`, `ringOuter*`, `ringInner*`, `ringArc*`, `bodyWave*`, `bodySpinMs` em `LumeMotion` (tabela em [lume-v2/design-system.md](lume-v2/design-system.md)); mesma cor única do Lume. Estados: animado só RESUMED e sem "remover animações" (`rememberAmbientMotionEnabled()`); fora disso, desenho estático idêntico ao original; `DOWNLOAD` fica estático. Previews: `listen` (estático) e `listen-motion` no catálogo. Decisão: [ADR 0009](../decisions/0009-design-lume-v2.md).

## Disponibilidade: orelhas e Parar

Decisão no [ADR 0031](../decisions/0031-interacao-continua-e-modalidade.md); especificação visual
na [seção 4 do design-system.md](lume-v2/design-system.md#4-orbe-e-estados) (regra das orelhas) e no
componente Composer.

- **Orelhas = o Lume ouve ou recebe mensagem agora.** Visíveis esperando a wake word, ouvindo o
  comando/confirmação e falando uma resposta já completa (estado `SpeakingListening`); ocultas
  pensando, falando com o texto ainda chegando, transcrevendo, desligado, baixando e em erro. Uma
  só regra (`AssistantState.isAvailable`) alimenta o controlador, a tela, o painel e as mini ondas
  do selo; não recalcule por fase na tela.
- **Botão do composer, um slot só (issue #94):** com texto, **Enviar** (em qualquer estado; durante
  um turno a mensagem o interrompe e substitui); sem texto, **microfone** (começa a captura de um
  comando falado, pedindo a permissão se faltar), **ouvindo** (mini ondas do selo animadas) enquanto
  captura/transcreve/confirma — tocar cancela — e **Parar** pensando/gerando/falando. Não há
  Parar/Cancelar na base (lá só iniciar/tentar de novo/“Parar escuta”). A notificação mantém
  “Parar”/“Cancelar”.
- **Fala no composer, um só jeito (issue #98):** wake word e microfone têm a mesma apresentação.
  Transcrevendo sem texto, o hint do campo é “Transcrevendo…” (o TalkBack o lê); chegando a fala,
  ela é escrita no campo e enviada sozinha logo depois (sem balão separado, botão ainda “ouvindo”,
  campo sem edição até o envio). Previews: `transcribe` (hint) e `transcribe-text` (fala no campo).
- **Painel sem botões (issue #94):** sem Abrir/Fechar; tocar fora ou voltar fecha e cala a fala,
  arrastar para cima abre o app; TalkBack tem o scrim “Fechar o painel” e as ações “Abrir o app” e
  “Fechar o painel” no cabeçalho. Confirmação e desbloqueio não mudam.
- **Falando e já ouvindo:** selo “Falando…” com mini ondas em movimento, orelhas, e o subtítulo
  diz que dá para chamar pela wake word ou digitar para interromper.
- Prints: [`lume-v2/previews/interacao-continua/`](lume-v2/previews/interacao-continua/).

## Ícone e splash do Lume

Decisão no [ADR 0021](../decisions/0021-rebrand-lume.md). Conceito **A, a carinha do Lume**. O ícone
do launcher acompanha o tema escolhido no app ([ADR 0023](../decisions/0023-icone-por-tema.md),
seção abaixo); splash e notificação ficam sempre no Creme. A tabela descreve o ícone do tema Creme
(o padrão).

| Peça | Arquivo | Cores |
| --- | --- | --- |
| Fundo do ícone | `res/drawable/ic_launcher_background.xml` | base `#FBF3EA`, brilho pêssego `#FFBE9E` (canto superior direito) e sálvia `#B0CEB4` (inferior esquerdo) |
| Primeiro plano | `res/drawable/ic_launcher_foreground.xml` | gradiente radial `#FFDECF` → `#FFC3A8` → `#CC6B49`, olhos e sorriso `#3A2014` a 66% |
| Monocromático (Android 13+) | `res/drawable/ic_launcher_monochrome.xml` | carinha com olhos e sorriso vazados + anel a 60% |
| Adaptativo | `res/mipmap-anydpi-v26/ic_launcher.xml` | `background` + `foreground` + `monochrome` |
| Notificação | `res/drawable/ic_stat_assistant.xml` | branco com alpha (carinha vazada) |
| Splash | claro: o próprio `res/drawable/ic_launcher_foreground.xml` (sem cópia); escuro: `res/drawable/ic_splash_lume_night.xml` (`#FFE5D8` → `#FFD0B8` → `#D97855`, traços `#26160E` a 70%). O ícone da splash não leva anel de máscara nem fundo próprio (sem `windowSplashScreenIconBackgroundColor`): a carinha e o anel desenhados ficam direto sobre o fundo da janela | fundo `#FBF3EA` / `#1B1411` (`lume_window_background`) |
| Play Store 512 | [`brand/lume-playstore-512.png`](brand/lume-playstore-512.png) | fora do APK |
| Mídias da página na Play Store | [`../play-store/`](../play-store/README.md) (ícone 512, gráfico de destaque, screenshots) | fora do APK |

- Splash: `androidx.core:core-splashscreen`; `Theme.Lume.Splash` só na `MainActivity`
  (`installSplashScreen()` antes do `super.onCreate`), com `postSplashScreenTheme` = `Theme.Lume`.
  A `AssistActivity` (`Theme.Lume.Assist`) não tem splash, para o painel abrir direto.
- Cores cruas do ícone e do splash vivem só em recursos XML (o guardrail não olha XML); em Kotlin
  continuam valendo os tokens do Design System.
- Prints: [`lume-v2/previews/rebrand-lume/`](lume-v2/previews/rebrand-lume/): ícone no launcher,
  splash, notificação e telas com o nome (emulador API 37, build debug), mais a folha do conceito A
  aprovada (formas círculo/squircle, ícone temático e notificação). O launcher do emulador não
  aplica ícone temático; essa variante só aparece na folha do conceito.

### Ícone do launcher por tema

Decisão no [ADR 0023](../decisions/0023-icone-por-tema.md). Um ícone por tema, **só na versão clara**
(o launcher não conhece o modo claro/escuro do app; no Android 13+ o ícone temático usa o
monocromático, que é um só e já segue o papel de parede):

| Tema | `mipmap` | Fundo | Brilhos | Corpo (gradiente) | Olhos/sorriso |
| --- | --- | --- | --- | --- | --- |
| Creme (padrão) | `ic_launcher` | `#FBF3EA` | `#FFBE9E` / `#B0CEB4` | `#FFDECF` → `#FFC3A8` → `#CC6B49` | `#3A2014` |
| Maré | `ic_launcher_mare` | `#F1F7F6` | `#8ED8D0` / `#F2D9A0` | `#D9F4F0` → `#9ADCD3` → `#0F766E` | `#0B2E2B` |
| Lavanda | `ic_launcher_lavanda` | `#F8F2FA` | `#D6A8F0` / `#F5D9B0` | `#F2E3FB` → `#DDB6F3` → `#74499A` | `#2A1638` |
| Floresta | `ic_launcher_floresta` | `#F3F6EE` | `#9CCFA6` / `#F0BE8A` | `#E6F4E8` → `#A8D6B1` → `#3F6B4B` | `#132A19` |

Fundo = `background` e extremo escuro do corpo = `primary` da paleta clara do tema
(`LumePalettes`). O desenho é o mesmo do Creme; só as cores mudam
(`drawable/ic_launcher_{background,foreground}_<tema>.xml`). Folha dos quatro:
[`previews/icone-por-tema/icones-por-tema.svg`](lume-v2/previews/icone-por-tema/icones-por-tema.svg)
(desenhada a partir dos mesmos valores; o launcher real é `verificar` no aparelho).

**Como o launcher é trocado.** O manifest tem um `activity-alias` LAUNCHER por tema
(`LauncherCreme`, `LauncherMare`, `LauncherLavanda`, `LauncherFloresta`) apontando para a
`MainActivity`, que deixou de ser LAUNCHER. Só o Creme vem habilitado. `launcher/LauncherIconSync`
liga o alias do tema e desliga os outros (`setComponentEnabledSetting` com `DONT_KILL_APP`, ligando
antes de desligar), e `AssistantApplication` o aplica a cada start de processo (primeiro launch,
upgrade, boot) e a cada troca em Configurações → Aparência. O launcher pode levar alguns segundos
para atualizar o ícone.

O que **não** acompanha o tema: splash (tema estático, anterior à leitura do DataStore), ícone de
notificação (monocromático) e arte da Play Store.
