# ADR 0003 — LLM via LiteLLM (OpenAI-compatible, SSE)

- **Status:** aprovada — validação de ponta a ponta com LiteLLM real no A32 (`verificar`)
- **Registrado em:** 22/12/2026
- **Evidências:** [OpenAiChatClient.kt](../../app/src/main/java/com/tiago/androidassistant/llm/OpenAiChatClient.kt),
  [LlmModels.kt](../../app/src/main/java/com/tiago/androidassistant/llm/LlmModels.kt),
  [VoiceSystemPrompt.kt](../../app/src/main/java/com/tiago/androidassistant/llm/VoiceSystemPrompt.kt),
  [SettingsScreen.kt](../../app/src/main/java/com/tiago/androidassistant/ui/settings/SettingsScreen.kt),
  [AndroidManifest.xml](../../app/src/main/AndroidManifest.xml), [README](../../README.md#fluxo)

## Contexto

O assistente precisa conversar com um LLM configurável, tipicamente um LiteLLM local/remoto
exposto com API OpenAI-compatible. O aparelho faz wake word, VAD e transcrição localmente; nesta
etapa só o texto da conversa sai do aparelho.

## Decisão

- **Cliente OpenAI-compatible:** `OpenAiChatClient` faz `POST {baseUrl}/v1/chat/completions` com
  `stream: true` e lê SSE (`data: {...}` até `data: [DONE]`). `baseUrl` aceita com/sem barra final
  e com/sem sufixo `/v1`; envia `Authorization: Bearer <apiKey>` quando há chave; erros tipados
  (`Http`, `Network`, `Timeout`, `Protocol`); cancelamento da coroutine cancela a chamada OkHttp.
- **Configurável no app:** URL base, modelo, API key (opcional, cifrada — [ADR 0002](0002-segredos-identidade.md))
  e system prompt personalizado em Configurações, com **Testar conexão**. Exemplos: LiteLLM em
  `http://host:4000` (LAN) ou servidor local com `adb reverse tcp:8765 tcp:8765` e URL
  `http://127.0.0.1:8765`.
- **Prompt de voz:** `VoiceSystemPrompt.BASE` pede português brasileiro natural, texto simples,
  sem markdown/emojis/links; o prompt personalizado é acrescentado ao final sem removê-lo.
- **Histórico e limites:** só em memória; últimas 10 trocas completas vão ao LLM; a tela guarda
  até 100 mensagens; **Limpar** zera tudo; resposta cancelada no meio não entra no contexto.
  `replyTimeoutMs` de 120 s para Thinking + Speaking; sem barge-in (microfone fechado enquanto
  transcreve/pensa/fala); foco de áudio `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` (`USAGE_ASSISTANT`)
  da wake word até voltar a escutar; foco recusado (ligação) mantém resposta só na tela, sem
  bipe/tom/fala.
- **HTTP em claro:** `android:usesCleartextTraffic="true"` no manifest, para permitir o LiteLLM
  local na rede doméstica (`http://host:4000`) durante o desenvolvimento/uso pessoal.
- **Acesso remoto:** diretriz do projeto é acessar o LiteLLM de fora de casa por **Tailscale**
  (VPN), sem expor o endpoint na internet. Não há configuração de Tailscale versionada no
  repositório — `verificar` na máquina/servidor.

## Alternativas e consequências

- **HTTP sem TLS:** simples para LAN/Tailscale, mas tráfego e chave viajam sem criptografia na
  rede local; não usar em rede não confiável. `usesCleartextTraffic` fica habilitado no manifest.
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
- [README — Teste manual](../../README.md#teste-manual-galaxy-a32-android-13)
- [PR #2 — prompt de voz e sanitização](https://github.com/tiheat/android-assistant/pull/2)
- [PR #4 — testes de borda do cliente LLM](https://github.com/tiheat/android-assistant/pull/4)
