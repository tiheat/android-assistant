# ADR 0026 — Ferramentas do agente, fases 3 e 4: desbloqueio, escrita por risco e confirmação por voz

- **Status:** em andamento (implementado; JVM e emulador; LiteLLM/HA reais, voz e bouncer no A32/S23 `verificar`)
- **Registrado em:** 26/12/2026
- **Plano:** "Lume Assistant — ferramentas, MCP e modo bloqueado" (Project knowledge), Fases 3 e 4.
  A Fase 2 está no [ADR 0024](0024-ferramentas-agente-fase-2.md); este ADR muda os itens 5 e 6
  dele (guarda só leitura e instrução de modo). O 0025 é o R8 do release (#67).
- **Evidências:** [agent/ToolPolicy.kt](../../app/src/main/java/com/tiago/androidassistant/agent/ToolPolicy.kt),
  [agent/ToolRegistry.kt](../../app/src/main/java/com/tiago/androidassistant/agent/ToolRegistry.kt),
  [agent/AgentTools.kt](../../app/src/main/java/com/tiago/androidassistant/agent/AgentTools.kt) (`ToolGuard`),
  [agent/LiteLlmAgentTools.kt](../../app/src/main/java/com/tiago/androidassistant/agent/LiteLlmAgentTools.kt),
  [core/AssistantController.kt](../../app/src/main/java/com/tiago/androidassistant/core/AssistantController.kt),
  [core/VoiceConfirmation.kt](../../app/src/main/java/com/tiago/androidassistant/core/VoiceConfirmation.kt)
  (`VoiceConfirmation`, `PendingUnlock`),
  [core/LumePorts.kt](../../app/src/main/java/com/tiago/androidassistant/core/LumePorts.kt) (`KeyguardDeviceLock.onLockEvent`),
  [voice/AssistActivity.kt](../../app/src/main/java/com/tiago/androidassistant/voice/AssistActivity.kt),
  [llm/VoiceSystemPrompt.kt](../../app/src/main/java/com/tiago/androidassistant/llm/VoiceSystemPrompt.kt),
  [data/AgentSettings.kt](../../app/src/main/java/com/tiago/androidassistant/data/AgentSettings.kt),
  [docs/design/lume-v2/README.md](../design/lume-v2/README.md#confirmação-e-desbloqueio);
  testes `ToolPolicyTest`, `LiteLlmAgentToolsTest`, `VoiceConfirmationTest`, `AssistantControllerTest`
  (seção "desbloqueio e confirmação"), `VoiceSystemPromptTest`, `AssistantPresentationTest`,
  `SettingsRepositoryTest`, `SttRoutingEngineLoaderTest`.

## Contexto

Na Fase 2 a guarda do app só deixava leitura: escrita, sensível e desconhecida viravam um
resultado de erro ("ainda só consulta"), bloqueado ou não, e o `allowed_tools` do request levava
só leituras. Faltavam o fluxo de desbloqueio (o agente pede, o app pede o desbloqueio do sistema e
retoma) e a escrita com níveis de risco e confirmação por voz.

O MCP do Home Assistant (via LiteLLM, spike da Fase 1) expõe as intents do Assist
(`homeassistant__HassTurnOn`, `HassLightSet`, `HassClimateSetTemperature`, mídia, aspirador,
listas, timers, `HassBroadcast`…), as leituras (`GetLiveContext`, `llm__GetDateTime`) e os
**scripts expostos** como ferramentas com nome e descrição. O schema MCP não traz o **label** do
HA (`lume_sensivel`) nem o domínio da entidade; o que o app vê de cada pedido é o nome da
ferramenta e os argumentos (`name`, `area`, `floor`, `domain`, `device_class`).

## Decisão

### Fase 3 — desbloqueio

1. **`solicitar_desbloqueio(motivo)`** é uma função local oferecida **só com o celular bloqueado**
   (e ferramentas ligadas). O prompt bloqueado instrui o modelo a chamá-la, sem responder antes,
   para qualquer pedido que não seja leitura geral. Um pedido de ferramenta não permitida no modo
   bloqueado (escrita, sensível, leitura privada) **é tratado igual** a `solicitar_desbloqueio`,
   com o motivo montado pela guarda a partir do pedido ("ligar Luz da sala").
2. O controlador **não executa nada** da volta, fala "Preciso que você desbloqueie o celular para
   …" (motivo limpo: só letras/números/espaço, até 80 caracteres; vazio → "continuar este
   pedido") e, ao fim da fala, cria o **`PendingRequest`** (`PendingUnlock`): **texto original do
   usuário** (nunca o resumo do modelo nem argumentos), motivo, `lockPeriod` do turno bloqueado e
   **expiração em 2 min**. Só existe um; um pedido novo descarta o antigo, assim como limpar a
   conversa.
3. **Painel:** com um pendente novo e o painel em primeiro plano (`RESUMED`), a `AssistActivity`
   (`showWhenLocked`) chama `KeyguardManager.requestDismissKeyguard(callback)` uma vez por pedido;
   enquanto o bouncer está na frente, o `onStop` não fecha o painel. **Reserva:** o
   `ACTION_USER_PRESENT` do receiver já existente do `KeyguardDeviceLock` (avisado depois de o
   período mudar, na ordem dos broadcasts) chama o mesmo `onDeviceUnlocked`.
4. **Validade:** dentro do prazo e no mesmo período de bloqueio — o período atual é o do pedido ou
   o seguinte (o próprio `USER_PRESENT` encerra o período). `ACTION_SCREEN_OFF` descarta o
   pendente na hora. O primeiro aviso consome o pedido; o segundo (callback + `USER_PRESENT` do
   mesmo desbloqueio) não acha mais nada.
5. **Retomada:** espera até 2 s o aparelho constar desbloqueado (o modo vem do `DeviceLock`, não do
   aviso; se continuar bloqueado: aviso "Não consegui confirmar o desbloqueio" e nada roda) e abre
   um **turno novo desbloqueado** (alias `medio`, ferramentas completas) com o texto original e a
   nota no system prompt "o usuário desbloqueou para o pedido pendente; planeje de novo do zero,
   sem reaproveitar argumentos nem resultados, e não peça desbloqueio de novo". A troca bloqueada
   segue no contexto (já estava no histórico normal). Com escuta contínua, a retomada entra pela
   fila da sessão (depois do turno em curso); sem sessão (invocação já encerrada), roda como turno
   com voz, foco de áudio e wake lock, sem microfone.
6. **Cancelado/erro** no bouncer: fala "Tudo bem, não vou fazer." (e mostra na tela) e descarta.
   **Expirou** sem desbloqueio ou tela apagada: descarta em silêncio, com nota no painel (não é o
   cartão de erro).
7. **Dispensa da confirmação:** o turno retomado leva `unlockedForPending`; as ações sensíveis
   **desse turno** executam sem perguntar (o desbloqueio foi a confirmação). Nunca vale para outro
   turno: o próximo pedido sensível pergunta de novo.

### Fase 4 — escrita por risco e confirmação por voz

8. **Níveis de risco (`ToolPolicy`)**, por nome e, nas intents, pelos **argumentos**:
   - `READ`: `GetLiveContext`, `GetDateTime`, `HassGet*`, `HassClimateGetTemperature`,
     `HassTimerStatus`, `HassNevermind`, `buscar_web`.
   - `READ_PRIVATE`: `calendar_get_events`, `todo_get_items`.
   - `WRITE_REVERSIBLE`: lista fechada de intents (`HassTurnOn/Off`, `HassToggle`, `HassLightSet`,
     `HassClimateSetTemperature`, `HassSetPosition`, `HassFanSetSpeed`, mídia/volume, aspirador,
     cortador, `HassListAddItem`/`HassListCompleteItem`/`HassShoppingListAddItem`, criar/ajustar/
     pausar timer).
   - `SENSITIVE`: `HassBroadcast` (avisa a casa), `HassCancelTimer`/`HassCancelAllTimers`
     (apagar), **todo script exposto**, qualquer intent `Hass*` fora da lista e qualquer outra
     ferramenta (**desconhecida = sensível**). Uma intent reversível **sobe para sensível** quando
     os argumentos apontam domínio `lock`, `alarm_control_panel`, `camera`, `automation`,
     `script` ou `siren`, `device_class` `garage`/`garage_door`/`gate`/`door`/`lock`, ou nome/área
     com garagem, portão, porta, fechadura, tranca, alarme, câmera, gravação, sirene, cofre,
     automação ou segurança (sem acento/caixa). Falso positivo só custa uma pergunta.
   - Nome fora do que o turno ofereceu: **recusado** (nem a dispensa libera).
9. **Decisão:** bloqueado executa só `READ` e o resto pede desbloqueio; com o ajuste opt-in
   **"Ações simples com o celular bloqueado"** (Configurações → Agente, desligado por padrão) a
   escrita reversível também executa bloqueada — sensível e leitura privada continuam pedindo
   desbloqueio. Desbloqueado executa leitura (inclusive privada) e reversível; **sensível pede
   confirmação por voz**, salvo a dispensa do item 7.
10. **Request:** bloqueado, `allowed_tools` só com as leituras (e as intents reversíveis com o
    ajuste), em todas as grafias, como na Fase 2; **desbloqueado vai sem `allowed_tools`** (os
    scripts têm nomes livres) e a guarda decide na execução. Defesa em profundidade: o controlador
    avalia (`AgentTools.assess`) e o `LiteLlmAgentTools.run` **refaz a guarda** e só executa o
    sensível com `confirmed` ou no turno dispensado; `solicitar_desbloqueio` nunca "executa".
11. **Confirmação (`Confirming`):** quando uma volta tem pedido sensível, nada dela executa ainda.
    O app fala "Posso <ação>? Diga sim ou não." (gerada pelo app a partir do pedido; o modelo não
    pode pular), espera o TTS terminar e a **cauda de 300 ms**, reabre o microfone **sem wake word**
    (bipe se houver voz) e dá **5 s** para começar a responder (+3 s de resposta; prazo também no
    relógio). A resposta é transcrita pelo **Whisper do aparelho** (`loadLocalRecognizer`, mesmo com
    STT pelo LiteLLM) e lida por `VoiceConfirmation`: só resposta de até 4 palavras com sim/pode/
    confirmo/claro/isso/ok… e nenhuma de não; "não"/cancela = não; **silêncio, ambíguo, eco,
    resposta longa ou com palavra estranha = não**. A pergunta contém "sim ou não", então um eco
    transcrito tem as duas palavras (ambíguo). Sem foco de áudio na sessão (ligação), microfone
    que falha ou erro do reconhecedor = não. Sem sessão (texto digitado no app) o microfone abre só
    para a janela.
12. **Sim:** executa a volta inteira (o sensível com `confirmed`) e o laço segue (outra ação
    sensível numa volta seguinte pergunta de novo; limite de 4 voltas e 120 s do turno inteiro,
    janela incluída). **Não:** o turno termina com "Tudo bem, não vou fazer." sem nova volta ao
    modelo. ~~A pergunta e a resposta ficam na mesma bolha~~ — desde o
    [ADR 0030](0030-transparencia-modo-agentico.md) a pergunta é uma fala intermediária, o cartão de
    ações mostra "Aguardando confirmação"/"Aguardando desbloqueio" e o desfecho, e a resposta fica
    na bolha final; o histórico guarda a pergunta do usuário e o texto do turno, como antes.
13. **UI (DS Lume):** estado `Confirming` (orbe e selo de escuta, "Confirmando…"/"Diga sim ou
    não", nota curta), painel "Esperando o desbloqueio" com nota de 2 min, notas de pedido
    expirado/descartado e o switch novo do Agente. Notificação do serviço: "Esperando sua
    confirmação…".

### HA: scripts sensíveis e label

- O label `lume_sensivel` **não chega ao app** (o MCP não o expõe), então o app não depende dele:
  **todo script é sensível**. O label serve ao lado do servidor: (a) a automação de exposição e a
  revisão no HA; (b) na opção avançada, manter scripts `lume_sensivel` fora do `ha_leitura`
  (garantia dura do servidor). Ações sensíveis entram no HA como scripts com descrição clara e
  nome em verbo ("abrir_garagem"): é o que a pergunta fala ("executar o comando abrir garagem").
- Fechaduras, alarme, câmeras e coberturas de garagem/portão, se expostos ao Assist, chegam pelas
  intents genéricas e são pegos pelos argumentos; a recomendação continua sendo **não expô-los
  direto** (regras automáticas da Fase 0) e usar scripts.

## Consequências

- **Custo/tokens:** desbloqueado o `mcp_list_tools` volta a listar todas as ferramentas expostas
  (~21, ~11 kB no spike) em cada volta; o bloqueado continua enxuto. Medir no spend da chave
  (teto US$ 2/mês) quando validar no aparelho.
- **Latência:** pedido sensível soma TTS da pergunta + 0,3 s + janela até 5 s + Whisper local
  (~2 s para carregar, em paralelo com a janela). A dispensa no pedido pendente evita a dupla
  confirmação.
- **Instalações existentes:** nada a migrar; o ajuste de escrita bloqueada nasce desligado.
- **Fase 2 preservada:** leitura bloqueada/desbloqueada, frase de espera, histórico (PR #15),
  sessão do LiteLLM, 422 falado e ferramentas desligadas seguem como antes (testes antigos verdes,
  exceto o que esperava a recusa de escrita, trocado pelo fluxo de desbloqueio).
- **e2e:** nenhum cenário novo no `androidTest` (o servidor fake não pede ferramentas e o bouncer
  real exige aparelho); o fluxo está coberto na JVM com callbacks/receivers simulados. O roteiro do
  aparelho ganha os passos de validação abaixo.
- **Pendente (`verificar`):** no A32 (Android 13) e S23: bouncer por biometria/PIN sobre o painel,
  cancelamento, retomada sem confirmação extra, `ACTION_USER_PRESENT` com o painel fechado,
  confirmação por voz (eco, ruído, tempo da janela, qualidade do Whisper tiny com "sim"/"não"),
  turno real com o LiteLLM/HA (escrita reversível e script sensível de teste), perfis separados e
  custo por turno desbloqueado. Scripts `lume_sensivel` no HA a criar/revisar.
