# Design System Lume (v2)

Sistema visual da direção **Lume** para o app Assistente (Kotlin + Jetpack Compose, módulo `:app`). Este documento formaliza tokens e componentes para virarem código; os mockups de referência estão nesta pasta ([`lume-v2.html`](lume-v2.html), [`design-system.html`](design-system.html) e [`mockups/`](mockups/)); a implementação está em `app/src/main/java/com/tiago/androidassistant/ui/designsystem/` (ver [README](README.md)).

> **Status:** aprovada pelo usuário em 22/12/2026 e implementada no app ([PR #23](https://github.com/tiheat/lume-android-assistant/pull/23)). Decisões abertas da seção 13 foram resolvidas — ver [README](README.md#decisões-aprovadas) e [ADR 0009](../../decisions/0009-design-lume-v2.md).

## 1. Princípios

1. **Acolhedor, mas legível.** Formas orgânicas (blobs, cantos generosos) e a carinha do Lume convivem com hierarquia forte: título grande, selo de estado, dica curta. A carinha está presente em **todos** os estados — muda expressão/olhar/boca, nunca desaparece.
2. **Cor com papel semântico.** Cada estado da voz tem uma família de cor e um símbolo/expressão; cor nunca é o único sinal (sempre há texto e/ou ícone).
3. **Tema de ponta a ponta.** Os 4 temas trocam tokens de tela, orbe, Configurações e painel do assistente; o modo de aparência (Sistema / Claro / Escuro) escolhe a variante.
4. **Toque confortável e contraste AA.** Textos ≥ 12 sp, alvos de toque 44–52 dp (mínimo de 48 dp onde hoje há ícone), contraste ≥ 4,5:1 nos pares de texto/fundo (tabela na seção 3). Expressão/posição dos olhos e boca também diferencia estados, sem depender só de cor ou de movimento.
5. **Movimento com propósito e comedido.** A carinha se move só enquanto a fase está ativa e com amplitude baixa: piscar/orelhas ao ouvir, boca em ondas ao capturar/falar, pontinhos ao transcrever/pensar. Estados passivos (desligado, baixando, erro, sem permissão) ficam estáticos. Desde a issue #82 o corpo/halo do Lume "respira" e os dois anéis variam raio/alpha, de forma sutil e defasada; a forma do corpo ondula e gira de leve (opção A); tudo respeita “remover animações” com expressão estática equivalente.

## 2. Estrutura no Compose (proposta)

```kotlin
enum class LumeThemeId { CREME, MARE, LAVANDA, FLORESTA }
enum class AppearanceMode { SYSTEM, LIGHT, DARK }

@Immutable
data class LumeColors(
    val background: Color, val surface: Color, val surfaceContainer: Color, val surfaceRaised: Color,
    val onBackground: Color, val muted: Color, val outline: Color, val outlineStrong: Color,
    val primary: Color, val onPrimary: Color, val primaryContainer: Color, val onPrimaryContainer: Color,
    val secondary: Color, val secondaryContainer: Color, val onSecondaryContainer: Color,
    val tertiary: Color, val tertiaryContainer: Color, val onTertiaryContainer: Color,
    val success: Color, val successContainer: Color, val onSuccessContainer: Color,
    val warning: Color, val warningContainer: Color, val onWarningContainer: Color,
    val error: Color, val errorContainer: Color, val onErrorContainer: Color,
    val scrim: Color, val glowA: Color, val glowB: Color,
    val orb: LumeOrbColors,
)
@Immutable data class LumeOrbColors(
    val lumeA: Color, val lumeB: Color, // cor única do Lume: igual em TODAS as fases (ADR 0009, 23/12/2026)
    val foreground: Color, val face: Color,
)
@Immutable data class LumeSpacing(
    val xxs: Dp = 4.dp, val xs: Dp = 8.dp, val sm: Dp = 12.dp, val md: Dp = 16.dp,
    val lg: Dp = 20.dp, val xl: Dp = 24.dp, val xxl: Dp = 32.dp, val xxxl: Dp = 40.dp,
)
@Immutable data class LumeRadii(
    val xs: Dp = 10.dp, val sm: Dp = 14.dp, val md: Dp = 18.dp, val lg: Dp = 24.dp,
    val xl: Dp = 28.dp, val xxl: Dp = 36.dp, val pill: Dp = 999.dp,
)
@Immutable data class LumeMotion(
    val pressMs: Int = 120, val closeSheetMs: Int = 160, val cancelDragMs: Int = 180,
    val openAppMs: Int = 240, val blinkMs: Int = 4800, val mouthMs: Int = 900,
    val thoughtMs: Int = 1300,
)
```

- `LumeThemeCatalog.theme(id: LumeThemeId, isDark: Boolean): LumeColors` devolve os tokens do tema/modo; `AppearanceMode.resolve(isSystemDark)` decide o modo efetivo (`SYSTEM` → `isSystemInDarkTheme()`; `LIGHT`/`DARK` fixam).
- `LumeTheme(themeId, appearanceMode, content)` monta `CompositionLocalProvider(LocalLumeColors provides colors, LocalLumeSpacing…, LocalLumeMotion…)` e um `MaterialTheme(colorScheme = colors.toMaterial3(), typography = LumeTypography, shapes = LumeShapes)`. O `ColorScheme` M3 é derivado dos mesmos tokens para que `Switch`, `OutlinedTextField`, `Surface` e ripple continuem coerentes; cores extras (orbe, estados, scrim, glow) ficam em `LocalLumeColors`.
- Preferências em `SettingsRepository`/DataStore: `theme_id` (`String` enum) e `appearance_mode` (`system|light|dark`), padrão `CREME` + `SYSTEM`. Tema e aparência aplicam na hora (sem “Salvar”), inclusive em `AssistActivity` que deve ler o mesmo repositório/tema.
- Textos/estilos: `LumeTypography : Typography` (seção 5). Ícones: `ImageVector`/VectorDrawable próprios (seção 10) — não adicionar `material-icons-extended`.
- Preview: um `@Preview` por `LumeThemeId × isDark` (8 no total) para a tela principal, Configurações e painel.

## 3. Cores e temas

### Papéis semânticos

| Token (CSS) | Kotlin | Uso no app |
|---|---|---|
| `bg` | `background` | Fundo da tela, folha do painel, base dos cantos |
| `surface` | `surface` | Cartões, campos, bolha do assistente, folha do painel |
| `surface2` | `surfaceContainer` | Preenchimento de campo secundário, trilho do segmented, cartão de ícone neutro |
| `surface-raised` | `surfaceRaised` | Superfícies elevadas (menu, snackbar) |
| `ink` | `onBackground` | Texto principal, títulos, ícones |
| `muted` | `muted` | Texto de apoio, rótulos, legendas (sempre ≥ 4,7:1 sobre `bg`/`surface`/`surface2`) |
| `line` / `line-strong` | `outline` / `outlineStrong` | Divisores / bordas de campo, botão soft e cartão |
| `primary` / `on-primary` / `primary-soft` / `on-primary-soft` | idem (`primary`, `onPrimary`, `primaryContainer`, `onPrimaryContainer`) | Ação primária, orbe ao ouvir, seleção, foco |
| `secondary` / soft / on-soft | idem | Processamento: transcrição e pensamento; destaque secundário |
| `tertiary` / soft / on-soft | idem | Fala/voz, download; destaque terciário |
| `success` / soft / on-soft | idem | Captura, confirmação, feedback de teste OK |
| `warning` / soft / on-soft | idem | Aviso de bateria, atenção sem erro |
| `error` / soft / on-soft | idem | Erro, permissão negada, remover chave |
| `scrim` | `scrim` | Fundo escurecido atrás do painel do assistente |
| `glow-a` / `glow-b` | `glowA` / `glowB` | Brilhos decorativos de fundo (vinheta orgânica) e do papel de parede do painel |

**Regras:** texto sobre `primary`/`secondary`/`tertiary`/`success`/`warning`/`error` usa sempre o `on-*` correspondente; fundos tonais (`*-soft`) usam seu `on-*-soft`. **Cor do Lume (invariável):** o Lume tem uma única cor por tema/modo, `orb.lumeA`→`orb.lumeB` (o antigo gradiente `listen`, família `primary`), idêntica em todas as fases: desligado, baixando, ouvindo, capturando, transcrevendo, pensando, falando, erro e sem permissão. Orbe, anéis, brilho, arco de download, selo de estado do painel (`primaryContainer`/`onPrimaryContainer`) e barra de progresso seguem essa cor; nenhuma fase troca token. O estado é comunicado só por expressão, movimento, texto do selo e selo de alerta/microfone cortado.

### Tabelas de tokens (valores exatos)

### Creme

| Token | Claro | Escuro | Papel |
|---|---|---|---|
| `bg` | `#FBF3EA` | `#1B1411` | fundo da tela |
| `surface` | `#FFFBF6` | `#271D18` | cartões/superfícies |
| `surface2` | `#F5E5D8` | `#34261F` | campo/preenchimento secundário |
| `ink` | `#3A2A22` | `#FAEEE4` | texto principal |
| `muted` | `#7A6053` | `#C0A595` | texto secundário |
| `line` | `#EEDDD0` | `#3D2D25` | divisor |
| `line-strong` | `#D9BFAE` | `#5B4437` | borda de controle |
| `primary` | `#B85432` | `#FFB092` | ação primária / orbe ouvindo |
| `on-primary` | `#FFFFFF` | `#2B140C` | texto sobre primary |
| `primary-soft` | `#FFE3D5` | `#4A281C` | fundo tonal primário |
| `on-primary-soft` | `#7C3014` | `#FFD0BC` | texto sobre primary-soft |
| `secondary` | `#7C548D` | `#C9A7D8` | processamento / transcrição / pensamento |
| `secondary-soft` | `#F1E6F6` | `#3B2A44` | fundo tonal secundário |
| `on-secondary-soft` | `#513060` | `#E7CDEF` | texto sobre secondary-soft |
| `tertiary` | `#B26E17` | `#F2C177` | fala / destaque terciário |
| `tertiary-soft` | `#FFF0D4` | `#3D2E16` | fundo tonal terciário |
| `on-tertiary-soft` | `#73480A` | `#FFDDA3` | texto sobre tertiary-soft |
| `success` | `#4B7F5B` | `#9CC9A4` | captura / confirmação |
| `success-soft` | `#E2F1E7` | `#233A29` | fundo de sucesso/captura |
| `on-success-soft` | `#2F563B` | `#C2E6C9` | texto sobre success-soft |
| `warning` | `#A96812` | `#F2C177` | aviso / bateria |
| `warning-soft` | `#FFF0D4` | `#3D2E16` | fundo de aviso |
| `on-warning-soft` | `#6E4308` | `#FFDDA3` | texto sobre warning-soft |
| `error` | `#B5382E` | `#FF9A8F` | erro |
| `error-soft` | `#FCE4E0` | `#43201C` | fundo de erro |
| `on-error-soft` | `#82231B` | `#FFBFB8` | texto sobre error-soft |

### Maré

| Token | Claro | Escuro | Papel |
|---|---|---|---|
| `bg` | `#F1F7F6` | `#0E1A1D` | fundo da tela |
| `surface` | `#FBFEFD` | `#16262A` | cartões/superfícies |
| `surface2` | `#DDECED` | `#1F3338` | campo/preenchimento secundário |
| `ink` | `#173238` | `#EAF4F3` | texto principal |
| `muted` | `#4B6970` | `#9BB5B8` | texto secundário |
| `line` | `#CFE3E4` | `#284047` | divisor |
| `line-strong` | `#ACC9CD` | `#3C5960` | borda de controle |
| `primary` | `#0F766E` | `#5ED8CB` | ação primária / orbe ouvindo |
| `on-primary` | `#FFFFFF` | `#06201D` | texto sobre primary |
| `primary-soft` | `#D5F2EE` | `#143B38` | fundo tonal primário |
| `on-primary-soft` | `#0A4D48` | `#B5F1E8` | texto sobre primary-soft |
| `secondary` | `#B4533B` | `#FFAE94` | processamento / transcrição / pensamento |
| `secondary-soft` | `#FCE3D9` | `#45261D` | fundo tonal secundário |
| `on-secondary-soft` | `#7E3521` | `#FFD1C2` | texto sobre secondary-soft |
| `tertiary` | `#9A6A14` | `#F4C472` | fala / destaque terciário |
| `tertiary-soft` | `#FFF0CF` | `#3E3017` | fundo tonal terciário |
| `on-tertiary-soft` | `#6B4709` | `#FFE1AE` | texto sobre tertiary-soft |
| `success` | `#2E7D5B` | `#94D8B0` | captura / confirmação |
| `success-soft` | `#DCF1E6` | `#1C3A2B` | fundo de sucesso/captura |
| `on-success-soft` | `#1D553D` | `#BEEBCF` | texto sobre success-soft |
| `warning` | `#9A6A14` | `#F4C472` | aviso / bateria |
| `warning-soft` | `#FFF0CF` | `#3E3017` | fundo de aviso |
| `on-warning-soft` | `#6B4709` | `#FFE1AE` | texto sobre warning-soft |
| `error` | `#B3261E` | `#FF9B92` | erro |
| `error-soft` | `#FBE4E1` | `#43211E` | fundo de erro |
| `on-error-soft` | `#7F1A15` | `#FFC0B9` | texto sobre error-soft |

### Lavanda

| Token | Claro | Escuro | Papel |
|---|---|---|---|
| `bg` | `#F8F2FA` | `#17111D` | fundo da tela |
| `surface` | `#FFFBFE` | `#221A2B` | cartões/superfícies |
| `surface2` | `#EDE1F2` | `#2E2439` | campo/preenchimento secundário |
| `ink` | `#2F2339` | `#F8EEFC` | texto principal |
| `muted` | `#665472` | `#BCA9C8` | texto secundário |
| `line` | `#E5D5EB` | `#382C45` | divisor |
| `line-strong` | `#CEB6D8` | `#51415F` | borda de controle |
| `primary` | `#74499A` | `#D6A8F0` | ação primária / orbe ouvindo |
| `on-primary` | `#FFFFFF` | `#2C1340` | texto sobre primary |
| `primary-soft` | `#F0E2FA` | `#3E2851` | fundo tonal primário |
| `on-primary-soft` | `#4A2965` | `#F0D9FF` | texto sobre primary-soft |
| `secondary` | `#B45270` | `#FFB3C7` | processamento / transcrição / pensamento |
| `secondary-soft` | `#FBE2EA` | `#4A2733` | fundo tonal secundário |
| `on-secondary-soft` | `#7B314B` | `#FFD4E0` | texto sobre secondary-soft |
| `tertiary` | `#A8671B` | `#F2C17B` | fala / destaque terciário |
| `tertiary-soft` | `#FFF0D4` | `#3D2E18` | fundo tonal terciário |
| `on-tertiary-soft` | `#70450A` | `#FFE0B3` | texto sobre tertiary-soft |
| `success` | `#4A7F6E` | `#9CD4C4` | captura / confirmação |
| `success-soft` | `#E0F2EC` | `#1E3B35` | fundo de sucesso/captura |
| `on-success-soft` | `#2E574A` | `#C4EFE3` | texto sobre success-soft |
| `warning` | `#A8671B` | `#F2C17B` | aviso / bateria |
| `warning-soft` | `#FFF0D4` | `#3D2E18` | fundo de aviso |
| `on-warning-soft` | `#70450A` | `#FFE0B3` | texto sobre warning-soft |
| `error` | `#B23645` | `#FF9DA6` | erro |
| `error-soft` | `#FCE3E6` | `#451F26` | fundo de erro |
| `on-error-soft` | `#7E1F2A` | `#FFC4CA` | texto sobre error-soft |

### Floresta

| Token | Claro | Escuro | Papel |
|---|---|---|---|
| `bg` | `#F3F6EE` | `#11170F` | fundo da tela |
| `surface` | `#FCFDF8` | `#1A2317` | cartões/superfícies |
| `surface2` | `#E6ECDC` | `#243020` | campo/preenchimento secundário |
| `ink` | `#22301F` | `#EEF5E7` | texto principal |
| `muted` | `#566B51` | `#A9BC9F` | texto secundário |
| `line` | `#D6E1CB` | `#2D3B29` | divisor |
| `line-strong` | `#B7C9AC` | `#43573D` | borda de controle |
| `primary` | `#3F6B4B` | `#9CCFA6` | ação primária / orbe ouvindo |
| `on-primary` | `#FFFFFF` | `#102A18` | texto sobre primary |
| `primary-soft` | `#DCEDE0` | `#223B28` | fundo tonal primário |
| `on-primary-soft` | `#224A2E` | `#CBEBCF` | texto sobre primary-soft |
| `secondary` | `#755A88` | `#D0B0DE` | processamento / transcrição / pensamento |
| `secondary-soft` | `#EEE6F3` | `#3A2B43` | fundo tonal secundário |
| `on-secondary-soft` | `#493455` | `#EBD3F3` | texto sobre secondary-soft |
| `tertiary` | `#A86622` | `#F0BE8A` | fala / destaque terciário |
| `tertiary-soft` | `#FBECD8` | `#3E2D1D` | fundo tonal terciário |
| `on-tertiary-soft` | `#6E4110` | `#FFDCBC` | texto sobre tertiary-soft |
| `success` | `#4E7D5A` | `#A6D0A0` | captura / confirmação |
| `success-soft` | `#E0F0E4` | `#233A22` | fundo de sucesso/captura |
| `on-success-soft` | `#2F5439` | `#CBECC4` | texto sobre success-soft |
| `warning` | `#996713` | `#F0C27D` | aviso / bateria |
| `warning-soft` | `#FCF0D3` | `#3D2F16` | fundo de aviso |
| `on-warning-soft` | `#6A460A` | `#FFE0AC` | texto sobre warning-soft |
| `error` | `#B0362B` | `#FFA198` | erro |
| `error-soft` | `#FBE3DF` | `#43231D` | fundo de erro |
| `on-error-soft` | `#7D2119` | `#FFC4BD` | texto sobre error-soft |



### Contraste verificado (WCAG AA ≥ 4,5:1)

| Tema | Modo | ink/bg | muted/bg | muted/surface | muted/surface2 | onPrimary/primary | onPrimarySoft/primarySoft | onSecondarySoft/secondarySoft | onSuccessSoft/successSoft | onWarningSoft/warningSoft | onErrorSoft/errorSoft |
|---|---|---|---|---|---|---|---|---|---|---|---|
| Creme | claro | 12.46 | 5.27 | 5.62 | 4.71 | 4.83 | 7.51 | 8.96 | 7.14 | 7.56 | 7.85 |
| Creme | escuro | 15.95 | 7.84 | 7.10 | 6.28 | 9.83 | 9.31 | 8.98 | 9.05 | 10.07 | 9.16 |
| Maré | claro | 12.50 | 5.45 | 5.82 | 4.87 | 5.47 | 8.19 | 7.08 | 7.35 | 7.36 | 8.39 |
| Maré | escuro | 15.82 | 8.19 | 7.21 | 6.10 | 9.87 | 9.76 | 9.79 | 9.45 | 10.14 | 9.15 |
| Lavanda | claro | 13.43 | 6.20 | 6.66 | 5.41 | 6.64 | 9.44 | 7.20 | 7.01 | 7.34 | 8.16 |
| Lavanda | escuro | 16.42 | 8.50 | 7.71 | 6.76 | 8.41 | 9.88 | 9.66 | 9.70 | 10.34 | 9.48 |
| Floresta | claro | 12.73 | 5.32 | 5.68 | 4.81 | 6.15 | 8.26 | 9.05 | 7.25 | 7.44 | 8.16 |
| Floresta | escuro | 16.34 | 9.00 | 8.01 | 6.84 | 8.70 | 9.47 | 9.43 | 9.61 | 10.21 | 9.27 |


**Exceções aceitas pelo usuário (22/12/2026):** `outlineStrong` fica em 1,6–2,4:1 contra fundo/superfície (abaixo de 3:1 não textual) e `onPrimary` sobre `tertiary` em 4,09:1 no Creme claro (sem texto nesse par no app). Tokens mantidos — ver [ADR 0009](../../decisions/0009-design-lume-v2.md#contraste-abaixo-do-mínimo-aceito-pelo-usuário-22122026).

Pares adicionais verificados no script de paleta: `on-tertiary-soft` sobre `tertiary-soft` também ≥ 4,5:1 em todos os temas/modos. Bordas finas (`line`) são decorativas; controles sempre têm preenchimento, rótulo, ícone e/ou selo além da borda; foco usa `primary` (≥ 4,8:1 contra `surface`). O orbe é decorativo/expressivo e seu texto de estado acompanha o selo com contraste AA.

## 4. Orbe e estados

> **Cor fixa (23/12/2026):** a coluna “Orbe (gradiente)” é a mesma em todas as linhas: `orb-lume-a/b`. A coluna “Selo” descreve o texto/ícone do estado; no painel e na tela principal o selo usa sempre `primary-soft`/`on-primary-soft` (cor do Lume), não a cor por fase. O corpo do Lume não fica vermelho em nenhuma fase (erro/sem permissão usam sobrancelhas/boca); o selo pequeno de alerta/microfone cortado também usa a cor do Lume (`orb-lume-b`, sobre `surface`), nunca `error`; o estado é comunicado pelo ícone/forma ([ADR 0009](../../decisions/0009-design-lume-v2.md)).

| Estado (`AssistantState`/UI) | `data-st` | Selo (fundo/texto) | Orbe (gradiente) | Carinha (expressão sempre presente) | Movimento sutil / fallback estático |
|---|---|---|---|---|---|
| Desligado | `idle` | `primary-soft` / `on-primary-soft` (texto do estado) | `orb-lume-a/b` | olhos fechados em linha + sorriso pequeno (dormindo) | estático |
| Baixando/carregando | `download` | `primary-soft` / `on-primary-soft` (texto do estado) | `orb-lume-a/b` | olhos fechados + sorriso + anel de progresso real | estático (só o anel reflete o progresso real) |
| Ouvindo “oi, Lume” | `listen` | `primary-soft` / `on-primary-soft` (texto do estado) | `orb-lume-a/b` | olhos abertos + sorriso + **orelhas** atentas | piscar (1 evento a cada 4,8 s) + orelhas inclinam ±6–10° no mesmo ciclo; sem piscar: olhos abertos, orelhas paradas |
| Ouvindo comando | `capture` | `primary-soft` / `on-primary-soft` (texto do estado) | `orb-lume-a/b` | olhos atentos (maiores) + **boca em ondas** (5 barras) + orelhas | boca em barras 0,9 s (amplitude 4–11 dp) + orelhas 3,4 s; sem animação: olhos atentos + barras na altura base |
| Transcrevendo | `transcribe` | `primary-soft` / `on-primary-soft` (texto do estado) | `orb-lume-a/b` | olhar para cima + **3 pontinhos** acima dos olhos + sorriso pequeno | pontinhos 1,3 s (subida 3 dp); sem animação: olhar para cima + 3 pontos estáticos |
| Pensando (streaming) | `think` | `primary-soft` / `on-primary-soft` (texto do estado) | `orb-lume-a/b` | mesma carinha de transcrição (olhar para cima + 3 pontinhos) | pontinhos 1,3 s; fallback estático igual |
| Falando (texto ainda chegando) | `speak` | `primary-soft` / `on-primary-soft` (texto do estado) | `orb-lume-a/b` | olhos abertos + **boca animada** (5 barras), sem orelhas | boca em barras 0,8 s; sem animação: olhos abertos + barras na altura base |
| Falando e já ouvindo (`SpeakingListening`, [ADR 0031](../../decisions/0031-interacao-continua-e-modalidade.md)) | `speak` + orelhas | `primary-soft` / `on-primary-soft` (selo “Falando…” com mini ondas **em movimento**) | `orb-lume-a/b` | olhos abertos + boca animada + **orelhas** atentas | boca 0,8 s + orelhas inclinam no ciclo de 4,8 s; sem animação: barras na altura base + orelhas paradas |
| Erro | `error` | `primary-soft` / `on-primary-soft` (texto do estado; selo pequeno de alerta na cor do Lume) | `orb-lume-a/b` | sobrancelhas inclinadas + olhos abertos + boca virada para baixo + selo de alerta | estático (expressão abatida é legível sem movimento) |
| Sem permissão | `denied` | `primary-soft` / `on-primary-soft` (texto do estado) | `orb-lume-a/b` | olhos abertos + boca neutra/reta + selo de microfone cortado | estático |

**Onde a carinha aparece:** tela principal (orbe hero/compacto do estado, inclusive dentro do cabeçalho de conversa em “pensando” e “falando”, via orbe compacto de 96 dp), tela de transcrição, tela de erro/permissão, painel do assistente (orbe de 48 dp em todos os 5 estados), galeria de temas e prévias. O glifo de ondas/pontos antigo dentro do orbe foi **substituído** pela boca/pontinhos da própria carinha; o corpo (blob) não é mais “vazio”.

**Contraponto de design (movimento x distração/bateria):** animar a carinha em todos os estados ajuda a mostrar que o Lume está “vivo” e diferencia fases, mas animação contínua em um app sempre-ouvindo pode distrair, competir com a leitura do estado e gastar bateria. Equilíbrio adotado: (a) a carinha **está sempre presente**, mas a identidade do estado vem de cor + selo + formato dos olhos/boca (funciona com o movimento desligado); (b) loops só nas fases ativas e com amplitude/duração baixas, defasados e sem piscar forte; (c) estados passivos ficam 100% estáticos; (d) movimento ambiente do Lume — **opção A "Equilibrada", aprovada pelo usuário** (issue #82; substitui a regra antiga de "anéis estáticos" e de "sem morph"): corpo/halo respiram, os dois anéis variam raio/alpha (defasados), um arco de brilho gira no anel externo e o contorno do corpo ondula e gira devagar (ver `motion.orbBreath`, `ringOuter*`, `ringInner*`, `ringArc*`, `bodyWave*`); `DOWNLOAD` fica estático (anel de progresso real); a carinha não ondula nem gira; (e) animações pausam quando o painel/tela não está visível; (f) com “remover animações” do Android (escala 0), o fallback é a expressão estática equivalente; (g) opcional para o futuro: preferência “Animações do Lume” (completa / reduzida / desligada) se o usuário achar distração. Recomendação: manter o padrão descrito acima e validar em uso real no Galaxy A32 (observar distração e consumo).

Tamanhos do orbe: hero 168 dp (blob 122 dp), compacto 136 dp (blob 98 dp), cabeçalho de conversa 96 dp (blob 74 dp), painel 48 dp, avatar/mini 26–40 dp. Raio orgânico do blob em repouso `44% 56% 52% 48% / 52% 44% 56% 48%` (com animação, ondas de baixa amplitude sobre esse contorno e giro lento — `motion.bodyWave*`); no Compose usar `RoundedCornerShape(percent…)` ou `GenericShape`. Orelhas: dois nubs arredondados (≈15% da largura do orbe) atrás do blob. **Regra das orelhas ([ADR 0031](../../decisions/0031-interacao-continua-e-modalidade.md)):** aparecem **sempre que o Lume está disponível para ouvir ou receber mensagem** com a sessão ativa — esperando a wake word (`listen`), ouvindo o comando ou a confirmação (`capture`) e falando uma resposta já completa com a escuta liberada (`speak` + orelhas); ficam **ocultas** quando ele não aceita entrada: pensando/gerando texto, falando com o texto ainda chegando, transcrevendo, desligado, baixando, erro e sem permissão. A fonte única é `AssistantState.isAvailable` (núcleo), lida por `AssistantPresentation.ears` e passada a `LumeOrb(ears = …)` na tela e no painel; `LumeOrbPhase.hasEars` é só o padrão da fase no catálogo do DS. As mini ondas do selo se mexem nos mesmos estados. Carinha: olhos 8–9 dp, boca/sorriso 12–18 dp, traço 2,5 dp, cor `orb-face`; no painel a face é escalada em ~0,72. Brilho (`glow`) = `radialGradient` da cor `la` com blur/alpha; anéis = borda 1,5 dp `lb` em 42% de alpha (interno, raio do blob +10%) e 1 dp em 18% (externo, na borda do orbe), animados (ver `motion.ringOuter*`/`ringInner*`/`ringArc*`); estáticos no fallback.

## 5. Tipografia

Família: **Nunito** (variável, pesos 500/600/700/800) empacotada em `res/font` como fonte arredondada oficial; fallback do sistema (`Roboto`) enquanto não for aprovada. Os mockups usam `ui-rounded`/SF Pro Rounded no macOS para aproximar.

| Token Compose | Tamanho / linha | Peso | Letter spacing | Uso |
|---|---|---|---|---|
| `displayLarge` | 32 / 38 sp | 800 | -0,02 em | Título de boas-vindas / telas vazias |
| `headlineLarge` | 26 / 31 sp | 800 | -0,02 em | Título hero da tela principal (`.title` 25–26) |
| `headlineMedium` | 23 / 28 sp | 800 | -0,02 em | Título de Configurações e cabeçalhos de seção |
| `titleLarge` | 20 / 26 sp | 800 | -0,01 em | Título de destaque em cartões grandes |
| `titleMedium` | 15 / 20 sp | 800 | -0,01 em | Título de cartão / linha de lista |
| `titleSmall` | 13,5 / 18 sp | 800 | -0,01 em | Título de cartão compacto, sempre ouvindo |
| `bodyLarge` | 14,5 / 21,5 sp | 600 | 0 | Bolhas de conversa, valor de campo |
| `bodyMedium` | 13,5 / 20 sp | 500 | 0 | Subtítulo hero, descrições longas |
| `bodySmall` | 12 / 18 sp | 500 | 0 | Ajuda de campo, texto de aviso, legenda |
| `labelLarge` | 14 / 18 sp | 800 | 0 | Botão primário/soft (altura 48–52 dp) |
| `labelMedium` | 12,5 / 16 sp | 800 | 0 | Chip de estado, botão pequeno, segmented |
| `labelSmall` | 11 / 15 sp | 800 | +0,06 em (caixa alta) | Papel na conversa (“VOCÊ”, “LUME”), selos, títulos de seção |
| `overline` | 10,5 / 14 sp | 800 | +0,1 em (caixa alta) | Kicker de seção, meta discreta |

Regras: `fontFeatureSettings` normal; não usar pesos < 500; textos de estado nunca menores que 12 sp (exceto `labelSmall/overline` que são rótulos auxiliares em caixa alta, ≥ 10,5 sp). Em `fontScale` ≥ 1,3, permitir quebra de linha em cartões e usar `maxLines` apenas em valores de uma linha (URL/modelo).

## 6. Espaçamento e layout

Base 4 dp: `xxs 4`, `xs 8`, `sm 12`, `md 16`, `lg 20`, `xl 24`, `xxl 32`, `xxxl 40`.

| Contexto | Valor |
|---|---|
| Margem lateral da tela principal / Configurações | 20 dp (principal), 18 dp (Configurações) |
| Padding de cartão | 14–16 dp |
| Padding de cartão de aviso | 10–14 dp |
| Espaço entre cartões | 10–12 dp |
| Padding da dock inferior | 16 dp lateral, 10/6 dp topo/base |
| Composer / campo | altura 50–52 dp, raio 26 dp / 18 dp |
| Botão principal | altura 52 dp (compacto 48 dp), largura total ou flex |
| Botão do painel | altura 48 dp |
| Ícone em botão circular | 44 dp visível, área de toque 48 dp |
| Distância entre título e subtítulo | 6–8 dp |
| Separação entre seções | 20–24 dp |

## 7. Raios e formas

| Token | Valor | Uso |
|---|---|---|
| `radius.xs` | 10 dp | Miniaturas, barras de progresso |
| `radius.sm` | 14 dp | Ícones em quadrado, cartão de tema (mini) |
| `radius.md` | 18 dp | Campo, aviso, cartão de bateria, feedback |
| `radius.lg` | 24 dp | Cartão padrão, bolha de conversa (lado arredondado) |
| `radius.xl` | 26–28 dp | Cartão de Configurações, composer pílula, container de cartão |
| `radius.xxl` | 36 dp | Folha do painel sobre tela bloqueada |
| `radius.pill` | 999 dp | Botões, chips, selos, segmented, campos de busca |
| `shape.blob` | orgânico | Orbe: 44% 56% 52% 48% / 52% 44% 56% 48% (morph) |

Cartões usam raio 24–26; o painel usa 36 dp nos cantos superiores (e acompanha os cantos arredondados da janela). `MaterialTheme.shapes` deve mapear `small → 14`, `medium → 24`, `large → 36` para componentes M3 herdarem a linguagem.

## 8. Elevação e superfícies

| Nível | Uso | Sombra (aprox.) | Observação |
|---|---|---|---|
| `e0` | Fundo da tela, texto corrido | nenhuma | Gradientes radiais `glow-a/b` no fundo |
| `e1` | Cartões de Configurações, cartões da principal | `0 18px 38px -30px rgba(90,52,32,.35)` | Borda `1px line` |
| `e2` | Composer, botão primário (brilho colorido) | `0 18px 38px -30px` / `0 14px 24px -16px primary@70%` | Companheiro do preenchimento |
| `e3` | Folha do painel do assistente, snackbar/menu | `0 -18px 60px rgba(15,8,10,.45)` | Fundo `bg`/`surface-raised`; borda opcional |

No Compose, usar `Modifier.shadow(elevation, shape, ambientColor, spotColor)` ou desenhar sombras suaves em `Canvas`; evitar `tonalElevation` alto do M3 (preferir tokens de superfície + sombra). No tema escuro, reduzir alpha das sombras e manter bordas `line` para separar superfícies.

## 9. Movimento

| Token | Duração | Easing | Uso |
|---|---|---|---|
| `motion.press` | 120 ms | linear | Feedback de toque/ripple contido |
| `motion.closeSheet` | 160 ms | `FastOutLinearInEasing` | Fechar painel/tocar fora/botão Fechar (some descendo +28 dp) |
| `motion.cancelDrag` | 180 ms | mola `NoBouncy`, `MediumLow` | Arraste cancelado volta à posição |
| `motion.openApp` | 240 ms | `EmphasizedDecelerateEasing` | Swipe up confirmado + entrada do app (fade 200 ms com atraso 40 ms, slide +24 dp → 0) |
| `motion.blink` | 4800 ms (evento ~80 ms) | `FastOutSlowInEasing` | Piscar dos olhos ao ouvir/capturar (1 piscada por ciclo, sem loop agressivo) |
| `motion.earTwitch` | 4800 ms (ouvir) / 3400 ms (capturar) | `FastOutSlowInEasing` | Orelhas atentas inclinando ±6–10° uma vez por ciclo |
| `motion.mouth` | 900 ms (capturar) / 800 ms (falar) | `FastOutSlowInEasing`, alternate | Boca em 5 barras (altura 4–11 dp, defasagem ~150 ms); só nas fases ativas |
| `motion.thought` | 1300 ms | `FastOutSlowInEasing` | 3 pontinhos acima dos olhos em transcrição/pensamento (subida 3 dp, defasagem 160 ms) |
| `motion.chipWave` | 900 ms (subida+descida), defasagem 150 ms, escala mín. 0,45 | `FastOutSlowInEasing`, reverse | Mini ondas (3 barras) do selo de estado **só ao ouvir** (aguardando “oi, Lume” e capturando); transcrevendo/pensando/falando e demais estados ficam estáticos. Só com a tela RESUMED e sem “remover animações”; senão, barras na altura base |
| `motion.orbBreath` | 5,2 s (ciclo completo), corpo +3%, halo +16% de raio e +0,12 de alpha | pulso cosseno (fase linear 0..1) | Respiração do corpo/carinha/orelhas e do brilho do Lume, em todas as fases menos `DOWNLOAD`; badge de erro/microfone não escala |
| `motion.ringOuter*` | 6,2 s; alpha 0,18 → 0,50; raio até −3% | idem | Anel externo (1 dp) |
| `motion.ringInner*` | 7,4 s; alpha 0,42 → 0,62; raio até +3%; defasagem 0,5 ciclo | idem | Anel interno (1,5 dp), defasado meio ciclo do externo |
| `motion.ringArc*` | arco de 100°, 16 s por volta, pico de alpha 0,62, traço 2,2 dp, pontas arredondadas | `sweepGradient` com perfil senoidal, rotacionado | Arco de brilho que gira no anel externo (é o que o torna legível como movimento) |
| `motion.bodyWave2*` / `bodyWave3*` / `bodySpinMs` | 2 lobos ±2,2% em 9 s (fase 0); 3 lobos ±1,6% em −13 s (fase 1,3); giro da forma em 40 s | `r·(1+Σ aₖ cos(kθ−ωₖt+φₖ))` sobre o contorno do blob amostrado (160 pontos), `Path` reutilizado | Forma orgânica do corpo: só o corpo ondula/gira; olhos, boca e orelhas não. Vale em qualquer orbe animado (com ou sem anéis); `DOWNLOAD` estático. Só com a tela RESUMED e sem “remover animações”; senão, desenho estático idêntico ao original. Leitura na fase de desenho |
| `motion.backdrop` | deriva A 22000 ms / B 29000 ms (ida e volta), deriva máx. 6% da maior dimensão, respiração +8% de escala | `FastOutSlowInEasing`, reverse | Círculos de brilho (`glowA` topo direito, `glowB` base esquerda) do `LumeBackground`: derivam para dentro da tela e "respiram" em períodos diferentes (nunca sincronizam). Cores/alpha inalterados. Só com a tela RESUMED e sem “remover animações”; senão, desenho estático. Leitura na fase de desenho (sem recomposição) |
| `motion.orbMorph` (opcional, desligado por padrão) | 9000 ms | `FastOutSlowInEasing`, alternate | Morph do blob — **não** usar por padrão (bateria/distração); se ativado, respeitar reduced motion |
| `motion.typing` | 1150 ms | idem | Indicador de digitação na bolha |
| `motion.theme` | 220 ms | `FastOutSlowInEasing` | Troca de tema/aparência (opcional; pode ser corte seco) |

**Reduzir movimento / equilíbrio:** se a escala de animação do sistema estiver em 0 (`LocalMotionDurationScale`/configuração Android), ou quando a tela/painel não estiver visível, as animações da carinha param e o **fallback estático equivalente** é exibido: olhos abertos/fechados/para cima, boca em barras na altura base (5–10 dp, em onda), pontinhos fixos, sobrancelhas e boca triste no erro. Transições de painel usam fade curto (≤ 100 ms). O arraste continua funcional (folha acompanha o dedo), mas o commit vira corte/fade. No estado desligado/baixando/erro/sem permissão não há loop algum; o único gasto contínuo é o progresso real de download. Recomendação: pausar animações quando `Lifecycle` não estiver `RESUMED` e não usar loops em segundo plano/painel fechado.

**Painel:** arraste acompanha o dedo (`progress = clamp(-dy / 220.dp, 0, 1)`, escala 1→0,96, scrim 38%→24%); solta e cancela se < 96 dp e velocidade < 600 dp/s; se passar, `Abrir` é acionado com a sequência da tabela. O gesto começa no handle/área não rolável (handle com alvo de 48 dp) para não disputar com o scroll das mensagens.

## 10. Ícones

- Estilo: linha arredondada, traço 1,8–2 dp, cantos e pontas arredondados, grade 24×24 dp; tamanho visual 20–22 dp em botões, 17–19 dp em avisos/ações, 15–16 dp em status bar.
- Área de toque: 48×48 dp (mesmo que o círculo desenhado tenha 44 dp).
- Conjunto mínimo (implementar como `VectorDrawable`/`ImageVector` locais — hoje o app só tem `Icons.Filled.Settings`/`ArrowBack` do core; **não** adicionar `material-icons-extended`): `settings`, `mic`, `mic_off`, `send`, `arrow_up` (swipe), `stop`, `close`, `delete` (limpar), `arrow_back`, `expand_more`, `check`, `warning`, `sparkle`, `headphones`, `battery`, `lock`, `contrast` (sistema), `sun` (claro), `moon` (escuro).
- Sempre `contentDescription` em pt-BR (ex.: “Configurações”, “Parar escuta”, “Abrir ajustes”, “Alternar tema para Maré”); ícones decorativos vão com `null`.

## 11. Componentes e estados

| Componente | Especificação | Estados / variantes | Compose sugerido |
|---|---|---|---|
| **Button** | altura 52 dp (48 no painel/compacto), raio pill, `labelLarge`, ícone 19 dp opcional, gap 8 dp | `primary` (preenchido `primary`/`on-primary` + brilho), `soft` (`surface` + borda `line-strong`), `warm` (`primary-soft`/`on-primary-soft`), `mute` (texto `muted`, sem borda/fundo — usado em “Fechar” no painel), `disabled` (alpha 0,45), `pressed` (escala 0,98 / escurecer 6%), `foco` (anel `primary` 2 dp) | `Button`/`FilledTonalButton`/`TextButton` customizados com `LumeButtonStyle`; `Modifier.height`, `RoundedCornerShape(50)` |
| **Chip/selo de estado** | altura 30–32 dp, pill, `labelMedium`; ponto 7 dp ou mini ondas 3 barras (as ondas pulsam em onda só ao ouvir: `motion.chipWave`) | Cor única em todos os estados: `primary-soft` (`primaryContainer`) / `on-primary-soft` (`onPrimaryContainer`), a cor do Lume; o estado vai só no texto | `Surface(shape = CircleShape)` + `Row`/`AnimatedContent`; `Modifier.semantics { stateDescription }` |
| **Card** | raio 24–26 dp, padding 14–16 dp, `surface` + borda `line`, sombra `e1` | normal, selecionado (`primary` 1,5 dp + anel suave 3 dp), desabilitado (alpha .5) | `Surface(shape = RoundedCornerShape(26.dp), color = surface, border = BorderStroke(1.dp, line))` |
| **Aviso (Notice)** | raio 20 dp, padding 10–14 dp, ícone 19 dp, ação em texto `labelMedium` com alvo 44 dp; copy de erro objetiva (seção 11b) | `warning` (`warning-soft`/`on-warning-soft`), `error` (`error-soft`/...), `success` (`success-soft`) | `Surface` + `Row`; ação `TextButton(contentPadding = PaddingValues(8.dp))` com `minimumInteractiveComponentSize()` |
| **Switch** | trilho 48×28 dp, polegar 22 dp, ligado `primary`, desligado `line-strong` | on/off/disabled; área de toque ≥ 48 dp pela linha inteira | `Switch(colors = SwitchDefaults.colors(...))`; ou custom `Canvas` |
| **Campo de texto** | preenchido `surface`, raio 18 dp, padding 11/14 dp, altura mín. 48 dp; rótulo acima `labelSmall`/muted; ajuda 11,5 sp | default, focado (borda 1,5 dp `primary` + rótulo primary), erro (borda `error`, ajuda `on-error-soft`), preenchido, multiline | `BasicTextField` em `Surface`/`OutlinedTextField` com `shape = RoundedCornerShape(18.dp)` e cores do tema; preservar teclado/IME do app |
| **Segmented (aparência)** | trilho `surface2` raio pill, padding 3 dp, botões 42 dp de altura, selecionado `primary-soft`/`on-primary-soft` + borda suave | Sistema / Claro / Escuro; foco/teclado | `SingleChoiceSegmentedButtonRow` custom ou `Row` + `Surface` selecionável; semântica `selectableGroup` |
| **Cartão de tema** | grade 2 colunas, cartão raio 20 dp, padding 8 dp, preview 36 dp com split claro/escuro e mini orbe, nome + 3 bolinhas; selecionado = borda `primary` 1,5 dp + anel 3 dp + selo `check` | padrão, selecionado, foco; indicar seleção também por semântica/`check` | `Surface(selectable)` + `LumeThemePreview(themeId)` |
| **Orbe** | ver seção 4; `Canvas`/`Box` com `Brush.radialGradient` e `RoundedCornerShape`/`GenericShape`; **carinha sempre presente** (olhos, sobrancelhas, boca em arco/reta/franzida ou barras, pontinhos), orelhas quando disponível (`ears`, regra na seção 4), anéis com variação sutil de raio/alpha; animações opcionais por estado com fallback estático | idle, download(progresso), listen, capture, transcribe, think, speak, error, denied; todas com expressão própria | `LumeOrb(state, size, progress, ears)`; animações via `rememberInfiniteTransition`, desligadas com reduced motion |
| **Bolha de conversa** | `bodyLarge` 14–14,5 sp, padding 12×16 dp; usuário `primary`/`on-primary`, cantos 24/24/8/24; assistente `surface` + borda + cantos 24/24/24/8; rótulo `labelSmall` acima; avatar mini 14 dp | usuário, assistente completa, streaming (pontos), interrompida/incompleta (texto de estado) | `Row`/`Column` + `Surface`; `animateContentSize` para streaming |
| **Fala intermediária** (`LumeInterimBubble`, ADR 0030) | à esquerda, até 85% da largura; `surfaceContainer` sem borda, cantos 24/24/24/8 (`bubbleAssistant`), `bodyMedium` em `onBackground`, padding 8×16 dp; rótulo “Lume · enquanto trabalha” (`labelSmall`/muted) com avatar mini 14 dp; mais discreta que a resposta final | frase de espera, “Tentando de novo…”, preâmbulo antes de ferramenta, pergunta de confirmação, aviso falado | `Box(fillMaxWidth(0.85f))` + `Surface`; `animateContentSize` |
| **Cartão de ações** (`LumeActionCard`, ADR 0030) | largura toda, `surface` + borda `line`, raio 18 dp (`shapes.md`), padding 12×16 dp, gap 8 dp; cabeçalho `overline`/muted com `Sparkle` 14 dp em `primary` (“Ação do Lume”/“Ações do Lume”); uma linha por chamada: marca circular 24 dp no container do tom + ícone 14 dp, descrição `bodyMedium` e estado `bodySmall` na cor do tom | executando (`PRIMARY`, pontinhos), executado/desbloqueado (`SUCCESS`, `Check`), aguardando confirmação (`WARNING`, `Mic`), aguardando desbloqueio (`WARNING`, `Lock`), recusado/não autorizado/interrompido (`NEUTRAL`, `Close`, texto muted), falhou/tempo esgotado (`ERROR`, `Warning`); leitor de tela: “descrição” + `stateDescription` | `Surface` + `Column`; `semantics(mergeDescendants) { stateDescription }`; nunca mostra JSON, argumentos crus nem resultado |
| **Composer** | altura 52 dp, raio 26 dp, `surface` + borda `line`, placeholder `muted`; botão enviar 42 dp em `primary`/`on-primary` (desabilitado `surface2`/`muted`); um só botão de 42 dp com 4 estados (`LumeComposerButton`, issue #94 / [ADR 0031](../../decisions/0031-interacao-continua-e-modalidade.md)): **Enviar** (seta, `primary`) com texto digitado — vale em qualquer estado e substitui o turno em curso; sem texto, **microfone** (`primary-container`) que começa a captura de um comando falado, **ouvindo** (mini ondas do selo em movimento, `primary`; sem animação, barras paradas) enquanto captura/transcreve/confirma (wake word ou microfone; tocar cancela) e **Parar** (quadrado, `primary-container`) pensando/falando | vazio (microfone), ouvindo, digitando (Enviar), Parar | `LumeComposer(value, onValueChange, placeholder, button, buttonDescription, onButton)` |
| **Cartão sempre ouvindo** | `surface` raio 24, ícone em quadrado 38 dp `primary-soft`, título `titleSmall`, sub `bodySmall`, Switch à direita | desligado, ligado, com aviso de bateria abaixo | `Surface` + `Row`; manter `Switch` com área de toque |
| **Painel do assistente** | folha raio 36 dp, fundo `bg`, padding 10/16/12 dp, handle 38×4 dp (`line-strong`), topo com orbe 48 dp + selo + subtítulo; conteúdo varia por estado (ver `lume-v2-especificacao.md`); **sem botões** desde a issue #94 / [ADR 0031](../../decisions/0031-interacao-continua-e-modalidade.md) (antes: Abrir + Fechar): tocar fora/voltar fecha e cala a fala, arrastar para cima abre o app | escutando, transcrevendo, pensando, falando, erro; arrastando; fechando | `AssistActivity`: `Box` com scrim clicável + `Surface`/`AnimatedVisibility`; adicionar `Modifier.pointerInput` para arraste vertical e `graphicsLayer` para escala/translação; semântica de botões/ações |
| **Snackbar/feedback** | raio 18 dp, `success-soft`/`on-success-soft` ou `error-soft`/`on-error-soft`, ícone check/alerta | sucesso, erro | `Surface` inline abaixo do formulário (já usado hoje como texto) |
| **Tela de Configurações** | cabeçalho 56 dp (voltar 44 dp + título 23 sp + kicker); rolagem com seções `labelSmall`; cartões conforme acima; sem “Salvar” na seção Aparência (aplica na hora); “Salvar”/“Testar conexão” na seção Conexão | Aparência, Sistema/Escuta, Conexão LLM | `LazyColumn`/`Column.verticalScroll`; reaproveitar estado atual de `SettingsScreen` |

## 11b. Copy de erro (clara e adulta)

Regra: **sem interjeições informais, exclamações, emojis, diminutivos ou linguagem fofa** em erros. Estrutura: o que aconteceu (título curto) → por que/o que fazer (instrução útil) → ação (um CTA claro, quando couber). A carinha pode expressar abatimento/erro, mas o texto é objetivo e adulto. Os mockups usam a **Variante A**; alternativas B/C estão em `lume-v2-especificacao.md` (seção 2b) para o usuário escolher.

Exemplos (Variante A, usada nos mockups):
- Falha ao carregar modelos (principal): título **“Escuta indisponível”**; cartão **“Não foi possível carregar os modelos de voz”** + “Verifique a conexão com a internet e tente novamente.”; CTA **“Tentar novamente”**.
- Falha de LLM/rede (painel): selo **“Não consegui responder”**, sub “A resposta não foi concluída.”; cartão **“Não consegui falar com o assistente”** + “Verifique a conexão ou as configurações no app. Feche e chame novamente para tentar.”; ações Abrir/Fechar.
- Falha de áudio/STT (painel/principal, variante de copy): **“Não deu para entender o áudio”** + “Tente novamente em um lugar mais silencioso ou fale mais perto do microfone.”
- Microfone negado: chip **“Microfone bloqueado”**; título **“Permissão de microfone necessária”** + “O assistente precisa do microfone para ouvir. Você ainda pode digitar ou abrir os ajustes do app.”; ação “Abrir ajustes”.
- Evitar: “Algo deu errado” sem instrução, exclamações, emojis, diminutivos ou cacoetes. A mensagem deve dizer o que houve e o que fazer.

## 12. Acessibilidade e verificação

- Contraste: todos os pares de texto/fundo e texto/fundo tonal passam ≥ 4,5:1 nos 8 temas/modos (tabela na seção 3); foco usa `primary` e há formas/símbolos além de cor.
- Toque: botões ≥ 48 dp; ícones 44 dp visuais com alvo 48 dp; Switch e linhas inteiras clicáveis; cartões de tema são selecionáveis por inteiro.
- Fonte: suportar `fontScale` até 2× nas telas principais (layout em coluna/scroll, sem alturas fixas em textos); evitar textos menores que 11 sp.
- Movimento: respeitar escala de animação 0 do sistema; nada pisca mais de 3×/s; transições de painel ≤ 240 ms.
- Tela bloqueada: painel mostra só a troca da invocação; “Abrir” pede desbloqueio; nada de histórico/configurações/API key.
- Leitores de tela: título e subtítulo do estado como uma única região anunciada; selo com `stateDescription`; painel sem botões (issue #94): o scrim é um botão “Fechar o painel” e o handle/cabeçalho tem as ações customizadas “Abrir o app” (equivale ao swipe) e “Fechar o painel”. Botão do composer com descrição por estado: “Enviar”, “Falar um comando”, “Ouvindo. Toque para cancelar”, “Parar a resposta”.

## 13. Decisões (resolvidas em 22/12/2026)

Todas aprovadas: Nunito empacotada; Creme + Seguir o sistema como padrão; os 4 temas; aplicação imediata; ícones locais; chaves `theme_id`/`appearance_mode`; copy Variante A; carinha em todos os estados com movimento comedido e fallback estático; escopo só UI/preferências. Lista original abaixo como histórico.


1. **Fonte:** empacotar Nunito (≈200–400 KB) para fidelidade arredondada ou aceitar Roboto do sistema (mais leve)?
2. **Tema padrão:** Creme; e manter “Seguir o sistema” como modo padrão?
3. **Paleta:** aprovar os 4 temas (Creme, Maré, Lavanda, Floresta) e seus nomes ou trocar/remover algum?
4. **Aplicação imediata:** tema e aparência aplicam na hora sem botão “Salvar” (como nos mockups)? O “Salvar configurações” continua apenas na seção de voz/conexão.
5. **Ícones:** aprovar os ~19 ícones vetoriais próprios (sem `material-icons-extended`).
6. **Persistência:** chaves `theme_id` e `appearance_mode` no DataStore existente; migração sem impacto (padrão Creme/Sistema).
7. **Copy de erro:** escolher a variante de texto dos erros (A clara/direta — usada nos mockups; B curta/minimal; C mais técnica — ver `lume-v2-especificacao.md`).
8. **Movimento da carinha:** confirmar o equilíbrio proposto (carinha em todos os estados, loops sutis só nas fases ativas, estados passivos estáticos, sem pulsos/morph contínuos, fallback estático em “remover animações”) ou se prefere uma preferência “Animações do Lume” (completa/reduzida/desligada).
9. **Escopo:** confirmar que é só UI/UX e preferências locais, sem mudar o pipeline de voz/LLM.
