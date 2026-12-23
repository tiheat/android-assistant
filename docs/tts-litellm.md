# Voz pelo LiteLLM (TTS remoto)

O app fala as respostas com o TTS do Android (padrão) ou com o `/v1/audio/speech` do LiteLLM, escolhido em **Configurações → Voz**. A URL base e a API key são as da seção **Conexão** (as mesmas do LLM). A URL é montada por `OpenAiEndpoints.audioSpeech` com a mesma política de rede do LLM: em release só `https://`; o build de debug aceita `http://` para LiteLLM local ([ADR 0014](decisions/0014-https-rede.md)).

## Como funciona

`StreamingTts` continua quebrando a resposta em frases (`SentenceChunker`), sanitizando (`SpeechTextSanitizer`) e dividindo frases longas em trechos de até 240 caracteres (`TtsTimeoutPolicy.splitForSpeech`, padrão `TtsTimeouts.Default`). O sintetizador passou a ser o `RemoteTtsSynthesizer`, que:

- pede cada frase ao LiteLLM assim que ela fecha (`response_format: pcm`, PCM 16-bit mono 24 kHz, sem decodificador no aparelho) e toca no `AudioTrack` (`USAGE_ASSISTANT`);
- baixa as próximas frases enquanto a atual toca (até 2 pedidos ao mesmo tempo) e toca sempre na ordem;
- para tudo na hora em `stop()` (Fechar, Cancelar, nova pergunta, teto de tempo): cancela os pedidos HTTP, corta o áudio e para o TTS do aparelho;
- cai para o TTS do aparelho quando o motor é "No aparelho", a URL é inválida, o pedido falha (HTTP, rede, timeout, formato inesperado) ou o AudioTrack falha. Depois de uma falha, as frases seguintes vão direto para o aparelho por 60 s (ou até tocar em "Salvar voz"), para não esperar um timeout por frase. Falha do remoto com fallback bem-sucedido não mostra aviso.

### Voz mista numa mesma resposta

O fallback é por frase. Se uma frase falha no meio de uma resposta, ela e as seguintes (durante o cooldown) saem na voz do Android, e as frases já baixadas do LiteLLM continuam na voz remota. Por isso uma resposta pode alternar entre as duas vozes. A ordem é sempre a da resposta: uma frase remota só toca depois que a fala do aparelho anterior terminou, e vice-versa.

### Timeout

- **Conexão:** 5 s. Sem rede ou com o servidor fora do ar, o trecho cai para o aparelho logo.
- **Chamada inteira:** `callTimeoutFor(texto)` = 60 ms por caractere, mínimo de 8 s (trechos de até ~130 caracteres) e máximo de 30 s.
  - O proxy não faz streaming: o primeiro byte só chega com o trecho inteiro gerado. Por isso o teto cresce com o texto, com margem de ~4x o medido (≈2,5 s para 150 caracteres).
  - Com os trechos de até 240 caracteres do `StreamingTts`, o teto na prática fica entre 8 e 14,4 s. Os 30 s só valem para quem chama o cliente direto.
- **Decisão:** escalar o timeout em vez de quebrar mais as frases no caminho remoto. Quebrar no meio da frase muda a entonação e cria pausas artificiais.
- **Orçamento do `StreamingTts`:** a espera total continua limitada pela soma dos prazos dos trechos (P2-6: 12 s + 50 ms/caractere, entre 15 e 60 s por trecho) e pelos 120 s do controlador.
  - Num servidor muito lento, perto do timeout, um trecho longo que cai para o aparelho pode estourar esse orçamento.
  - Nesse caso o app mostra "Sem voz: Tempo esgotado na fala" e volta a escutar. Isso não é medido no A32 (`verificar`).

### Configuração na primeira frase

O motor e a voz são lidos a cada trecho, já dentro da fila, com a ordem mantida. Logo após abrir o app, antes da primeira leitura do DataStore, o `AppContainer` espera essa leitura (até 2 s) em vez de assumir o padrão "No aparelho". Assim a primeira frase já sai no LiteLLM quando ele está configurado. Se a leitura falhar ou passar de 2 s, o trecho sai na voz do aparelho.

### Rede e logs

- A URL passa pela mesma política de HTTPS do LLM ([ADR 0014](decisions/0014-https-rede.md)).
- Redirects que trocam de protocolo (`https`→`http` ou o inverso) não são seguidos (`followSslRedirects(false)`). O OkHttp reenviaria o `Authorization` no mesmo host, então a chave poderia ir em claro. O 3xx vira erro HTTP e o trecho cai para o aparelho.
- No log do fallback aparece só `HTTP <status>`. O trecho do corpo da resposta (até 300 caracteres) só é logado no build debug.

### Formato do áudio

O formato é decidido pelo `Content-Type`. `audio/mpeg`, `audio/ogg`, `audio/opus`, `application/json` e `text/*` são recusados. `RIFF` é tratado como WAV (o cabeçalho é removido). O resto é PCM cru, e os bytes não são inspecionados, porque qualquer sequência (`FF FF`, `FF E0`, `7B`...) pode ser uma amostra válida.

### Erros na amostra

"Ouvir amostra" mostra mensagens em pt-BR por tipo de falha (`remoteTtsUserMessage`, strings `tts_error_*`), como chave recusada, modelo não encontrado, limite de uso, sem conexão ou demora. Nunca mostra o corpo cru da resposta do provedor.

## Configurações → Voz

Seção do Design System da Lume ([padrão de Configurações](design/lume-v2/README.md#configurações-extensíveis)), entre **Escuta** e **Conexão**:

1. **Voz do assistente:** motor em `LumeSegmented` (No aparelho / LiteLLM) com selo do motor. Com LiteLLM, há um `LumeNotice` de privacidade e custo.
2. **Estilo do Lume:** `LumeOptionList` com Lume, Suave e Animado. Voz ou tom fora dos estilos mostram o selo "Personalizado".
3. **Voz e tom:** voz atual + "Escolher outra voz (13)" (`LumeExpandable` com `LumeOptionList`), tom/instruções e modelo em `LumeTextField`.
4. **Ações:** "Salvar voz" (`PRIMARY`) e "Ouvir amostra" (`SOFT`, toca sem salvar, com a URL e a chave atuais de Conexão), com o resultado em `LumeNotice`.

Previews e prints: telas `settings-voice-device`, `settings-voice-litellm` e `settings-voice-custom` do `LumePreviewCatalog`. Os prints estão em [design/lume-v2/previews/](design/lume-v2/previews/).

## LiteLLM do usuário (verificado em 22/12/2026)

- Modelo `openai/gpt-4o-mini-tts` (modo `audio_speech`) já existe; nada a adicionar.
- Vozes aceitas: alloy, ash, ballad, coral, echo, fable, onyx, nova, sage, shimmer, verse, marin, cedar.
- Formatos: pcm, wav, mp3, opus funcionam. O proxy **não faz streaming**: o primeiro byte chega junto com o fim (≈1,8–2,7 s por frase), por isso o app pede por frase com prefetch.

Para outro servidor LiteLLM, adicione ao `config.yaml`:

```yaml
model_list:
  - model_name: openai/gpt-4o-mini-tts
    litellm_params:
      model: openai/gpt-4o-mini-tts
      api_key: os.environ/OPENAI_API_KEY
    model_info:
      mode: audio_speech
```

## Estilos do Lume

| Estilo | Voz | Tom |
| --- | --- | --- |
| Lume (padrão) | marin | calmo, caloroso e próximo, ritmo moderado |
| Suave | sage | mais lento e baixo, sereno |
| Animado | coral | mais alegre e ágil, sem perder o calor |

Os textos completos ficam em `VoicePresets` (`data/VoiceSettings.kt`). Mudar a voz ou o texto de tom vira "Personalizado". "Ouvir amostra" toca a configuração da tela sem salvar.

## Privacidade e custo

Com o LiteLLM, o texto de cada resposta sai do aparelho para o servidor LiteLLM e o provedor da voz (OpenAI), com custo por uso. Com "No aparelho", nada sai do aparelho.
