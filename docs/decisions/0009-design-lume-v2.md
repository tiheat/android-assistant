# ADR 0009 — Design: direção Lume e Lume v2

- **Status:** pendente (aprovação do usuário; nada implementado no app)
- **Registrado em:** 22/12/2026
- **Evidências:** propostas locais `docs/design-proposals/comparacao.md` e
  `docs/design-proposals/04-lume-v2/` (`lume-v2-especificacao.md`, `design-system.md`,
  `lume-v2.html`, `design-system.html`, 35 prévias WebP) — **não versionadas na `main` em
  22/12/2026; `verificar` quando entrarem em PR próprio**; [docs/design/README.md](../design/README.md);
  nota de estado do projeto (22/12/2026).
- **Código atual na `main`:** ainda usa `ui/theme` legado (`AndroidAssistantTheme` com Teal/Sand e
  Material 3 padrão) e o painel com os botões atuais; o Design System Lume ainda não foi
  implementado (o diretório `ui/designsystem` só aparece nos testes do guardrail).

## Contexto

O app nasceu com UI funcional (Material 3, cores Teal/Sand, telas simples). O usuário pediu uma
direção visual própria e participou das decisões de design. A rodada 1 comparou três direções —
**Silêncio**, **Estação** e **Lume** — e o usuário escolheu **Lume**. As rodadas 2 e 3 refinaram a
proposta para **Lume v2**, com Design System formalizado, temas/aparência e ajustes no painel e
nas mensagens de erro. Nenhum código do app foi alterado pelas propostas.

## Decisão proposta (aguardando aprovação)

- **Direção visual:** Lume, com a "carinha" expressiva do assistente, formas orgânicas, cantos
  generosos e movimento comedido. `01-silencio.html`, `02-estacao.html` e `03-lume.html`
  permanecem como histórico/arquivo (o v2 substitui o Lume v1).
- **Design System Lume v2** (especificado em `design-system.md`/`design-system.html`):
  `LumeThemeId { CREME, MARE, LAVANDA, FLORESTA }`, `AppearanceMode { SYSTEM, LIGHT, DARK }`,
  `LumeColors` (inclui `LumeOrbColors`), `LumeSpacing`, `LumeRadii`, `LumeMotion`, `LumeTheme(...)`
  (CompositionLocal + `ColorScheme` M3 derivado), tipografia, ~19 ícones vetoriais locais **sem
  `material-icons-extended`** e componentes/estados.
- **Temas e modo de aparência:** 4 temas — **Creme** (sugerido como padrão; terracota/ameixa/mel;
  `#FBF3EA` claro / `#1B1411` escuro), **Maré** (verde-água/coral/areia; `#F1F7F6` / `#0E1A1D`),
  **Lavanda** (ameixa-violeta/rosa/mel; `#F8F2FA` / `#17111D`) e **Floresta**
  (verde-musgo/ameixa selvagem/argila; `#F3F6EE` / `#11170F`). Modo **Sistema** (sugerido como
  padrão), **Claro** ou **Escuro**, independente do tema. Contraste AA verificado nos 8 pares
  tema/modo (menor valor 4,71:1 em Creme claro, `muted` sobre `surface2`). Seção **Aparência** no
  topo de Configurações (segmented de modo + grade 2×2 de temas + prévia), aplicação imediata sem
  "Salvar" e persistência no DataStore (`theme_id` e `appearance_mode`); `AssistActivity` deve ler o
  mesmo tema/modo.
- **Painel do assistente (Lume v2):** somente **Abrir** (primário; encerra invocação, cancela turno,
  interrompe TTS, fecha e abre o app, pedindo desbloqueio se preciso) e **Fechar** (variante mute;
  cancela/para TTS e fecha). **Tocar fora** = Fechar; **arrastar para cima** = Abrir (limite 96 dp
  ou 600 dp/s; área de arraste no handle/cabeçalho/não rolável; animações especificadas: fechar
  160 ms, swipe/app 220–240 ms, mola sem quique no cancelamento; tudo desligável com "remover
  animações"). Somem "Cancelar" e "Falar de novo"; em erro não há retry no painel (mensagem orienta
  abrir o app ou fechar e chamar de novo). Estados do painel: Escutando, Transcrevendo, Pensando,
  Falando, Erro, todos com os mesmos dois botões.
- **Erros e permissões:** copy clara e adulta, **sem "Ops", interjeições informais, exclamações,
  emoji, diminutivo ou linguagem fofa**. Formato: título do que houve + instrução útil + ação
  objetiva. Variante **A (clara/direta)** é a usada nos mockups e recomendada ("Escuta
  indisponível", "Não foi possível carregar os modelos de voz", "Não consegui falar com o
  assistente", "Permissão de microfone necessária"); variantes B (curta/minimal) e C (mais técnica)
  estão na especificação para escolha.
- **Carinha e movimento:** a carinha do Lume aparece em **todos os estados** (9 da principal, 5 do
  painel, temas), mudando expressão/olhos/boca/orelhas; animações sutis só nas fases ativas
  (piscar/orelhas 4,8 s; boca 0,8–0,9 s; pontinhos 1,3 s), estados passivos 100% estáticos, sem
  pulsos de anéis/morph contínuo, fallback estático em "remover animações". A nota de estado de
  22/12/2026 aponta **revisão em andamento** dessa proposta de carinha animada.
- **Escopo:** somente UI/UX + preferências locais de tema/aparência, sem alterar pipeline de
  voz/LLM (a confirmar se aprovado).

## Alternativas e consequências

- **Silêncio (minimalista/calma) e Estação (console técnico):** não escolhidas na rodada 1;
  arquivadas como referência.
- **Custo de manutenção:** 4 temas × 2 modos + painel; mitigado por tokens únicos e previews por
  tema/modo (8 previews). Riscos apontados na especificação: comportamento do painel sobre tela
  bloqueada/desbloqueio e conflito entre swipe e scroll das mensagens.
- **Dependência de asset de fonte:** empacotar Nunito (arredondada) vs fonte do sistema é decisão
  pendente; até aprovar, o DS pode usar a fonte do sistema.
- **Implementação:** bloqueada pela aprovação; depois de aprovada, a migração reduz a baseline do
  guardrail ([ADR 0010](0010-design-system-guardrails.md)).

## Pontos para o usuário decidir antes de implementar

1. Temas: manter os 4 (Creme, Maré, Lavanda, Floresta) e os nomes? Creme como padrão?
2. Modo padrão: "Seguir o sistema" ou fixar claro/escuro?
3. Aplicação imediata (sem "Salvar") e seção Aparência no topo de Configurações?
4. Fonte: empacotar **Nunito** ou usar a fonte do sistema nesta primeira versão?
5. Painel: confirmar "Abrir"/swipe encerram a invocação, interrompem a fala e abrem o app; erro sem
   retry no painel; tocar fora = Fechar?
6. Gestos: aprovar 96 dp / 600 dp/s, área de arraste no handle/cabeçalho e animações descritas?
7. Copy de erro: Variante A, B ou C? Confirmar remoção total de "Ops"/interjeições/linguagem fofa?
8. Carinha e movimento: carinha em todos os estados com loops sutis só nas fases ativas e fallback
   estático, ou 100% estática / preferência "Animações do Lume"?
9. Ícones: aprovar os ~19 ícones vetoriais locais sem `material-icons-extended`?
10. Escopo: confirmar só UI/preferências, sem mexer no pipeline de voz/LLM, e autorizar a
    implementação?
11. Fora do Lume v2, mas ligado à identidade: manter a wake word "Hey Jarvis" ou adotar uma nova
    (ex.: "Hey Lume")? Ver [ADR 0004](0004-wake-word.md).

## Links

- [docs/design/README.md](../design/README.md) — fluxo de design e guardrails
- [ADR 0004 — wake word](0004-wake-word.md)
- [ADR 0008 — assistente, painel e continuidade](0008-assistente-painel-continuidade.md)
- [ADR 0010 — guardrails do Design System](0010-design-system-guardrails.md)
- [PR #7 — guardrails de Design System e documentação de design](https://github.com/tiheat/android-assistant/pull/7)
