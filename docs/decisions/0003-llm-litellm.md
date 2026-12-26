# ADR 0003 — LLM via LiteLLM (OpenAI-compatible, SSE)

- **Status:** aprovada — validação de ponta a ponta com LiteLLM real no A32 (`verificar`)
- **Registrado em:** 22/12/2026
- **Evidências:** [OpenAiChatClient.kt](../../app/src/main/java/com/tiago/androidassistant/llm/OpenAiChatClient.kt),
  [LlmModels.kt](../../app/src/main/java/com/tiago/androidassistant/llm/LlmModels.kt),
  [VoiceSystemPrompt.kt](../../app/src/main/java/com/tiago/androidassistant/llm/VoiceSystemPrompt.kt),
  [SettingsScreen.kt](../../app/src/main/java/com/tiago/androidassistant/ui/settings/SettingsScreen.kt),
  [OpenAiChatClientTest.kt](../../app/src/test/java/com/tiago/androidassistant/llm/OpenAiChatClientTest.kt),
  [OpenAiChatClientEdgeTest.kt](../../app/src/test/java/com/tiago/androidassistant/llm/OpenAiChatClientEdgeTest.kt),
  [AssistantControllerTest.kt](../../app/src/test/java/com/tiago/androidassistant/core/AssistantControllerTest.kt),
  [AndroidManifest.xml](../../app/src/main/AndroidManifest.xml), [README](../../README.md#fluxo)

## Contexto

O assistente precisa conversar com um LLM configurável, tipicamente um LiteLLM local/remoto
exposto com API OpenAI-compatible. O aparelho faz wake word, VAD e transcrição localmente; nesta
etapa só o texto da conversa sai do aparelho.

## Decisão

- **Cliente OpenAI-compatible:** `OpenAiChatClient` faz `POST {baseUrl}/v1/chat/completions` com
  `stream: true` e lê SSE (`data: {...}` até `data: [DONE]`). `baseUrl` aceita com/sem barra final
  e com/sem sufixo `/v1`; envia `Authorization: Bearer <apiKey>` quando há chave; erros tipados
  (`Http`, `Stream`, `Network`, `Timeout`, `Protocol`); cancelamento da coroutine cancela a chamada
  OkHttp. Eventos `data: {"error":{...}}` no meio do SSE lançam `LlmException.Stream` com a
  mensagem do servidor (limitada) em vez de descartar o evento; `finish_reason` diferente de
  `stop` (`length`, `content_filter` etc.) também vira `LlmException.Stream`, e `stop` encerra o
  stream. Em `LlmException.Http`, o corpo fica fora de `message` e só vai para o log de
  diagnóstico em build debug (em release o log registra só `HTTP <status>`); um evento SSE
  inválido vira `Protocol` com mensagem genérica ao usuário e o fragmento bruto só em
  `diagnostic`/log de diagnóstico em build debug. A tela recebe aviso curto em pt-BR por status
  (401/403 chave inválida, 404 modelo não encontrado, 429 limite, 5xx servidor) — PR #21.
- **Configurável no app:** URL base, modelo, API key (opcional, cifrada — [ADR 0002](0002-segredos-identidade.md))
  e system prompt personalizado em Configurações, com **Testar conexão**. Em release a URL base
  precisa ser `https://` (ex.: `https://litellm.exemplo` ou via Tailscale/HTTPS); em build debug
  `http://host:4000` (LAN) ou `adb reverse tcp:8765 tcp:8765` com `http://127.0.0.1:8765` são
  aceitos com aviso ([ADR 0014](0014-https-rede.md)).
- **Prompt de voz:** `VoiceSystemPrompt.BASE` pede português brasileiro natural, texto simples,
  sem markdown/emojis/links; o prompt personalizado é acrescentado ao final sem removê-lo.
- **Histórico e limites:** só em memória; últimas 10 trocas completas vão ao LLM; a tela guarda
  até 100 mensagens; **Limpar** zera tudo; resposta cancelada no meio não entra no contexto.
  `replyTimeoutMs` de 120 s para Thinking + Speaking; sem barge-in (microfone fechado enquanto
  transcreve/pensa/fala); foco de áudio `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` (`USAGE_ASSISTANT`)
  da wake word até voltar a escutar; foco recusado (ligação) mantém resposta só na tela, sem
  bipe/tom/fala. **Atualizado pelo [ADR 0031](0031-interacao-continua-e-modalidade.md):** com o texto da resposta completo, a fala segue em cauda com o KWS reaberto (barge-in pela wake word, com defesas contra eco) e o texto digitado é aceito; o microfone continua fechado enquanto o texto ainda chega.
- **HTTPS em release, HTTP só em debug:** o manifest principal usa
  `android:usesCleartextTraffic="false"`; apenas o overlay `src/debug/AndroidManifest.xml` libera
  cleartext para desenvolvimento local. `SettingsValidator`, `SettingsRepository` e
  `OpenAiChatClient` recusam `http://` em release (mensagem clara em pt-BR) e a URL base é
  validada também para os endpoints de TTS/STT que usarem `OpenAiEndpoints`
  ([ADR 0014](0014-https-rede.md)).
- **Falhas cobertas por e2e ([ADR 0017](0017-testes-e2e-ci.md)):** orçamento estourado do
  LiteLLM (HTTP 422 `budget_exceeded`) tem aviso próprio, distinto do 429; o cancelamento aborta a
  chamada na hora mesmo com o servidor travado (antes esperava o `readTimeout`); o app não faz
  retry (o OkHttp reenvia uma vez em queda de conexão sem resposta — mantido por decisão do usuário,
  ADR 0017).
- **Acesso remoto:** diretriz do projeto é acessar o LiteLLM de fora de casa por **Tailscale**
  (VPN), sem expor o endpoint na internet. Não há configuração de Tailscale versionada no
  repositório — `verificar` na máquina/servidor.

## Alternativas e consequências

- **HTTP sem TLS:** simples para LAN/Tailscale, mas tráfego e chave viajavam sem criptografia;
  descartado em release — só o build debug mantém a exceção com aviso
  ([ADR 0014](0014-https-rede.md)). Para acesso remoto, usar HTTPS (proxy reverso/Tailscale Serve).
- **Streaming SSE:** a resposta aparece enquanto chega e alimenta o TTS frase a frase
  ([ADR 0006](0006-tts.md)); em troca, o cliente precisa tratar chunks parciais, erros no meio do
  stream e cancelamento.
- **Privacidade:** hoje só texto vai ao LLM. As frentes em andamento de STT e TTS via LiteLLM
  ([ADR 0005](0005-stt.md), [ADR 0006](0006-tts.md)) mudam isso quando ativadas; por isso o
  fallback on-device é obrigatório nessas frentes.
- **Validação:** há teste manual documentado no README e testes JVM (`OpenAiChatClientTest`,
  `OpenAiChatClientEdgeTest` do PR #4). A nota de estado de 22/12/2026 não registra o teste ao vivo
  completo no A32 com LiteLLM real (`verificar`; o backlog do projeto ainda tinha esse item em
  aberto).

## Links

- [README — Fluxo e decisões](../../README.md#fluxo)
- [Validação manual no aparelho](../validacao-manual-aparelho.md) (configurações e checklist com o LiteLLM real)
- [PR #2 — prompt de voz e sanitização](https://github.com/tiheat/lume-android-assistant/pull/2)
- [PR #4 — testes de borda do cliente LLM](https://github.com/tiheat/lume-android-assistant/pull/4)
