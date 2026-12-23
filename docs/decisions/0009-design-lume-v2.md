# ADR 0009 — Design: direção Lume e Lume v2

- **Status:** aprovada (design aprovado em 22/12/2026; implementação em andamento em sessão
  própria, ainda fora da `main` — `verificar` PR/merge)
- **Registrado em:** 22/12/2026
- **Evidências:** propostas locais `docs/design-proposals/comparacao.md` e
  `docs/design-proposals/04-lume-v2/` (`lume-v2-especificacao.md`, `design-system.md`,
  `lume-v2.html`, `design-system.html`, 35 prévias WebP) — **não versionadas na `main` em
  22/12/2026; `verificar` quando entrarem em PR próprio**; [docs/design/README.md](../design/README.md);
  decisão do usuário de 22/12/2026.
- **Código atual na `main` (`0ea5b16`):** ainda usa `ui/theme` legado (`AndroidAssistantTheme` com
  Teal/Sand e Material 3 padrão) e o painel com os botões atuais; o Design System Lume ainda não
  foi implementado (o diretório `ui/designsystem` só aparece nos testes do guardrail).

## Contexto

O app nasceu com UI funcional (Material 3, cores Teal/Sand, telas simples). O usuário pediu uma
direção visual própria e participou das decisões de design. A rodada 1 comparou três direções —
**Silêncio**, **Estação** e **Lume** — e o usuário escolheu **Lume**. As rodadas 2 e 3 refinaram a
proposta para **Lume v2**, com Design System formalizado, temas/aparência, ajustes no painel e
mensagens de erro claras.

## Decisão aprovada (22/12/2026)

- **Direção visual:** **Lume v2**, com a "carinha" expressiva do Lume, formas orgânicas, cantos
  generosos e movimento comedido. `01-silencio.html`, `02-estacao.html` e `03-lume.html`
  permanecem como histórico/arquivo (o v2 substitui o Lume v1).
- **Temas e modo de aparecimento:** 4 temas — **Creme (padrão)**, **Maré**, **Lavanda** e
  **Floresta** — cada um com **claro/escuro**. Modo de aparência: **Seguir o sistema (padrão)**,
  **Claro** ou **Escuro**, independente do tema. (Tokens, papéis semânticos e contraste AA estão
  na especificação local `design-system.md`.)
- **Design System Lume:** tokens/componentes do Lume v2 (cores por tema/modo, tipografia,
  espaçamento, raios, elevação, movimento, estados) prontos para `LumeTheme`/`LumeColors` etc.,
  integrados aos guardrails do [ADR 0010](0010-design-system-guardrails.md).
- **Fonte:** **Nunito empacotada** no app (aprovada; não usar só a fonte do sistema).
- **Erros e permissões:** **copy variante A (clara/direta)** — título do que houve + instrução
  útil + ação objetiva, sem "Ops", interjeições informais, exclamações, emoji, diminutivo ou
  linguagem fofa.
- **Carinha e movimento:** carinha do Lume em **todos os estados**, com **movimento comedido por
  fase** (animações sutis só nas fases ativas; passivos estáticos, sem pulsos de anéis/morph
  contínuo) e **fallback estático** em "remover animações".
- **Painel do assistente:** somente **Abrir** (botão primary; encerra a invocação, cancela o turno,
  interrompe a fala/TTS, fecha e abre o app, pedindo desbloqueio se preciso) e **Fechar** (variante
  mute; cancela/para a fala e fecha). **Tocar fora** fecha; **swipe up** abre o app (limites
  **96 dp / 600 dp/s**; área de arraste no handle/cabeçalho/não rolável). Somem "Cancelar" e
  "Falar de novo"; erro no painel não tem retry (orienta abrir o app ou fechar e chamar de novo).
- **Ícones:** **~19 ícones vetoriais locais**, sem `material-icons-extended`.
- **Escopo:** **UI + preferências locais** (tema/modo de aparência e afins), sem alterar o
  pipeline de voz/LLM.
- **Pedido adicional aprovado:** **remover o título "Assistente" e a bolinha do topo da tela
  inicial** (faz parte da implementação do Lume v2).

## Em implementação / pendente (não inventar status)

- **Implementação em andamento em sessão própria**, conforme o usuário; na consulta (22/12/2026)
  não havia PR de implementação aberto na `main` — `verificar` PR/merge/status.
- A implementação deve cobrir: Design System/tokens, 4 temas × claro/escuro, modo
  Sistema/Claro/Escuro e seção Aparência (persistência em DataStore conforme especificação),
  telas principal/Configurações/`AssistActivity`, painel com 2 botões/gestos, copy variante A,
  carinha/movimento com fallback estático, fonte Nunito empacotada, ícones locais e a remoção do
  título "Assistente" + bolinha do topo da tela inicial. Detalhes operacionais da especificação
  (ex.: chaves `theme_id`/`appearance_mode`, tempos exatos de animação) devem ser confirmados no
  PR de implementação — `verificar`.
- A migração das telas deve reduzir/zerar a baseline de `config/design-system-baseline.txt`
  ([ADR 0010](0010-design-system-guardrails.md)); previews/prints e validação no A32 ficam
  pendentes até existir o PR de implementação — `verificar`.
- Documentos em `docs/design-proposals/` continuam sem versionamento na `main` até entrar em PR
  próprio (ou serem substituídos pela implementação) — `verificar`.
- Fora do escopo deste ADR: nome da wake word ([ADR 0004](0004-wake-word.md)) e permissão
  "Aparecer sobre outros apps" ([ADR 0008](0008-assistente-painel-continuidade.md)).

## Alternativas e consequências

- **Silêncio (minimalista/calma) e Estação (console técnico):** não escolhidas na rodada 1;
  arquivadas como referência.
- **Custo de manutenção:** 4 temas × 2 modos + painel; mitigado por tokens únicos e previews por
  tema/modo. Riscos apontados na especificação: comportamento do painel sobre tela
  bloqueada/desbloqueio e conflito entre swipe e scroll das mensagens.
- **Fonte Nunito empacotada:** aumenta o APK e exige licença/atribuição da fonte a conferir na
  implementação — `verificar`.
- **Escopo UI + preferências:** evita misturar a mudança visual com as frentes de voz/LLM
  ([ADRs 0005](0005-stt.md)/[0006](0006-tts.md)), que seguem em PRs próprios.

## Links

- [docs/design/README.md](../design/README.md) — fluxo de design e guardrails
- [ADR 0004 — wake word](0004-wake-word.md)
- [ADR 0008 — assistente, painel e continuidade](0008-assistente-painel-continuidade.md)
- [ADR 0010 — guardrails do Design System](0010-design-system-guardrails.md)
- [PR #7 — guardrails de Design System e documentação de design](https://github.com/tiheat/android-assistant/pull/7)
