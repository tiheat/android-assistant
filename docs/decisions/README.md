# Registro de decisões (ADRs)

Registro versionado das decisões, planos, validações e pendências do projeto. Reúne num só lugar
o que antes ficava espalhado entre README, `docs/design/`, `AGENTS.md`, descrições de PRs e notas
de sessão.

**Estado consultado em:** 22/12/2026 (horário local, UTC-3), `main` em `0174211` (merge do PR #3).
**Fontes:** código e docs da `main`, PRs #1–#10 (`gh`), notas de estado do projeto (Project
knowledge, 22/12/2026) e propostas locais de design em `docs/design-proposals/` (ainda **não
versionadas** na `main` — verificar antes de linkar).

## Por que `docs/decisions/` e não `docs/adr/`

Foi escolhido um registro leve em `docs/decisions/`: um **índice com o estado atual** (este arquivo)
mais **ADRs curtos e numerados** em português. O índice concentra validações, andamento e decisões
pendentes; os ADRs guardam contexto, decisão, alternativas/consequências e links. Não há ferramenta
externa nem build envolvido — é Markdown versionado junto do código.

## Convenções

- **Status** de cada ADR: `aprovada` (decidida e implementada/aceita no repositório), `validada`
  (validada no dispositivo indicado), `em andamento` (iniciada e ainda não concluída ou fora da
  `main`) ou `pendente` (aguarda decisão do usuário/trabalho futuro).
- Quando um ADR tem mais de uma frente, o status da frente aparece no próprio texto (ex.:
  on-device `validada`, LiteLLM `em andamento`).
- **`verificar`** marca um fato vindo de nota de projeto/instrução que não foi confirmado no
  repositório, PR ou CI na data da consulta; não trate como validado até ter evidência.
- Cada ADR linka as evidências (arquivos, docs, PRs). Links de PR usam a URL do GitHub.
- Ao mudar uma decisão, crie um ADR novo ou atualize o existente e o índice **no mesmo PR**.

## ADRs

| ADR | Tema | Status |
| --- | --- | --- |
| [0001](0001-stack-base.md) | Stack e arquitetura base | aprovada |
| [0002](0002-segredos-identidade.md) | Segredos, identidade e privacidade | aprovada |
| [0003](0003-llm-litellm.md) | LLM via LiteLLM (OpenAI-compatible, SSE) | aprovada |
| [0004](0004-wake-word.md) | Wake word openWakeWord `hey_jarvis` | validada (A32) |
| [0005](0005-stt.md) | STT on-device e frente LiteLLM | on-device `aprovada`; LiteLLM `em andamento` |
| [0006](0006-tts.md) | TTS Android + sanitização e frente LiteLLM | Android/sanitização `validada` (A32); LiteLLM `em andamento` (PR #10 aberto) |
| [0007](0007-sempre-ouvindo.md) | Modo Sempre ouvindo (FGS, wake lock, restauração) | validada (A32) |
| [0008](0008-assistente-painel-continuidade.md) | Assistente padrão, painel, wake surface e continuidade | validada (A32)¹; tela bloqueada no A32 `pendente` de confirmação |
| [0009](0009-design-lume-v2.md) | Design: direção Lume e Lume v2 | pendente (aprovação do usuário) |
| [0010](0010-design-system-guardrails.md) | Design System: tokens, guardrails e previews | aprovada (migração das telas pendente) |
| [0011](0011-ci-e-fluxo-pr.md) | CI GitHub Actions e fluxo de PR | aprovada |
| [0012](0012-modelos-e-binarios.md) | Modelos e binários fora do git | aprovada |
| [0013](0013-serena-e-registro.md) | Serena e registro de decisões | aprovada |

¹ Wake surface em background e continuidade da conversa validadas no A32; tela bloqueada validada
em emulador, confirmação no A32 `pendente`. A validação formal do Whisper on-device no A32 não está
registrada nas notas — `verificar` qualidade/desempenho no aparelho ([ADR 0005](0005-stt.md)).

## Estado atual

### Validado no Galaxy A32 (Android 13)

- **Wake word openWakeWord (`hey_jarvis`, limiar 0,5):** 4 detecções reais com pico 0,97–0,99 e
  vídeo de 10 min sem falso positivo (maior score 0,168) — nota de estado de 22/12/2026. No
  conjunto offline do README: 3/3 falas reais (0,86–0,98), 3/3 TTS e negativos ≤ 0,21. Ver PR #1
  e [ADR 0004](0004-wake-word.md).
- **TTS Android + prompt/sanitização** (`VoiceSystemPrompt` + `SpeechTextSanitizer`): respostas
  faladas sem markdown, emojis e links — PR #2 e [ADR 0006](0006-tts.md).
- **Modo Sempre ouvindo:** restauração no boot/atualização, inclusive com tela bloqueada, no
  Galaxy A32 Android 13 — README e [ADR 0007](0007-sempre-ouvindo.md).
- **Painel aberto pela wake word com o app fora da tela** (background) e **continuidade da
  conversa** por novo "Hey Jarvis" com o painel aberto (21:17–21:18) — nota de estado de
  22/12/2026, PR #3 e [ADR 0008](0008-assistente-painel-continuidade.md).
- **Testes:** a nota de estado de 22/12/2026 cita 238 testes JVM + instrumentados; o número atual
  não foi reconferido nesta consulta (`verificar`). CI e guardrails de Design System passaram nos
  PRs recentes; o push da `main` em `0174211` falhou uma vez em `SettingsRepositoryTest` por flake
  de DataStore (`FileStorage.kt:52`), corrigido no [PR #16](https://github.com/tiheat/android-assistant/pull/16)
  ([ADR 0011](0011-ci-e-fluxo-pr.md)).

### Em andamento

- **STT via LiteLLM** (`/v1/audio/transcriptions`, modelo padrão `openai/gpt-transcribe`, settings
  e fallback on-device): descrito nas notas do projeto, mas **não está na `main` consultada nem há
  PR aberto** no momento — `verificar` branch/PR. [ADR 0005](0005-stt.md).
- **TTS via LiteLLM — PR #10 aberto** (`feat/tts-litellm`, ainda não está na `main`):
  `/v1/audio/speech`, `openai/gpt-4o-mini-tts`, PCM 24 kHz/16-bit/mono (aceita WAV), síntese por
  frase com prefetch (o proxy não faz streaming; ~1,8–2,7 s por frase), 13 vozes, estilos do Lume
  (Lume = marin, Suave = sage, Animado = coral), tom/instruções em pt-BR, motor padrão continua
  **No aparelho** e fallback automático para o TTS Android (60 s após falha). `mise run check`
  passou no PR (267 testes JVM); **faltam os prints das previews e a validação no A32** —
  `verificar` merge/validação. [ADR 0006](0006-tts.md).
- **Implementação do Design System Lume v2** e migração das telas legadas (removendo a baseline
  de `config/design-system-baseline.txt`): bloqueada pela aprovação do Lume v2.
  [ADR 0009](0009-design-lume-v2.md) e [ADR 0010](0010-design-system-guardrails.md).

### Aguardando decisão do usuário

- **Aprovar Lume v2 e o Design System:** manter os 4 temas (Creme, Maré, Lavanda, Floresta) e
  nomes? Creme como padrão? Modo padrão "Seguir o sistema" ou fixo? Aplicação imediata sem
  "Salvar" e seção Aparência no topo de Configurações? Copy de erro Variante A/B/C? Carinha em
  todos os estados com animação sutil ou estática? Ícones vetoriais locais (~19, sem
  `material-icons-extended`)? Escopo só UI/preferências?
- **Fonte:** empacotar Nunito (arredondada, fiel aos mockups) ou usar a fonte do sistema?
- **Painel Lume v2:** confirmar "Abrir" e swipe up encerram a invocação, interrompem a fala e abrem
  o app; tocar fora = Fechar; erro sem "Tentar de novo" no painel; limites de gesto (96 dp /
  600 dp/s) e área de arraste.
- **Wake word:** manter "Hey Jarvis" ou adotar/trocar por nova wake word (ex.: "Hey Lume")?
  [ADR 0004](0004-wake-word.md).
- **"Aparecer sobre outros apps" (`SYSTEM_ALERT_WINDOW`):** pedir a permissão ou manter só o
  caminho por assistente padrão/notificação? A nota de estado recomenda não pedir agora;
  [ADR 0008](0008-assistente-painel-continuidade.md).
- **Confirmação no A32** da tela bloqueada no wake surface (já validada em emulador) e da
  qualidade/desempenho do Whisper on-device.
- **STT/TTS via LiteLLM:** aprovar modelos/parâmetros (ex.: `openai/gpt-transcribe`,
  `openai/gpt-4o-mini-tts`, voz/instruções/estilos) e validar no A32 quando a implementação
  chegar (no TTS, também renderizar/anexar os prints de previews pendentes do PR #10).

### Pull requests

Os PRs #1–#9 estão **mergeados** (não havia PR aberto na consulta inicial, após o merge do #3);
logo depois foi aberto o **PR #10** (TTS via LiteLLM), ainda aberto/em andamento. Este registro é o
PR #11.

| PR | Título | Estado |
| --- | --- | --- |
| [#1](https://github.com/tiheat/android-assistant/pull/1) | feat(wake): openWakeWord com diagnóstico e calibração | mergeado |
| [#2](https://github.com/tiheat/android-assistant/pull/2) | feat(tts): respostas de voz sem markdown, emojis e links | mergeado |
| [#3](https://github.com/tiheat/android-assistant/pull/3) | feat(voice): abre painel do assistente ao detectar wake word fora da tela | mergeado (`0174211`) |
| [#4](https://github.com/tiheat/android-assistant/pull/4) | test: adiciona testes de borda para módulos existentes | mergeado |
| [#5](https://github.com/tiheat/android-assistant/pull/5) | ci: adiciona workflows do GitHub Actions e documenta o CI | mergeado |
| [#6](https://github.com/tiheat/android-assistant/pull/6) | chore(serena): adiciona configuração do Serena | mergeado |
| [#7](https://github.com/tiheat/android-assistant/pull/7) | chore(design): guardrails de tokens do Design System, previews e documentação | mergeado |
| [#8](https://github.com/tiheat/android-assistant/pull/8) | ci: roda workflows em PR para main e push apenas na main | mergeado |
| [#9](https://github.com/tiheat/android-assistant/pull/9) | test(audio): corrige flake do fan-out no AudioCaptureTest | mergeado |
| [#10](https://github.com/tiheat/android-assistant/pull/10) | feat(tts): voz natural pelo LiteLLM com estilos do Lume e fallback on-device | **aberto** (em andamento) |
| [#11](https://github.com/tiheat/android-assistant/pull/11) | docs(decisions): cria registro versionado de decisões e estado atual | mergeado |
| [#16](https://github.com/tiheat/android-assistant/pull/16) | test(data): corrige flake de FileStorage no SettingsRepositoryTest | **aberto** |

## Como manter o registro vivo

1. **No mesmo PR que implementa** uma decisão, plano ou mudança de estado, adicione um ADR novo
   (próximo número) ou atualize o ADR existente e a tabela/estado atual deste índice.
2. Linke no ADR (e no PR) para código, docs, testes e PRs relacionados. Para decisões de design,
   linke `docs/design/README.md` ou o documento referenciado por ele.
3. Atualize o status quando houver merge (`aprovada`), validação no A32/emulador (`validada`) ou
   início/conclusão de frente (`em andamento` → `aprovada`/`validada`), e remova a pendência
   resolvida da lista acima.
4. Se algo ainda for incerto, registre explicitamente como `verificar` em vez de afirmar.
5. O `AGENTS.md` traz a regra resumida do projeto para que isso valha também para sessões de
   agentes.
