# ADR 0030 — Modo agêntico transparente: falas intermediárias, ações em cartões e uma voz por turno

- **Status:** em andamento (implementado; JVM, guardrail e previews no emulador; voz LiteLLM real e
  telas no S23/A32 `verificar`)
- **Registrado em:** 26/12/2026
- **Issues:** [#79](https://github.com/tiheat/lume-android-assistant/issues/79) (voz das falas
  intermediárias difere da resposta final) e [#80](https://github.com/tiheat/lume-android-assistant/issues/80)
  (falas intermediárias e ações em caixas separadas).
- **Relação:** complementa o [ADR 0024](0024-ferramentas-agente-fase-2.md) (laço de ferramentas, frase
  de espera) e o [ADR 0026](0026-ferramentas-agente-fases-3-4.md) (desbloqueio e confirmação); muda o
  item "fallback por trecho" do [ADR 0006](0006-tts.md) dentro de um turno. O 0029 é a telemetria do
  Sentry ([ADR 0029](0029-telemetria-pipeline-voz.md)); 0031 e 0032 estão com os PRs #92 e #78.
- **Evidências:** [core/AssistantState.kt](../../app/src/main/java/com/tiago/androidassistant/core/AssistantState.kt)
  (`MessageKind`, `ToolActivity`, `ToolActivityState`),
  [core/AssistantController.kt](../../app/src/main/java/com/tiago/androidassistant/core/AssistantController.kt) (`converse`),
  [agent/ToolPolicy.kt](../../app/src/main/java/com/tiago/androidassistant/agent/ToolPolicy.kt) (`actionLabel`),
  [audio/tts/SpeechSynthesizer.kt](../../app/src/main/java/com/tiago/androidassistant/audio/tts/SpeechSynthesizer.kt) (`beginTurn`/`endTurn`),
  [audio/tts/RemoteTtsSynthesizer.kt](../../app/src/main/java/com/tiago/androidassistant/audio/tts/RemoteTtsSynthesizer.kt),
  [ui/designsystem/LumeConversation.kt](../../app/src/main/java/com/tiago/androidassistant/ui/designsystem/LumeConversation.kt)
  (`LumeInterimBubble`, `LumeActionCard`),
  [ui/assistant/AssistantScreen.kt](../../app/src/main/java/com/tiago/androidassistant/ui/assistant/AssistantScreen.kt) (`ConversationItem`),
  [ui/assistant/AssistantPresentation.kt](../../app/src/main/java/com/tiago/androidassistant/ui/assistant/AssistantPresentation.kt) (`ConversationPresentation`),
  [docs/design/lume-v2/README.md](../design/lume-v2/README.md#conversa-do-modo-agêntico),
  [docs/design/lume-v2/design-system.md](../design/lume-v2/design-system.md#11-componentes-e-estados).

## Contexto

No modo agêntico o Lume fala coisas que não são a resposta: a frase de espera ("Um momento, vou
verificar." / "Vou pesquisar."), "Tentando de novo…" num retry longo, o texto do modelo antes de
chamar ferramentas, a pergunta de confirmação e o aviso de orçamento esgotado. Antes deste ADR, a
frase de espera e o "Tentando de novo…" só saíam no áudio; o preâmbulo, a pergunta e a resposta
ficavam concatenados numa bolha só; e as ferramentas executadas não apareciam na tela (#80).

Com o motor de voz **LiteLLM** (caso do S23), o usuário também ouvia a frase de espera numa voz e a
resposta final em outra (#79).

## Decisão

### 1. Uma voz por turno (#79)

**Causa (reproduzida em JVM).** O `RemoteTtsSynthesizer` escolhe o motor **por trecho**: depois de
uma falha do remoto, os trechos vão para a voz do Android durante um cooldown de 60 s; e um trecho
que o remoto já tinha entregue toca na voz remota mesmo que o anterior tenha caído no Android. Num
turno com ferramenta há dois caminhos para misturar as vozes:

1. **Cooldown que termina no meio do turno:** uma falha anterior (outro turno, ou um timeout) deixa
   o remoto em pausa; a frase de espera sai na voz do Android; a ferramenta roda (até 8 s por
   ferramenta, várias voltas, mais a janela de confirmação) e o cooldown acaba; a resposta final
   sai na voz remota. É o padrão da issue (intermediária ≠ final). Teste
   `sem turno - cooldown que acaba entre a frase de espera e a resposta mistura as vozes (causa da issue 79)`.
2. **Trecho já baixado depois de uma falha:** com o prefetch (2 pedidos ao mesmo tempo), um trecho
   falha (fallback) e o seguinte, que já tinha chegado, toca na voz remota.

A ordem dos fluxos `spoken` + `deltas`, a sanitização e a configuração inicial não mudam o motor
(conferido em código e nos testes existentes de `StreamingTts`/`RemoteTtsSynthesizer`).

**Correção.** `SpeechSynthesizer` ganha `beginTurn()`/`endTurn()` (padrão: nada). O
`AssistantController` abre o turno no começo de cada interação falada e fecha no fim (inclui a
confirmação, a segunda parte do turno e o aviso falado de orçamento). Dentro do turno, o
`RemoteTtsSynthesizer`:

- assim que **qualquer** trecho do turno vai para o aparelho (motor "No aparelho", cooldown, falha
  do remoto ou do AudioTrack), os trechos **ainda não tocados** do turno também vão para o aparelho
  — inclusive o PCM remoto já baixado (é descartado) e mesmo que o cooldown acabe no meio do turno;
  o remoto nem é pedido no resto do turno;
- **nunca volta** da voz do aparelho para a remota no mesmo turno.

**Exceção documentada (rede).** Se o remoto falha **depois** de já ter tocado algum trecho do
turno, a troca remota → aparelho acontece **uma vez**, para não perder fala; o resto do turno fica
no aparelho. O turno seguinte volta a tentar o remoto (respeitando o cooldown). Fora de um turno
(ex.: "Tudo bem, não vou fazer." do desbloqueio cancelado) continua valendo a escolha por trecho.

**Diagnóstico seguro.** No fim de cada turno falado, o log `Assistant` (o mesmo do
`RemoteTtsSynthesizer`) registra uma linha sem o texto falado:
`Voz do turno: remota; N trecho(s)`, `Voz do turno: aparelho (<motivo>); N trecho(s)` ou
`Voz do turno: remota → aparelho (<motivo>); …`, com motivo entre motor do aparelho/configuração,
remoto em pausa depois de falha, falha do TTS remoto e falha ao tocar o áudio remoto.

### 2. Itens separados na conversa (#80)

`ConversationMessage` ganha `kind` (`MessageKind`) e `actions`:

| Tipo | O que é | Onde aparece |
| --- | --- | --- |
| `USER` | pedido (voz transcrita ou texto) | bolha do usuário (como antes) |
| `INTERIM` | fala intermediária: frase de espera e "Tentando de novo…" (só quando falados), texto do modelo antes de ferramentas, pergunta de confirmação, aviso de orçamento falado | `LumeInterimBubble`, caixa própria |
| `ACTIONS` | cartão de uma volta de ferramentas: uma linha por chamada com descrição e desfecho | `LumeActionCard` |
| `REPLY` | resposta final do turno (texto da última volta ou a frase que fecha o turno: desbloqueio, limite de voltas, "Tudo bem, não vou fazer.") | bolha do assistente (como antes) |

- **Bolha por volta:** cada volta ao modelo abre uma bolha vazia (pontinhos); se a volta termina
  pedindo ferramentas, o texto dela vira `INTERIM`; senão fica como `REPLY`. Falas intermediárias
  entram antes da bolha vazia, que continua por último. A frase de espera entra na tela quando é
  enfileirada na fala, antes do cartão; o "Tentando de novo…" quando entra na fila do TTS. Sem voz
  (texto sem sessão, sem foco de áudio) nada é falado e nenhuma fala intermediária é inventada; o
  cartão mostra o que está acontecendo.
- **Cartão de ação:** descrição de `ToolPolicy.actionLabel` — a mesma frase de `describe` (usada na
  confirmação e no desbloqueio), com verbos próprios para leituras ("Consultar a casa", "Ver data e
  hora", "Consultar a previsão do tempo") e inicial maiúscula; a busca é sempre "Pesquisar na web"
  (sem a consulta); ferramenta não oferecida vira "Usar uma ferramenta não oferecida" (sem o nome
  cru). Nunca entra JSON, argumento cru, consulta, resultado ou nome técnico. Uma volta com várias
  chamadas = um cartão com uma linha por chamada.
- **Estados (`ToolActivityState`):** executando, executado, aguardando confirmação, aguardando
  desbloqueio, desbloqueado (retomando), recusado pelo app, não autorizado ("não"/silêncio na
  confirmação ou desbloqueio cancelado), falhou, tempo esgotado e interrompido. Cancelar, teto de
  120 s ou fim do turno fecham as linhas abertas como **interrompido**. O cartão do pedido pendente
  fica "aguardando desbloqueio" até resolver: desbloqueou → desbloqueado; cancelado no painel → não
  autorizado; prazo de 2 min → tempo esgotado; tela apagada, outro pedido ou falha ao criar o
  pendente → interrompido.
- **Histórico e privacidade (inalterados):** o contexto do LLM continua sendo pergunta + o mesmo
  texto do turno de antes (texto do modelo nas voltas + frase fixa que fecha o turno); frases de
  espera, retry, avisos e cartões nunca entram. O painel sobre a tela bloqueada segue mostrando só
  os itens desde a invocação (`AssistPanelPresentation.exchange`, por id), e o contexto bloqueado é
  descartado como antes.
- **Design System:** dois componentes novos em `ui/designsystem/LumeConversation.kt`, só com
  tokens existentes (sem token novo); especificação em
  [design-system.md](../design/lume-v2/design-system.md#11-componentes-e-estados) e
  [lume-v2/README.md](../design/lume-v2/README.md#conversa-do-modo-agêntico).

## Alternativas e consequências

- **Voz: reiniciar o cooldown a cada turno** (sempre tentar o remoto no começo) foi descartado: com
  o remoto fora, cada turno esperaria o timeout da primeira frase. **Esperar o remoto voltar** em
  vez de cair para o aparelho perderia a fala. A voz fixa troca no máximo uma vez, só por falha real.
- **Consequência:** depois de uma falha recente, um turno inteiro pode sair na voz do aparelho
  mesmo com o remoto de volta no meio dele; o turno seguinte volta ao remoto.
- **Histórico só com a última volta** (sem o preâmbulo) foi descartado neste PR para não mudar o
  contexto do LLM; fica como possível ajuste futuro.
- **Pergunta de confirmação dentro do cartão** foi descartada: o que é falado fica numa caixa de
  fala; o cartão mostra só o estado ("Aguardando confirmação").

## Validação

- **JVM:** `AssistantControllerTest` (seção "transparência do modo agêntico" e testes de ferramenta,
  confirmação, retry e orçamento atualizados), `RemoteTtsSynthesizerTest` (seção "voz fixa no
  turno", inclusive o teste que reproduz a causa), `ToolPolicyTest` (rótulos e privacidade),
  `AssistantPresentationTest` (estados do cartão e painel bloqueado com os itens novos);
  `mise run check` (inclui `DesignSystemGuardrailTest`).
- **Previews/prints:** estados `agent-done`, `agent-running`, `agent-search`, `confirm`,
  `panel-agent-done`, `panel-confirming`, `panel-awaiting-unlock`, `panel-unlock-expired` e
  `ds-conversation` (todos os estados do cartão), claro e escuro, renderizados no emulador próprio (API 37) em
  [`docs/design/lume-v2/previews/agente-transparencia/`](../design/lume-v2/previews/agente-transparencia/).
- **S23 (LiteLLM) — `verificar`:** pedir algo que use ferramenta (ex.: "que horas são em Tóquio?"
  com busca), ouvir a frase de espera e a resposta, e conferir
  `adb logcat -s Assistant | grep "Voz do turno"`: esperado `Voz do turno: remota; …`; com rede
  ruim, no máximo uma troca `remota → aparelho` no turno. Conferir também as caixas na tela
  principal e no painel (claro/escuro), e a confirmação/desbloqueio com os cartões.
- **A32 — `verificar`:** mesma checagem visual com o motor "No aparelho".

## Links

- [Issue #79](https://github.com/tiheat/lume-android-assistant/issues/79),
  [Issue #80](https://github.com/tiheat/lume-android-assistant/issues/80)
- [ADR 0006 — TTS](0006-tts.md), [ADR 0024](0024-ferramentas-agente-fase-2.md),
  [ADR 0026](0026-ferramentas-agente-fases-3-4.md)
