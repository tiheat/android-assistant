# ADR 0010 — Design System: tokens, guardrails e previews

- **Status:** aprovada (guardrails mergeados no PR #7); implementação do DS e migração de todas as
  telas mergeadas no [PR #23](https://github.com/tiheat/lume-android-assistant/pull/23) (`b902890`), com
  a baseline legada **vazia**
- **Registrado em:** 22/12/2026
- **Evidências:** [AGENTS.md](../../AGENTS.md), [docs/design/README.md](../design/README.md),
  [DesignSystemGuardrail.kt](../../app/src/test/java/com/tiago/androidassistant/designguard/DesignSystemGuardrail.kt),
  [DesignSystemGuardrailTest.kt](../../app/src/test/java/com/tiago/androidassistant/designguard/DesignSystemGuardrailTest.kt),
  [config/design-system-baseline.txt](../../config/design-system-baseline.txt),
  [.github/pull_request_template.md](../../.github/pull_request_template.md),
  [.github/workflows/design-guardrails.yml](../../.github/workflows/design-guardrails.yml),
  [PR #7](https://github.com/tiheat/lume-android-assistant/pull/7)

## Contexto

As telas atuais foram escritas antes do Design System e usam `MaterialTheme.*`, `.dp`/`.sp` e
algumas cores cruas. Antes de implementar o Lume v2 e migrar as telas, era preciso impedir que
código novo continuasse espalhando valores hardcoded e garantir que PRs de tela mostrassem o
resultado visual para revisão.

## Decisão

- **Regra obrigatória no `AGENTS.md`:** todo o app usa somente tokens e componentes do Design
  System. É proibido usar cores, tipografia, espaçamentos/tamanhos, raios/formas ou movimento
  hardcoded fora da camada `com.tiago.androidassistant.ui.designsystem`
  (`app/src/main/java/com/tiago/androidassistant/ui/designsystem/`). Tokens crus (`Color(0x...)`,
  `Color.*`, `.dp`/`.sp`, `TextStyle`/`FontFamily`/`FontWeight`, `RoundedCornerShape`/`CircleShape`,
  `tween`/`spring`/`Easing`, `darkColorScheme`/`lightColorScheme`, `MaterialTheme(...)`) só existem
  nessa camada; telas usam `AppTheme.colors`, `AppTheme.typography`, `AppTheme.spacing`,
  `AppTheme.shapes`, `AppTheme.motion` e nunca `MaterialTheme.colorScheme`/`typography`/`shapes`
  diretamente.
- **Linter/guardrail automatizado:** `DesignSystemGuardrailTest` + `DesignSystemGuardrail`
  escaneiam `app/src/main/java` (ignorando comentários, strings e imports) e falham em usos
  hardcoded fora de `ui/designsystem`. Regras: `color-literal`, `color-static`,
  `dimension-literal`, `typography`, `shape`, `motion`, `material-theme-direct` e
  `theme-construction` (tabela detalhada em [docs/design/README.md](../design/README.md)).
- **Baseline legada temporária:** `config/design-system-baseline.txt` é allowlist **apenas** das
  telas/tema legados em migração — `AssistantScreen.kt`, `SettingsScreen.kt`,
  `AssistantRoleSection.kt`, `BatteryOptimization.kt`, `AssistActivity.kt` e
  `ui/theme/{Color,Theme,Type}.kt` — com contagem máxima por regra/arquivo. Uso novo em arquivo
  legado acima da contagem ou em arquivo novo falha; entrada desatualizada (contagem menor que a
  baseline) também falha para forçar a redução ao migrar; **nunca aumentar uma contagem** para
  acomodar código novo.
- **Integração:** `mise run design-check` roda só o guardrail; o `mise run check` roda
  `testDebugUnitTest` (inclui o guardrail) + `assembleDebug` + `lintDebug`; o workflow
  `.github/workflows/design-guardrails.yml` roda `mise run design-check` em `pull_request` para
  `main`, `push` só na `main` e `workflow_dispatch` (ver [ADR 0011](0011-ci-e-fluxo-pr.md)).
- **Previews e prints em PR de tela:** PRs/MRs que alteram telas (layout, componentes, tema,
  estados visuais) precisam incluir **prints das previews do Compose** no corpo do PR, usando o
  template `.github/pull_request_template.md`; adicionar/atualizar `@Preview` com tokens do DS e
  dados de exemplo, cobrindo claro/escuro ou estados relevantes quando aplicável; se não altera
  tela, marcar que não se aplica. O fluxo de design e as convenções ficam em
  [docs/design/README.md](../design/README.md); toda decisão de design (novos tokens/componentes,
  mudanças de layout/estados) deve ser documentada lá ou em documento referenciado e linkada no
  PR.
- **Validação na entrega (PR #7):** 12 testes do guardrail; `mise run check` BUILD SUCCESSFUL
  local; verificado manualmente que um arquivo novo com `Color(0xFF000000)` e `16.dp` falha no
  `mise run design-check`; YAML do workflow validado.

## Alternativas e consequências

- **Baseline em vez de migração imediata:** permitiu mergear o guardrail antes de redesenhar as
  telas; o custo é uma allowlist temporária que deve ser reduzida/zerada conforme a migração para o
  Lume v2 (o CI falha se a baseline ficar desatualizada).
- **Sem `material-icons-extended`:** o Lume v2 usa 19 ícones vetoriais locais (`LumeIcons`).
- **Estado no PR #23:** a camada `ui/designsystem` existe (tokens, `LumeTheme`/`AppTheme`,
  componentes, orbe, painel); `AssistantScreen`, `SettingsScreen`, `AssistantRoleSection`,
  `BatteryOptimization` e `AssistActivity` foram migrados, o `ui/theme` legado foi removido e
  `config/design-system-baseline.txt` ficou sem entradas (`mise run design-check` verde). As
  `@Preview`s chamam o `LumePreviewCatalog`; sem Android Studio, a `DesignPreviewActivity` (só
  debug) renderiza o catálogo para os prints do PR ([docs/design/README.md](../design/README.md)).
  Detalhes do design no [ADR 0009](0009-design-lume-v2.md).
- **Contraste no teste de tokens:** `LumeThemeTest` cobra AA nos pares de texto, 3:1 nas cores de
  ação/estado e `onPrimary` ≥ 3:1 sobre `tertiary`; não cobra 3:1 de `outlineStrong`, por decisão do
  usuário de manter os tokens aprovados ([ADR 0009](0009-design-lume-v2.md)).

## Links

- [AGENTS.md — Design System](../../AGENTS.md)
- [docs/design/README.md](../design/README.md)
- [PR #7 — guardrails de tokens, previews e documentação](https://github.com/tiheat/lume-android-assistant/pull/7)
- [ADR 0009 — Design: direção Lume e Lume v2](0009-design-lume-v2.md)
