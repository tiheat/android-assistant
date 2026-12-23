# ADR 0013 — Serena e registro de decisões

- **Status:** aprovada
- **Registrado em:** 22/12/2026
- **Evidências:** [.serena/project.yml](../../.serena/project.yml),
  [.serena/.gitignore](../../.serena/.gitignore), [AGENTS.md](../../AGENTS.md),
  [PR #6](https://github.com/tiheat/lume-android-assistant/pull/6), este registro em `docs/decisions/`

## Contexto

O repositório é lido e alterado com apoio de agentes de IA, que precisam de navegação simbólica
em Kotlin e de instruções consistentes. As decisões e o estado do projeto estavam espalhados entre
README, `docs/design/`, `AGENTS.md`, descrições de PRs e notas de sessão (Project knowledge), sem
um log único versionado. O usuário pediu um registro no repositório para que passos, planos e
decisões fiquem documentados.

## Decisão

- **Serena versionado:** `.serena/project.yml` configura o projeto `android-assistant` com LSP
  `kotlin`, encoding UTF-8, workspace `.` e sem caminhos absolutos locais/segredos/dados pessoais
  (PR #6). `.serena/.gitignore` ignora `/cache`, `/project.local.yml` e `/memories`; `memories/` é
  local/por máquina e não é versionado. O LSP Kotlin permite que agentes naveguem por símbolos em
  vez de varrer arquivos inteiros.
- **Instruções do projeto no `AGENTS.md`:** regras obrigatórias do Design System, prints de
  previews em PRs e a seção "Documentação e registro de decisões" (design em
  `docs/design/README.md`; decisões/status em `docs/decisions/`, com STT LiteLLM no ADR 0005 e TTS
  LiteLLM no ADR 0006), reforçada pelo item de checklist no `.github/pull_request_template.md`.
- **Registro de decisões em `docs/decisions/`:** este registro foi criado como fonte única de
  ADRs + estado atual (validado no A32, em andamento, pendências/`verificar`). A escolha por
  `docs/decisions/` em vez de `docs/adr/` está explicada no [índice](README.md#por-que-docsdecisions-e-não-docsadr).
- **Regra de manutenção:** decisões, planos e mudanças de estado novos devem ser registrados ou
  atualizados em `docs/decisions/` **no mesmo PR que os implementa**, com links para código, docs,
  testes e PRs; o índice/estado atual (`docs/decisions/README.md`) deve ser atualizado junto,
  mantendo o registro vivo. A regra está resumida no `AGENTS.md`, o
  `.github/pull_request_template.md` tem o item de checklist e o README aponta para o registro.
  O índice resume/links os ADRs (fonte dos detalhes) para evitar duplicação.
- **Fora do escopo deste registro:** não substitui o `README` (visão de uso/arquitetura) nem o
  `docs/design/README.md` (convenções de design) — aponta para eles e evita duplicar detalhes.

## Alternativas e consequências

- **`docs/adr/` separado do índice:** descartado para evitar dois lugares (índice de estado vs.
  ADRs) num projeto pequeno; `docs/decisions/` agrupa os dois e fica junto de `docs/design/`.
- **Project knowledge/chat como único registro:** descartado porque não é versionado, não aparece
  em PRs e se perde entre sessões; o registro em Markdown entra no fluxo normal de revisão.
- **Manutenção:** a regra no `AGENTS.md` e a checklist implícita no PR (links/docs) reduzem o risco
  de o registro ficar desatualizado; a validação periódica é feita ao revisar o estado atual e a
  lista de pendências.

## Links

- [.serena/project.yml](../../.serena/project.yml)
- [AGENTS.md](../../AGENTS.md)
- [docs/decisions/README.md](README.md)
- [PR #6 — configuração do Serena](https://github.com/tiheat/lume-android-assistant/pull/6)
