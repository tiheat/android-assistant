# ADR 0009 — Design: direção Lume e Lume v2

- **Status:** aprovada (decisões do usuário em 22/12/2026) e implementada no
  [PR #23](https://github.com/tiheat/lume-android-assistant/pull/23) (mergeado em `b902890`);
  validação no Galaxy A32 `pendente`.
- **Registrado em:** 22/12/2026; atualizado em 22/12/2026 com a aprovação e a implementação.
- **Evidências:** especificação versionada em [docs/design/lume-v2/](../design/lume-v2/README.md)
  ([design-system.md](../design/lume-v2/design-system.md),
  [lume-v2-especificacao.md](../design/lume-v2/lume-v2-especificacao.md), mockups HTML/WebP);
  implementação em `app/src/main/java/com/tiago/androidassistant/ui/designsystem/`; prints em
  [docs/design/lume-v2/previews/](../design/lume-v2/previews/); testes
  [LumeThemeTest](../../app/src/test/java/com/tiago/androidassistant/ui/designsystem/LumeThemeTest.kt),
  [PanelGesturePolicyTest](../../app/src/test/java/com/tiago/androidassistant/ui/designsystem/PanelGesturePolicyTest.kt),
  [AssistantPresentationTest](../../app/src/test/java/com/tiago/androidassistant/ui/assistant/AssistantPresentationTest.kt),
  [PanelFallbackPolicyTest](../../app/src/test/java/com/tiago/androidassistant/ui/settings/PanelFallbackPolicyTest.kt),
  [SettingsRepositoryTest](../../app/src/test/java/com/tiago/androidassistant/data/SettingsRepositoryTest.kt) e
  [LumeSemanticsDeviceTest](../../app/src/androidTest/java/com/tiago/androidassistant/ui/LumeSemanticsDeviceTest.kt).

## Contexto

O app nasceu com UI funcional (Material 3, cores Teal/Sand, telas simples). O usuário pediu uma
direção visual própria e participou das decisões de design. A rodada 1 comparou três direções —
**Silêncio**, **Estação** e **Lume** — e o usuário escolheu **Lume**. As rodadas 2 e 3 refinaram a
proposta para **Lume v2**, com Design System formalizado, temas/aparência e ajustes no painel e nas
mensagens de erro. Em 22/12/2026 o usuário aprovou a especificação (snapshot versionado em
`docs/design/lume-v2/`; a pasta local `docs/design-proposals/` continua fora do repositório).

## Decisão (aprovada)

1. **Direção Lume v2** com Design System próprio (`com.tiago.androidassistant.ui.designsystem`):
   `LumeThemeId`, `AppearanceMode`, `LumeColors` (+ `LumeOrbColors`), `LumeTypography`,
   `LumeSpacing`, `LumeRadii`, `LumeSizes`, `LumeShapes`, `LumeMotion`/`LumeAnimations`,
   `LumeTheme` + `AppTheme.*`, componentes e o orbe/carinha. Silêncio, Estação e Lume v1 ficam como
   histórico (fora do repositório).
2. **Temas:** **Creme** (padrão), **Maré**, **Lavanda** e **Floresta**, cada um claro/escuro; contraste
   AA verificado (teste `LumeThemeTest` recalcula os pares de texto nos 8 temas/modos).
3. **Modo de aparência:** **Seguir o sistema** (padrão) / Claro / Escuro, independente do tema.
4. **Aplicação imediata e persistida:** `theme_id` e `appearance_mode` no DataStore
   (`SettingsRepository`, interface `AppearancePreference`); app e `AssistActivity` leem o mesmo
   tema; seção **Aparência** no topo de Configurações (segmented + 4 cartões de tema com prévia
   clara/escura + prévia), sem “Salvar”.
5. **Topo da tela inicial:** removidos o título “Assistente” e a bolinha de status (redundantes);
   ficam “Limpar” (com conversa) e a engrenagem.
6. **Copy de erro — Variante A** (clara e direta) em telas, painel e strings, sem “Ops”,
   interjeições, exclamações, emoji ou linguagem fofa; CTAs “Tentar novamente”, “Abrir ajustes”,
   “Abrir configurações”. Erro de sessão: “Escuta indisponível” + “Não foi possível carregar os
   modelos de voz” (ou “Não foi possível abrir o microfone”) + instrução + detalhe técnico.
7. **Carinha em todos os estados** (desligado, baixando, ouvindo, capturando, transcrevendo,
   pensando, falando, erro, sem permissão; e os 5 do painel) com movimento comedido só nas fases
   ativas, passivos estáticos, sem pulsos de anéis nem morph, fallback estático com “remover
   animações” e fora de primeiro plano (`RESUMED`).
8. **Painel:** (atualizado pelo [ADR 0031](0031-interacao-continua-e-modalidade.md): sem botões desde a issue #94, só gestos e ações do TalkBack) só **Abrir** (primário) e **Fechar** (mute); removidos “Cancelar” e “Falar de novo”;
   erro sem retry. Fechar e toque fora param a fala/cancelam o turno e fecham (160 ms); arrastar
   para cima no handle/cabeçalho abre o app (folha segue o dedo, `progress = dy/220 dp`, escala
   1→0,96, scrim 38%→24%; abre com ≥ **96 dp** ou ≥ **600 dp/s**; saída 220 ms; app entra em
   240 ms com fade + slide de 24 dp; abaixo do limite volta com mola sem quique). Abrir encerra a
   invocação e pede desbloqueio se preciso. Privacidade: só a troca da invocação atual.
9. **Fonte Nunito empacotada** (variável, SIL OFL 1.1, licença em
   `app/src/main/assets/licenses/OFL-1.1-Nunito.txt`) com fallback do sistema.
10. **Ícones:** 19 vetoriais locais (`LumeIcons`), sem `material-icons-extended`.
11. **Escopo:** UI/UX + preferências locais; pipeline de voz/LLM/STT/TTS inalterado.

### Entregue junto (revisão geral do repositório)

- **P2-9:** seção “Abrir o painel sem ser o assistente padrão” em Configurações com o estado de
  “Notificações em tela cheia” (`USE_FULL_SCREEN_INTENT`, Android 14+) e “Aparecer sobre outros
  apps” (`SYSTEM_ALERT_WINDOW`, só até o Android 14) e atalhos para os ajustes; o caminho
  recomendado continua sendo o assistente padrão e nada é pedido automaticamente.
- **P2-10:** estado anunciado como `liveRegion = Polite` (tela e painel); scrim do painel com
  `Role.Button` e rótulo “Fechar o painel”; folha consome toques sem semântica própria; ação
  acessível “Abrir o app” equivalente ao swipe; teste instrumentado `LumeSemanticsDeviceTest`.
- **P2-11:** camada do DS criada, telas migradas, baseline do guardrail vazia e `@Preview`s.

### Cor única do Lume (aprovada em 23/12/2026, `fix/lume-color`)

O Lume mudava de cor por fase (`process` na transcrição/pensamento era a família `secondary` do tema:
lilás/salmão/rosa, destoando da marca). Decisão do usuário: **o Lume mantém sempre a mesma cor para o
tema**, independentemente do estado. Implementação: `LumeOrbColors` passa a ter só `lumeA/lumeB`
(gradiente antes chamado `listen`, família `primary`) + `foreground`/`face`; `LumeOrb`,
`LumeStatusChip` (sempre `primaryContainer`) e `LumeProgressBar` (`lumeB`) não escolhem cor por fase;
erro/sem permissão ficam na cor do tema e usam expressão + selo de alerta/microfone cortado (decisão do usuário, 23/12/2026: “cor do tema” também para o selo pequeno “!”/microfone cortado, que usa `orb.lumeB` em ícone e borda sobre `surface`, não `error`; o estado vai pela forma do ícone). Teste:
`LumeThemeTest` (cor idêntica em todas as fases, temas e modos). Design:
[design-system.md](../design/lume-v2/design-system.md#4-orbe-e-estados). Previews (capturas reais; mocks com os
tokens): [previews/lume-cor-fixa/](../design/lume-v2/previews/lume-cor-fixa/) (capturas reais do emulador) e `previews/lume-cor-fixa-*-mock.png` (mocks). Validação no A32: `pendente`.

### Contraste abaixo do mínimo aceito pelo usuário (22/12/2026)

O usuário decidiu **manter os tokens aprovados** mesmo sem atingir o contraste mínimo nestes
pares, medidos no `LumeThemeTest`:

- **`outlineStrong`** (borda de controles e trilho do switch desligado): **1,6–2,4:1** contra
  `background`/`surface` nos 8 temas/modos, abaixo dos 3:1 para elementos não textuais (WCAG
  1.4.11). O estado do controle também aparece pela posição do polegar, pelo rótulo e pelo
  preenchimento.
- **`onPrimary` sobre `tertiary`**: **4,09:1** no Creme claro, abaixo dos 4,5:1 para texto normal.
  O app não desenha texto sobre `tertiary` preenchido (só o `ColorScheme` M3 deriva `onTertiary`).

Os tokens não foram alterados. O teste trava o que é exigido (texto AA nos pares de texto, 3:1
nas cores de ação/estado, `onPrimary` ≥ 3:1 sobre `tertiary`) e não cobra 3:1 de
`outlineStrong`. Rever só se o usuário pedir.

## Alternativas e consequências

- **Silêncio (minimalista) e Estação (console técnico):** não escolhidas na rodada 1.
- **Copy B/C** e **carinha 100% estática / preferência “Animações do Lume”:** não escolhidas; a
  preferência fica como opção futura se o movimento distrair no uso real.
- **Custo:** 4 temas × 2 modos + painel; mitigado por tokens únicos, paleta gerada do HTML aprovado
  e catálogo de previews por tema/modo.
- **Riscos a validar no A32:** painel sobre tela bloqueada/desbloqueio após o swipe, conflito entre
  swipe e scroll das mensagens (o arraste só começa no topo da folha), distração/bateria da carinha
  animada.
- **Integração pós-merge:** as seções **Voz** (PR #10, TTS LiteLLM) e **Transcrição da fala**
  (PR #12, STT LiteLLM) usam o padrão de Configurações do DS (`LumeSettingsSection` + `LumeCard`,
  `LumeSegmented`, `LumeOptionList`, `LumeTextField`); ver
  [docs/design/lume-v2/README.md](../design/lume-v2/README.md#configurações-extensíveis). A
  seção Voz já foi portada no branch do PR #10 (aberto, [ADR 0006](0006-tts.md)); a do PR #12
  segue pendente.

## Pendências

- Validação no Galaxy A32 (roteiro no PR #23): temas/modo, carinha e animações, painel
  (Abrir/Fechar/toque fora/swipe) inclusive com a tela bloqueada.
- Merge do PR #10 (seção Voz já portada para o DS no branch) e rebase/porte do PR #12.
- Wake word: decidido “oi, Lume” (experimental) na issue #90 ([ADR 0027](0027-wake-word-oi-lume-microwakeword.md)); selo **Experimental** ao lado de “Ouvindo “oi, Lume”” ([docs/design/README.md](../design/README.md#wake-word-experimental)).

## Atualização — mini ondas do selo (25/12/2026, `feat/animate-listening-icon`)

O ícone de 3 barras do selo de estado agora pulsa em onda **só ao ouvir** (aguardando a wake word e capturando o comando): token `motion.chipWave` (900 ms, defasagem 150 ms, escala mín. 0,45; [design-system.md](lume-v2/design-system.md)). Transcrevendo/pensando/falando e estados passivos ficam estáticos. Só com a tela RESUMED e sem “remover animações”; leitura do `State` na fase de desenho (sem recomposição). Teste: `AssistantPresentationTest` (`wavesMoving`). Validação em movimento no A32 `verificar`.

## Links

- [docs/design/lume-v2/README.md](../design/lume-v2/README.md) — especificação aprovada e mapa da implementação
- [docs/design/README.md](../design/README.md) — fluxo de design e guardrails
- [ADR 0004 — wake word](0004-wake-word.md)
- [ADR 0008 — assistente, painel e continuidade](0008-assistente-painel-continuidade.md)
- [ADR 0010 — guardrails do Design System](0010-design-system-guardrails.md)
- [PR #7 — guardrails de Design System e documentação de design](https://github.com/tiheat/lume-android-assistant/pull/7)
- [PR #23 — Lume v2 + Design System](https://github.com/tiheat/lume-android-assistant/pull/23)

## Atualização — círculos de fundo animados (26/12/2026, `feat/animar-circulos-fundo`)

Os dois brilhos circulares do `LumeBackground` (`glowA` no topo direito, `glowB` na base esquerda) passam a derivar devagar para dentro da tela e a "respirar" (escala), em períodos diferentes (22 s e 29 s, ida e volta, `FastOutSlowInEasing`), para nunca sincronizarem. Tokens novos em `LumeMotion`: `backdropDriftAMs`, `backdropDriftBMs`, `backdropDriftFraction` (6% da maior dimensão) e `backdropBreathScale` (+8%); detalhes em [design-system.md](lume-v2/design-system.md). Vale em todas as telas que usam `LumeBackground` (principal/ouvindo, painel, Configurações). Leve: o valor animado é lido só na fase de desenho (sem recomposição), os brushes ficam em cache por tamanho/tema e a animação só roda com a tela RESUMED e sem "remover animações" (`rememberAmbientMotionEnabled`); caso contrário o desenho é o estático de antes. Alpha e cores dos glows não mudam (legibilidade/contraste intactos). Previews: `backdrop` (estático) e `backdrop-motion` no `LumePreviewCatalog`. Consumo de bateria em movimento contínuo e validação no A32 `verificar`.

## Atualização — Lume (orbe) e anéis animados (26/12/2026, issue #82, PR #74)

Por pedido do usuário, **substitui a regra anterior de "anéis estáticos, sem pulsos"**: o corpo/halo do Lume respiram e os dois anéis variam de raio e alpha de forma defasada. (Primeira versão, a37d37a: variações de ±2,5–3,5% e alpha até −35%.) Mesmas salvaguardas do fundo: só RESUMED e sem "remover animações" (`rememberAmbientMotionEnabled`), leitura na fase de desenho, fallback estático idêntico ao anterior. Ver [design-system.md](lume-v2/design-system.md). Bateria/uso contínuo e validação no A32 `verificar`.

### Revisão — opção A "Equilibrada" escolhida e aprovada pelo usuário (26/12/2026, issue #82, PR #74)

O anel externo da primeira versão ficou quase imperceptível e o usuário pediu movimento orgânico no corpo. Foram propostas 3 opções num protótipo interativo ([proposta](../design/proposta-movimento-lume.md)); o usuário **aprovou a A**, que substitui os parâmetros acima: anel externo alpha 0,18→0,50, raio −3%, 6,2 s, mais **arco de brilho de 100° girando em 16 s** (pico 0,62, traço 2,2 dp); anel interno alpha 0,42→0,62, raio +3%, 7,4 s, defasado 0,5; corpo/halo respiram +3% (5,2 s), halo +16% de raio e +0,12 de alpha; **forma orgânica do corpo**: ondas de 2 lobos ±2,2% (9 s, fase 0) e 3 lobos ±1,6% (−13 s, fase 1,3) mais giro lento em 40 s (só o corpo; carinha/orelhas não ondulam nem giram). Tokens `LumeMotion`: `orbBreath*`, `ringOuter*`, `ringInner*`, `ringArc*`, `bodyWave2*/3*`, `bodySpinMs`. Implementação na fase de desenho: 7 fases lineares 0..1 num único `rememberInfiniteTransition`, contorno de 160 pontos num `Path` reutilizado e `sweepGradient` rotacionado no arco; fallback estático idêntico ao original (remover animações/segundo plano); `DOWNLOAD` estático. Teste JVM `LumeOrbMotionOptionATest`. Bateria/uso contínuo e validação no A32 `verificar`.
