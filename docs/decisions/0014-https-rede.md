# ADR 0014 — Rede: HTTPS obrigatório em release e cleartext só em debug

- **Status:** aprovada (testes JVM, lint e manifests mesclados); validação em aparelho com build
  release `pendente` (`verificar`)
- **Registrado em:** 22/12/2026
- **Evidências:** [AndroidManifest.xml](../../app/src/main/AndroidManifest.xml),
  [debug/AndroidManifest.xml](../../app/src/debug/AndroidManifest.xml),
  [CleartextPolicy.kt](../../app/src/main/java/com/tiago/androidassistant/net/CleartextPolicy.kt),
  [SettingsRepository.kt](../../app/src/main/java/com/tiago/androidassistant/data/SettingsRepository.kt),
  [OpenAiChatClient.kt](../../app/src/main/java/com/tiago/androidassistant/llm/OpenAiChatClient.kt),
  [SettingsScreen.kt](../../app/src/main/java/com/tiago/androidassistant/ui/settings/SettingsScreen.kt),
  [README](../../README.md#decisões)

## Contexto

O manifest principal trazia `android:usesCleartextTraffic="true"` e a validação aceitava
`http://` em qualquer build, para facilitar o LiteLLM local na LAN
([ADR 0003](0003-llm-litellm.md)). O pedido do usuário foi: **sem cleartext; comunicação por
HTTPS; se cleartext for necessário em debug, habilitar apenas em debug.** Em release, tráfego HTTP
expõe conversa e API key na rede; o validador e o cliente também precisam recusar HTTP mesmo que
uma URL antiga tenha ficado salva.

## Decisão

- **Manifest por build type:**
  - `app/src/main/AndroidManifest.xml` usa `android:usesCleartextTraffic="false"` — release só
    aceita HTTPS no sistema.
  - `app/src/debug/AndroidManifest.xml` sobrescreve com
    `android:usesCleartextTraffic="true" tools:replace="android:usesCleartextTraffic"` — cleartext
    **somente** no build debug, para desenvolvimento com LiteLLM local (`http://host:4000` ou
    `adb reverse` em `http://127.0.0.1:8765`). O manifest mesclado foi conferido: release fica
    `false`, debug fica `true`.
- **Política injetável (`CleartextPolicy`):** `HttpsOnly` (padrão, release) ou `AllowCleartext`
  (debug). `AppContainer` escolhe pelo `ApplicationInfo.FLAG_DEBUGGABLE`; a lógica é testável na
  JVM sem `BuildConfig`.
- **Validação e persistência:** `SettingsValidator.validateBaseUrl(raw, policy)` retorna
  `CLEARTEXT_NOT_ALLOWED` para `http://` fora da política (e `INVALID_URL` para URL com query ou
  fragment), com mensagem clara em pt-BR na tela (“HTTP sem criptografia não é permitido. Use uma
  URL https://.”). `SettingsRepository.save` rejeita `http://` em release; em debug aceita e
  mostra aviso de cleartext só para desenvolvimento. URL `http://` salva por uma build
  debug/versão anterior é validada já em `LaunchedEffect` ao abrir Configurações em release
  (erro imediato, não só ao salvar/testar) e não é usada pelo cliente, que recusa antes de fazer a
  requisição.
- **Cliente e endpoints:** `OpenAiChatClient` recebe a mesma política (padrão `HttpsOnly`) e
  rejeita HTTP com erro de protocolo antes da rede. `OpenAiEndpoints` centraliza a montagem dos
  endpoints OpenAI-compatible — **LLM** `/v1/chat/completions`, **TTS** `/v1/audio/speech` e
  **STT** `/v1/audio/transcriptions` — com `HttpUrl.newBuilder().addPathSegment` e aplicando a
  política em todos; URL base com query/fragment é rejeitada para não gerar endpoint errado. Os
  testes cobrem os três em release (rejeita `http://`, aceita `https://`) e em debug (aceita
  `http://`). LLM, TTS (PR #10) e STT (PR #12) usam a URL base configurada com
  `OpenAiEndpoints.chatCompletions`/`audioSpeech`/`audioTranscriptions`, a `cleartextPolicy` do
  `AppContainer` nos clientes (`OpenAiChatClient`/`RemoteSpeechClient`/`OpenAiTranscriptionClient`)
  e `validateBaseUrl` com a política em Configurações. Os downloads de modelos (Whisper/VAD,
  openWakeWord, KWS) já usam URLs `https://` fixas nos catálogos.
- **Redirects que trocam de protocolo (PR #10):** o OkHttp segue redirects por padrão, inclusive
  https→http. No mesmo host ele reenvia o `Authorization`, então a chave iria em claro,
  contornando a política acima. Os clientes com chave (`OpenAiChatClient` e `OpenAiSpeechClient`)
  usam `followSslRedirects(false)`: um 3xx para outro protocolo não é seguido e vira erro HTTP. No
  TTS, a frase cai para a voz do aparelho. Redirects no mesmo protocolo continuam funcionando.
  Testes de redirect bloqueado estão em `OpenAiChatClientTest` e `OpenAiSpeechClientTest`. O
  `OpenAiTranscriptionClient` (STT, PR #12) é mais restrito: com `followRedirects(false)` e
  `followSslRedirects(false)` não segue nenhum 3xx (o WAV também iria a outro destino); o 3xx vira
  erro de protocolo e o comando cai no Whisper do aparelho — teste 307/308 sem segunda requisição em
  `OpenAiTranscriptionClientTest`. Os downloads de modelos sem chave (`ModelHttpClient`)
  seguem com os redirects padrão (GitHub → CDN, sempre `https://`).
- **Testes:** `SettingsRepositoryTest` (URL http vs https em release/debug, query/fragment e save
  bloqueado), `OpenAiChatClientTest` (release rejeita antes de qualquer requisição),
  `OpenAiEndpointsTest` (LLM/TTS/STT e query/fragment) e `ManifestCleartextTest` (manifest
  principal `false`, overlay debug `true` com `tools:replace`; manifest mesclado conferido:
  release `false`/debug `true`). `mise run check`, `compileDebugAndroidTestKotlin` e os manifests
  de release passam.

## Alternativas e consequências

- **Network Security Config em `res/xml`** (com override `src/debug/res/xml`): equivalente, mas
  exigiria mais um recurso e override de arquivo; `usesCleartextTraffic` por manifest overlay é
  direto e explícito para o único caso (debug).
- **Manter HTTP em LAN/Tailscale em release:** descartado. Para usar fora do aparelho em release,
  o LiteLLM precisa de HTTPS (ex.: proxy reverso com TLS ou Tailscale Serve/HTTPS); o exemplo
  `http://host:4000` fica restrito ao build debug.
- **Privacidade:** em release a API key e o texto da conversa não trafegam mais sem criptografia;
  em debug o aviso na tela deixa claro que `http://` é só desenvolvimento. A API key continua
  cifrada no Keystore ([ADR 0002](0002-segredos-identidade.md)). STT/TTS remotos, quando ativados,
  enviam áudio/texto ao endpoint configurado e seguem a mesma exigência de HTTPS
  ([ADR 0005](0005-stt.md), [ADR 0006](0006-tts.md)).

## Links

- [ADR 0003 — LLM via LiteLLM](0003-llm-litellm.md)
- [PR #17 — HTTPS obrigatório em release e cleartext só em debug](https://github.com/tiheat/lume-android-assistant/pull/17)
- [README — Decisões](../../README.md#decisões)
- [Validação manual no aparelho](../validacao-manual-aparelho.md) (configurações e checklist com o LiteLLM real)
