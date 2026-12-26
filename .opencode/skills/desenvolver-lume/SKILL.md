---
name: desenvolver-lume
description: Fluxo obrigatório para qualquer bug, feature ou mudança no repositório lume-android-assistant (Lume, tiheat/lume-android-assistant) - issue primeiro, plano/ADR, Design System, testes, validação com mise, PR com template e release. Use sempre que for implementar, corrigir, revisar, validar ou publicar algo neste repositório.
---

# Desenvolver o Lume

Carregue esta skill no início de qualquer trabalho em `lume-android-assistant`. Ela resume o fluxo; as regras vivas estão nos arquivos citados — leia-os em vez de confiar em listas copiadas.

## Passo 0 — Issue primeiro (obrigatório em todo bug/feature)

Antes de codar:

1. Procure duplicadas: `gh issue list -R tiheat/lume-android-assistant --state all --search "<termos>"`.
2. Se não houver, abra a issue com `gh issue create -R tiheat/lume-android-assistant`, contendo: contexto/evidência, comportamento atual e esperado, escopo, critérios de aceite, links (ADR, sessão, validação) e label adequada (`bug`, `enhancement` ou `documentation`).
3. Bugs/features descobertos durante validação ou revisão também viram issue.
4. Branch e PR referenciam a issue (`#N`, `Fixes #N`). Ao mergear/validar, atualize a issue com a evidência e feche quando concluído.
5. Exceção: docs/chore pequenos podem não abrir issue (ou referenciar uma existente). Bug e feature sempre abrem.

## Plano e decisões

- Leia `AGENTS.md`, `docs/decisions/README.md`, `docs/design/README.md` e os docs da área (`docs/sentry.md`, `docs/e2e-roteiro-device.md`, `docs/validacao-manual-aparelho.md`, `docs/stt.md`, `docs/tts-litellm.md`).
- Mudou decisão, plano ou estado: crie/atualize o ADR em `docs/decisions/` e o índice no mesmo PR (status `aprovada`/`validada`/`em andamento`/`pendente`; `verificar` no que ainda não tem evidência). Confira a numeração com PRs abertos antes de criar ADR novo.
- Avalie sempre: privacidade, página da Play Store/Data safety e custo/quota.

## Branch e worktree

- Parta de `origin/main` atualizada (`git fetch origin`), com worktree próprio por tarefa. Não toque em worktrees ou checkout de outras sessões.
- Testes sem LLM real e sem segredos (fakes, `FakeLlmServer`). Prefira emulador próprio; aparelho físico só quando a validação exigir.

## Implementação

- **Design System obrigatório:** só tokens/componentes de `com.tiago.androidassistant.ui.designsystem`; `@Preview` com tokens; documente em `docs/design/`; nunca aumente `config/design-system-baseline.txt`.
- **Testes:** JVM com fakes. E2E com uma categoria por classe (`@Smoke`, `@Full` ou `@DeviceOnly`), ID do cenário e linha no catálogo de `docs/e2e-roteiro-device.md`; `E2eCatalogTest` verde. Fakes entram só pelo `TestHooks`.
- **Telemetria/privacidade:** nunca enviar conteúdo do usuário, URLs ou chaves; passe pelo `SentryScrubber` (ver `docs/sentry.md`).
- Comandos de projeto sempre por `mise run` (veja `mise.toml`).

## Validação

- `mise run design-check`
- `mise run check` (JVM + guardrail + `assembleDebug` + lint + testes dos scripts de release)
- `mise run e2e-smoke` e/ou `mise run release-smoke` conforme o que mudou
- `mise run release-version-test` se mexer em versão ou scripts de release
- O que ainda depende de aparelho, Play ou Sentry fica marcado `verificar` no ADR/issue, com passo reproduzível.

## PR e fechamento

- PR contra `main` com `.github/pull_request_template.md` completo: issue vinculada, prints (ou N/A), checklist do DS, ADR/decisões, Play Store, checks.
- Não faça merge, tag nem release sem pedido explícito. Com CI verde, merge squash; depois atualize/feche a issue com a validação e limpe worktree e branch.

## Release (quando aplicável)

1. PR de versão alterando `version.properties` (`versionName`; `versionCode` é derivado).
2. Merge, tag manual `vX.Y.Z`, aprovação do environment `release`.
3. Acompanhe `.github/workflows/release.yml`: build com R8/minify, upload do mapping ao Sentry, envio do AAB ao internal testing da Play.
4. Confira o Play Console (itens do R8/símbolos, página e Data safety) e valide no aparelho (`docs/validacao-manual-aparelho.md`).
5. Registre a evidência no ADR e na issue.

## Referências vivas

`AGENTS.md`, `docs/decisions/README.md`, `docs/design/README.md`, `docs/e2e-roteiro-device.md`, `docs/sentry.md`, `README.md`, `mise.toml`, `.github/pull_request_template.md`.

Consolidado hoje (confirme nos docs): Design System com guardrail, ADRs em `docs/decisions/`, catálogo e2e com categorias, release automatizado com Sentry e Play internal testing, telemetria sem conteúdo do usuário.
