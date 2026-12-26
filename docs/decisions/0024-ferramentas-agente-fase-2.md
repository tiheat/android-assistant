# ADR 0024 — Ferramentas do agente, fase 2: tool_calls, laço no app e modo bloqueado só leitura

- **Status:** em andamento (implementado e validado contra o LiteLLM real em 25/12/2026, emulador API 30 + JVM; A32/S23 e voz `verificar`)
- **Registrado em:** 25/12/2026
- **Plano:** "Lume Assistant — ferramentas, MCP e modo bloqueado" (Project knowledge), Fases 0 e 1
  concluídas no servidor; este ADR cobre só a **Fase 2**. Fases 3 (desbloqueio), 4 (escrita e
  confirmação por voz), 5 (ferramentas do aparelho) e 6 (memória) ficam para os próximos ADRs.
- **Evidências:** [llm/OpenAiChatClient.kt](../../app/src/main/java/com/tiago/androidassistant/llm/OpenAiChatClient.kt),
  [llm/ChatRequestJson.kt](../../app/src/main/java/com/tiago/androidassistant/llm/ChatRequestJson.kt),
  [llm/LlmModels.kt](../../app/src/main/java/com/tiago/androidassistant/llm/LlmModels.kt),
  [agent/](../../app/src/main/java/com/tiago/androidassistant/agent/) (`ToolPolicy`, `ToolRegistry`,
  `AgentProfiles`, `LiteLlmAgentTools`, `LiteLlmToolClient`),
  [core/AssistantController.kt](../../app/src/main/java/com/tiago/androidassistant/core/AssistantController.kt),
  [data/AgentSettings.kt](../../app/src/main/java/com/tiago/androidassistant/data/AgentSettings.kt),
  [ui/settings/AgentSettingsSection.kt](../../app/src/main/java/com/tiago/androidassistant/ui/settings/AgentSettingsSection.kt),
  [docs/design/lume-v2/README.md](../design/lume-v2/README.md#agente);
  testes `OpenAiChatClientToolsTest`, `ToolPolicyTest`, `LiteLlmAgentToolsTest`,
  `AssistantControllerTest` (seção "ferramentas"), `SettingsRepositoryTest` (agente).

## Contexto

O spike da Fase 1 confirmou no LiteLLM 1.113.3 (URL pública `https`, API sem Authelia, SSE
incremental):

- MCP com `require_approval: "always"` devolve os pedidos ao cliente no stream
  (`delta.tool_calls` com `id`, nome `<servidor>-<ferramenta>` e `arguments` em pedaços,
  `finish_reason=tool_calls`); o 1º chunk traz `provider_specific_fields.mcp_list_tools` (~11 kB).
  Com `never` o servidor executa sozinho e a guarda do app não consegue intervir.
- Execução: `POST /mcp-rest/tools/call {server_id, name, arguments}` →
  `{content:[{type:"text",text}], isError}` (aceita o nome com ou sem prefixo).
- Busca web: só REST, `POST /v1/search/perplexity_search {query, max_results, max_tokens_per_page}`
  → `{results:[{title,url,snippet,date}]}`; não aparece em `tools`.
- Chaves sem servidor/ferramenta → 403; orçamento → HTTP 422 `budget_exceeded` antes do stream;
  há cache de respostas global (1 h) e provedores que exigem o cabeçalho de sessão.

Até aqui o `ChatClient` tratava `finish_reason=tool_calls` como erro e o turno era só texto.

## Decisão

1. **Cliente de chat com eventos.** `ChatClient.streamEvents(config, messages, tools)` emite
   `ChatEvent.Text` e, no fim da volta, `ChatEvent.ToolCalls` montado dos pedaços do SSE
   (agrupado por `index`; argumentos concatenados; nome repetido não duplica; `finish_reason`
   `tool_calls`, `stop` ou fim do stream). `reasoning_content` e `provider_specific_fields` são
   ignorados. `streamChat` (só texto, usado no teste de conexão) mantém o contrato antigo.
   `ChatMessage` ganhou `toolCalls` e `toolCallId` e o papel `tool`.
2. **Todo request** leva `litellm_session_id` (estável por conversa; o contexto bloqueado tem um id
   próprio, renovado a cada descarte; sem id, um avulso), `cache: {"no-cache": true}` e
   `stream_options.include_usage`. MCP vai como
   `{type:"mcp", server_label, server_url:"litellm_proxy/mcp/<servidor>", require_approval:"always",
   allowed_tools}`.
3. **Laço de ferramentas no app** (`AssistantController.converse`): até **4 voltas**, **8 s** por
   ferramenta (estourou: resultado de erro "demorou demais"), tudo dentro do teto de **120 s** do
   turno; ferramentas da mesma volta correm em paralelo. Passou das 4 voltas: o turno termina com
   "Não consegui concluir o pedido com as consultas que fiz.". O texto continua indo para a tela e
   o TTS em streaming; no primeiro pedido de ferramenta sem texto antes, o app fala uma **frase curta
   de espera** ("Um momento, vou verificar." / "Vou pesquisar."), pela mesma fila do TTS e fora do
   texto/histórico. Cancelar o turno cancela o stream e as chamadas HTTP das ferramentas.
   *Atualizado pelo [ADR 0030](0030-transparencia-modo-agentico.md):* a frase de espera, o preâmbulo
   e cada volta de ferramentas aparecem na tela em itens próprios (fala intermediária e cartão de
   ações), fora do histórico; a voz do turno é uma só (#79).
4. **Histórico:** as mensagens `assistant(tool_calls)` e `tool` só existem dentro do turno; o
   histórico entre turnos segue guardando só pergunta e resposta final (regra do PR #15 intacta: o
   contexto bloqueado continua separado e descartado do mesmo jeito).
5. **Guarda do app (`ToolPolicy`), sempre ativa.** Risco: `READ` (GetLiveContext, GetDateTime,
   HassGet*), `READ_PRIVATE` (calendário/listas), `WRITE_REVERSIBLE` (demais `Hass*`) e
   `SENSITIVE` (scripts, avisos, o resto). **Desconhecida conta como sensível.** Nome resolvido
   pelo prefixo `<servidor>-` dos servidores oferecidos no turno. **Fase 2 = só leitura:** bloqueado
   executa só `READ`; desbloqueado `READ` e `READ_PRIVATE`; escrita/sensível/desconhecida **não
   executam** em nenhum modo — viram resultado de erro claro para o modelo (que explica ao usuário)
   e um aviso na tela. Não há `solicitar_desbloqueio` nem confirmação (Fases 3/4 ampliam
   `allowedRisks` sem mudar a classificação). O request também filtra: `allowed_tools` só com as
   leituras do modo, em todas as grafias (sem namespace, `homeassistant__`/`llm__` e com o prefixo
   do servidor) — nome a mais num allowlist não libera nada.
6. **Instrução de modo** no system prompt a cada turno (bloqueado × desbloqueado), entre o prompt
   base e as instruções opcionais do usuário, mais orientação de uso das ferramentas (GetLiveContext
   com filtros, `buscar_web` para fatos atuais, não repetir ferramenta recusada).
7. **Busca web** como função local `buscar_web(consulta)`, executada pelo app em
   `/v1/search/perplexity_search` (5 resultados, 512 tokens por página) e devolvida como mensagem
   `tool` (título, data, trecho, endereço). Liga/desliga em Configurações → Agente.
8. **Modo padrão out-of-the-box:** uma URL base e uma chave (as da Conexão). Alias pelo estado:
   bloqueado `leve` (campo do Agente), desbloqueado = modelo da Conexão (sugestão `medio` na
   instalação nova); servidores MCP `ha`. A chave precisa ter acesso aos dois aliases e ao MCP.
   **Opção avançada opt-in "Perfis separados para bloqueado e desbloqueado"** (desligada por
   padrão): um cartão por perfil com alias, chave (cifrada no Keystore como a da Conexão; vazia usa a
   da Conexão) e servidores (padrão `ha_leitura` bloqueado, `ha` desbloqueado). A guarda do app
   continua nas duas opções. **"Usar ferramentas" desligado** volta ao turno só texto de antes (sem
   `tools`, sem instrução de modo, modelo da Conexão também bloqueado).
9. **Erros:** sem rede/servidor e 4xx/5xx do chat seguem os avisos atuais (ADR 0020); **422
   `budget_exceeded`** também é **falado** ("O limite de uso do mês acabou…") além do aviso e do tom;
   403/404/5xx/rede/tempo nas ferramentas e `isError` do MCP voltam como **resultado de ferramenta**
   (mensagem curta, nunca o corpo da resposta) e o modelo fala; argumentos inválidos não chamam o
   servidor; resultado maior que 16 mil caracteres é cortado com aviso para filtrar.
10. **Rede e segredos:** os endpoints novos (`OpenAiEndpoints.mcpToolsCall` na raiz da base, sem
    `/v1`, e `OpenAiEndpoints.search`) passam pela política de HTTPS de release (ADR 0014) e pelo
    cliente sem redirect que troque de protocolo. **Sem retry nas ferramentas** (inclusive a busca):
    isto substitui o item 5 do [ADR 0020](0020-politica-de-retry.md), que previa até 3 tentativas na
    busca — não cabe no teto de 8 s por ferramenta. Log só com nome da ferramenta e desfecho; nunca
    chave, argumentos ou resultado.

## Consequências

- **Custo/tokens:** o `allowed_tools` do request **é aplicado** pelo LiteLLM na rota
  `/v1/chat/completions` (validado em 25/12/2026): o `mcp_list_tools` do stream listou só
  `ha-homeassistant__GetLiveContext` e `ha-llm__GetDateTime` (1,6 kB, contra 21 ferramentas e
  ~11 kB no spike); as de escrita nem chegam ao modelo. Se um dia não aplicar, a guarda recusa.
- **Instalações existentes:** o desbloqueado continua com o modelo já salvo; o bloqueado passa a
  usar `leve` — a chave atual precisa ter esse alias ou o usuário ajusta o campo/desliga as
  ferramentas. A instalação nova sugere `medio` no campo Modelo.
- **Testes JVM** cobrem parser SSE, corpo do request, laço/limites/tempo/cancelamento, política por
  modo, endpoints com servidor fake (MockWebServer, sem LLM real nem segredos) e configurações. Os
  e2e (`androidTest`) não mudaram: o servidor fake ignora `tools` e não pede ferramentas.
- **Validação real (25/12/2026, chave `lume-padrao`, `https://litellm.home.tieuil.com.br`):**
  - Emulador API 30 com o APK debug, configurado pela UI (modelo `medio` pré-preenchido), turnos
    por texto desbloqueado: "Quais luzes estão acesas?" → `GetLiveContext` (`domain: light`) por
    `/mcp-rest/tools/call` e resposta coerente com o estado do HA; "Pesquise na web a previsão…" →
    `GetDateTime` + 2× `buscar_web` (5 resultados cada) e resposta em ~12 s; "Acenda a luz da
    cozinha" → o modelo não pediu ferramenta (as de escrita não são oferecidas) e respondeu que só
    consulta, sem nenhuma chamada ao HA.
  - Controlador real + cliente/ferramentas reais na JVM (aparelho bloqueado simulado): `leve`
    funciona com `litellm_session_id` (sem o 400 de sessão), leitura bloqueada em ~9,5 s (2 voltas),
    escrita bloqueada recusada pelo modelo em ~4 s sem chamar o HA, temperatura desbloqueada
    (`medio`, `domain: climate, area: quarto`) em ~4,4 s. O corpo levou `litellm_session_id`
    estável por contexto, `cache.no-cache` e `include_usage`.
  - Custo: ~11 pedidos de chat ≈ **US$ 0,002** no spend da chave (prompt ~1,0–1,8 mil tokens por
    volta com o filtro).
- **Pendente (`verificar`):** perfis separados (`lume-bloqueado`/`lume-desbloqueado`); caminho de
  voz e painel na tela bloqueada no aparelho (A32/S23); a guarda recusando um pedido de escrita
  vindo do modelo real (com o filtro, o modelo não chega a pedir; coberto só nos testes JVM).
