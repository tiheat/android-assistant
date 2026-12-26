# ADR 0031 — Interação contínua: escuta liberada após o texto, Parar, modalidade da entrada e orelhas

- **Status:** em andamento (implementado no [PR #92](https://github.com/tiheat/lume-android-assistant/pull/92); JVM e e2e no emulador verdes; eco real do alto-falante, fone/Bluetooth e teclado no aparelho `verificar`)
- **Registrado em:** 26/12/2026
- **Issues:** [#98](https://github.com/tiheat/lume-android-assistant/issues/98) (fala transcrita no composer), [#94](https://github.com/tiheat/lume-android-assistant/issues/94) (slot único no composer, painel sem botões), [#84](https://github.com/tiheat/lume-android-assistant/issues/84) (liberar wake word/envio após o
  texto e Parar), [#85](https://github.com/tiheat/lume-android-assistant/issues/85) (falar só quando a entrada
  for por voz) e o complemento de design da #84 (orelhas = disponível).
- **Numeração:** 0029 é a telemetria do Sentry (#81) e o #78 usa 0032; este ficou com o 0031.
- **Telemetria:** a cauda da fala fica fora do span `voice.turn` (o span de TTS fecha quando o texto
  completa); entrada digitada segue `TurnTrigger.TEXT` com `speak=false` ([ADR 0029](0029-telemetria-pipeline-voz.md)).
- **Muda:** o "sem barge-in" do [ADR 0004](0004-wake-word.md)/controlador (microfone fechado durante toda a
  fala) e a regra de fala do texto digitado com a escuta ligada ([ADR 0007](0007-sempre-ouvindo.md)); a
  confirmação por voz e o pedido pendente do [ADR 0026](0026-ferramentas-agente-fases-3-4.md) ganham a
  modalidade. Design: [ADR 0009](0009-design-lume-v2.md) (orelhas, selo).
- **Evidências:** [core/AssistantController.kt](../../app/src/main/java/com/tiago/androidassistant/core/AssistantController.kt)
  (cauda da fala, `stopTail`/`beginTail`, `Trigger.modality`, `cancelTurn`),
  [core/AssistantState.kt](../../app/src/main/java/com/tiago/androidassistant/core/AssistantState.kt)
  (`SpeakingListening`, `acceptsText`, `isAvailable`, `canStopReply`, `InputModality`,
  `AssistantConfig.wakeEchoTerms`), [core/VoiceConfirmation.kt](../../app/src/main/java/com/tiago/androidassistant/core/VoiceConfirmation.kt)
  (`PendingUnlock.modality`), [ui/assistant/AssistantPresentation.kt](../../app/src/main/java/com/tiago/androidassistant/ui/assistant/AssistantPresentation.kt)
  (`ears`, `turnAction`, `composerStop`, `canSend`), [ui/designsystem/LumeOrb.kt](../../app/src/main/java/com/tiago/androidassistant/ui/designsystem/LumeOrb.kt)
  (`ears`), [ui/designsystem/LumeComponents.kt](../../app/src/main/java/com/tiago/androidassistant/ui/designsystem/LumeComponents.kt)
  (`LumeComposer` com Parar), [service/AssistantService.kt](../../app/src/main/java/com/tiago/androidassistant/service/AssistantService.kt)
  (Parar na notificação); design em [docs/design/README.md](../design/README.md#disponibilidade-orelhas-e-parar)
  e [design-system.md §4](../design/lume-v2/design-system.md#4-orbe-e-estados); testes `AssistantControllerTest`
  (seção "cauda da fala, Parar e modalidade" e os testes atualizados), `AssistantPresentationTest`, e2e
  V-01, V-09, V-15, L-01/L-15/L-16, S-02/S-06/S-07 ([catálogo](../e2e-roteiro-device.md)).

## Contexto

O turno só terminava quando o TTS esvaziava: o microfone ficava fechado em `Thinking`/`Speaking` e
`submitText` recusava ("Aguarde o fim da interação atual") até a fala acabar, embora o texto da
resposta chegue bem antes. Faltava um Parar claro durante pensar/escrever/falar. E com a escuta
contínua, texto digitado (`Trigger.Text`) era respondido em voz alta (`speak = focused`).

## Decisões

1. **Modalidade definida na origem.** `InputModality { VOICE, TEXT }`: wake word e invocação do
   sistema são `VOICE`; `submitText` (com ou sem sessão) é sempre `TEXT`; a retomada do desbloqueio
   usa a modalidade guardada no `PendingUnlock`. Só `VOICE` com foco de áudio fala (`speak`).
   `TEXT` nunca pede foco de áudio, não fala a resposta, a frase de espera das ferramentas, o aviso
   de retry nem o de orçamento, e não toca bipe/tom de erro. "Tudo bem, não vou fazer" do
   desbloqueio cancelado só é falado se o pedido foi por voz.
2. **Confirmação de ação sensível pedida por texto:** a pergunta fica só na tela e a janela de
   5 s abre o microfone sem bipe (como já era sem sessão), com a sessão ou sem ela. Pedido por voz
   sem foco (ligação) continua sem janela (= não).
3. **Turno liberado quando o texto completa ("cauda" da fala).** Numa sessão de escuta contínua, ao
   chegar o texto final da resposta (`SegmentEnd.Done`, sem erro) com o TTS ainda falando, a troca é
   fechada como DONE no histórico, o turno termina e a fala restante vira a cauda
   (`AssistantState.SpeakingListening`). Depois da cauda do alto-falante (`reopenMicDelayMs`,
   300 ms) o microfone reabre para o KWS e o texto digitado volta a ser aceito. Ao acabar a fala,
   o foco de áudio é solto e o estado vira `Listening`. Ficam fora da cauda (esperam a fala
   acabar, como antes): a pergunta de confirmação (a janela abre depois dela), a frase de pedido
   de desbloqueio (o pedido pendente e o keyguard só depois da frase), a invocação de uma interação
   só (sem escuta depois) e a retomada sem sessão; nesses o teto do turno (`replyTimeoutMs`)
   continua valendo para a fala. A cauda tem o teto por frase do `StreamingTts`; erro do TTS na
   cauda vira o aviso "Sem voz: …".
4. **Novo pedido interrompe a fala, sem sobrepor nem duplicar.** Wake word, texto, invocação ou
   retomada primeiro calam a cauda (`stopTail`: `StreamingTts.stop` + solta o foco) e só então
   começam; texto e invocação calam já ao chegar. A fila de pedidos é de um (`CONFLATED`) e os
   turnos são sequenciais no laço da sessão: um pedido por turno, nenhuma ferramenta repetida.
5. **Eco do TTS (estratégia).** Microfone fechado enquanto o texto ainda chega (como antes). Na
   cauda: (a) se a resposta cita a wake word (`AssistantConfig.wakeEchoTerms`, hoje `lume`;
   incluir os termos de "oi, lume" quando o [ADR 0027](0027-wake-word-oi-lume-microwakeword.md)
   trocar a wake word), o microfone fica fechado até a fala acabar — só texto, invocação e Parar
   valem; (b) com o KWS aberto, a wake word ouvida na cauda cala o TTS, espera
   `reopenMicDelayMs`, descarta o áudio enfileirado (eco) e só então bipa e captura o comando; a
   invocação durante a cauda faz o mesmo. Sem cancelamento de eco no `AudioRecord`
   (`VOICE_RECOGNITION`), para não mudar o áudio do KWS/Whisper; se o aparelho mostrar falso
   disparo por eco, a próxima medida é ducking/volume da cauda ou AEC opcional (`verificar`).
6. **Parar.** `cancelTurn` virou o Parar: pensando/gerando texto interrompe o turno (resposta
   parcial INTERRUPTED, como o cancelar); falando com o texto já completo só cala a fala, mantém a
   resposta DONE na tela e no contexto e volta a `Listening`. Na notificação, "Parar" (mesma ação
   `ACTION_CANCEL_TURN`); ouvindo/transcrevendo/confirmando, "Cancelar".
8. **Um slot no composer e painel sem botões ([issue #94](https://github.com/tiheat/lume-android-assistant/issues/94)).**
   O botão do composer (`LumeComposerButton`, regra em `AssistantPresentation.composerButton`) é:
   **Enviar** com texto digitado — em qualquer estado; com um turno em curso (`acceptsText` falso) o
   `submitText` cancela o turno e enfileira o texto, que roda depois que o anterior termina (sem
   turno/ferramenta duplicados; sem sessão, o texto avulso anterior é cancelado); sem texto,
   **Parar** pensando/falando, **ouvindo** (mini ondas do selo, animadas só com animação ligada)
   capturando/transcrevendo/confirmando — tocar cancela — e **microfone** nos demais estados, que
   pede a permissão se faltar e chama `invoke()` (captura sem wake word; pedido por voz, então a
   resposta é falada). A base da tela perdeu Parar/Cancelar (fica iniciar/tentar de novo/"Parar
   escuta"). O painel perdeu Abrir/Fechar: tocar fora/voltar fecham e calam a fala, arrastar para
   cima abre o app; TalkBack: scrim "Fechar o painel" e ações "Abrir o app"/"Fechar o painel" no
   cabeçalho. A privacidade da tela bloqueada, a confirmação e o desbloqueio não mudam.
9. **Fala transcrita no composer, um só jeito de falar ([issue #98](https://github.com/tiheat/lume-android-assistant/issues/98)).**
   Wake word e microfone do composer já são o mesmo fluxo (`listenForCommand`); agora a tela também
   os apresenta igual: sem texto, o hint do campo é **"Transcrevendo…"** (`AssistantPresentation.composerHint`,
   `assistant_input_transcribing`, lido pelo TalkBack) e, quando o resultado chega, o controlador o
   publica em `voiceDraft` e a tela o **escreve no campo** (`composerText`) por `voiceDraftHoldMs`
   (400 ms) antes do **envio automático** (`converse`, que limpa o rascunho: um único turno e uma
   única mensagem; não há balão separado). O STT é em lote (Whisper no aparelho ou LiteLLM), sem
   parciais; se um motor com parciais entrar, basta atualizar `voiceDraft` conforme chegam. Durante o
   rascunho o botão segue "ouvindo" (tocar cancela e descarta o rascunho), o campo ignora edições e
   texto digitado não passa por esse caminho. Fora do escopo: o "sim/não" da confirmação segue sem
   rascunho (só o hint, pois o estado também é Transcribing).
7. **Disponibilidade com fonte única: orelhas.** `AssistantState.isAvailable` (ouvindo a wake word,
   o comando, a confirmação ou falando com a escuta liberada) decide as **orelhas** do orbe
   (`AssistantPresentation.ears` → `LumeOrb(ears = …)` na tela e no painel) e as mini ondas em
   movimento do selo; `acceptsText` decide o envio (controlador e composer); `canStopReply`, o
   Parar. Ocultas pensando, falando com texto chegando, transcrevendo, desligado, baixando, erro e
   sem permissão. `LumeOrbPhase.hasEars` fica só como padrão da fase no catálogo do DS.

## Alternativas consideradas

- **Barge-in com o microfone aberto durante toda a fala:** descartado — o KWS/VAD ouviria a própria
  voz enquanto o texto ainda chega e o risco de eco sobe; a liberação só depois do texto completo
  atende o pedido com menos risco.
- **Inferir a modalidade pelo estado (sessão ativa = voz):** era a causa da #85; a modalidade passa
  a viajar com o pedido.
- **Nova fase `LumeOrbPhase.SPEAK_LISTEN`:** descartado; a disponibilidade é um eixo próprio
  (`ears`), sem duplicar animações por fase.

## Consequências

- O estado `Speaking` agora significa "falando com o texto ainda chegando" (ou fala sem cauda); a
  fala de uma resposta completa numa sessão contínua é `SpeakingListening`. Testes e e2e que
  esperavam `Speaking` aceitam os dois (`isSpeakingPhase` no androidTest).
- O cenário e2e V-09 mudou: o KWS reabre durante a fala e a wake word interrompe (antes: microfone
  fechado por desenho). Novo V-15 (texto durante a fala). L-01/L-15/L-16 passaram a provar que o
  texto digitado não fala; S-06/S-07 usam pedido falado.
- Página da Play Store: o comportamento visível mudou (texto digitado sem voz; dá para interromper e
  chamar de novo enquanto fala). Os textos atuais não prometem o contrário; análise no PR.

## Validação

| Item | Estado |
| --- | --- |
| JVM (`AssistantControllerTest`, `AssistantPresentationTest`), `mise run check` | verde (26/12/2026) |
| e2e smoke no emulador próprio API 30 (12 testes + passe de permissão negada) | verde (26/12/2026) |
| e2e Full novos/alterados (V-01, V-09 com KWS real, V-15, S-02, S-06, S-07, L-04, L-15, L-16) no emulador API 30 | verde (26/12/2026, `TEST_CLASS`) |
| Fala transcrita no composer (hint "Transcrevendo…", texto no campo, envio automático único; wake word = microfone): `AssistantControllerTest`/`AssistantPresentationTest`, `ComposerFalaDeviceTest` (V-16), previews `transcribe`/`transcribe-text` | JVM verde; instrumentado no emulador (ver PR #92); aparelho `verificar` |
| Eco real: wake word não dispara com a própria fala no alto-falante do A32 (volume alto e médio) | `verificar` |
| "oi, Lume" falado durante a cauda interrompe e captura o comando sem pegar o eco | `verificar` |
| Fone com fio/Bluetooth: cauda + KWS (rota de áudio, foco, atraso do BT) | `verificar` |
| Teclado aberto: Parar do composer visível e operante; enviar durante a fala | `verificar` |
| Microfone do composer: toque inicia a captura (permissão se faltar), ondas animadas ouvindo, resposta falada | `verificar` |
| Enviar texto durante pensar/falar substitui o turno (uma resposta só) | JVM verde; aparelho `verificar` |
| Painel sem botões: tocar fora, voltar, arrastar e TalkBack (ações Abrir/Fechar) | instrumentado `LumeSemanticsDeviceTest`; aparelho `verificar` |
| Sempre ouvindo + texto digitado: nenhum áudio, wake word segue depois | `verificar` |

Passos no aparelho: ligar Sempre ouvindo; (1) "oi, Lume" + "conta uma história curta"; quando o
texto completar, conferir orelhas + selo com ondas e dizer "oi, Lume" + outro pedido → a fala para,
bipe, novo turno, uma resposta só; (2) repetir e, durante a fala, abrir o teclado: o botão do
composer mostra Parar; tocar → fala para, resposta inteira na tela; (3) digitar "oi" com Sempre ouvindo
→ resposta só na tela, sem som; (4) pedir algo que cite "Lume" e conferir que a própria fala não
dispara a wake word; (5) repetir (1) com fone Bluetooth.
