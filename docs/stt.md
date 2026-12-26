# Transcrição (STT)

O comando falado depois da wake word ("oi, Lume") é recortado pelo Silero VAD e transcrito por um de
dois caminhos, escolhido em **Configurações → Transcrição da fala**:

| Modo | Como | Privacidade | Precisão (medida abaixo) |
|---|---|---|---|
| **No aparelho** (padrão) | Whisper tiny multilíngue INT8 (sherpa-onnx 2.0.4), `language=pt`, greedy | o áudio não sai do celular | ruim com voz real/sotaque/campo distante |
| **LiteLLM** | `POST {URL base}/v1/audio/transcriptions` (multipart) com a URL base e a API key do LLM | o áudio de cada comando vai ao LiteLLM e de lá ao provedor do modelo | acerta as frases testadas, ~0,6–1,9 s |

No modo LiteLLM o Whisper do aparelho é a **reserva**: se o servidor falhar (rede, timeout,
HTTP, modelo sem áudio), o mesmo áudio é transcrito no aparelho e a tela avisa
"Servidor de transcrição indisponível; usei a do aparelho." (sem tom de erro; host e mensagem
técnica só no log). O Whisper local só é carregado nessa hora, para não segurar ~100 MB nativos
quando o servidor responde. Por isso os modelos on-device continuam sendo baixados na 1ª escuta.

Depois de **erro de rede, timeout ou gateway fora (502/503/504)** o remoto fica **em pausa por
60 s** (`RemoteSttCooldown`, como no TTS via LiteLLM): nesse período os comandos vão direto ao
Whisper do aparelho, que já carrega junto com a captura, sem esperar o servidor de novo. Erros de
configuração (401, 400, modelo sem áudio) caem na reserva mas não pausam. Um sucesso zera a pausa.

## Configurar

1. Configurações: preencha **URL base** e **API key** do LiteLLM (as mesmas do LLM). Em release a
   URL precisa ser `https://` (`http://` só no build debug, como no chat; ver
   [ADR 0014](decisions/0014-https-rede.md)).
2. **Transcrição da fala → LiteLLM**. **Modelo de transcrição**: `openai/gpt-transcribe`
   (padrão; o melhor do LiteLLM do usuário). Outros que o servidor expõe:
   `openai/gpt-4o-mini-transcribe`, `transcricao` (alias). Campo vazio volta ao padrão.
3. **Testar transcrição** manda 0,5 s de silêncio ao endpoint: valida URL, chave e se o
   modelo aceita áudio (um modelo de chat volta "does not support audio transcription").
4. **Salvar**. O modo é relido a cada comando: não precisa reiniciar a escuta.

### Contrato com o servidor

```
POST /v1/audio/transcriptions          Authorization: Bearer <API key>
multipart/form-data:
  file=audio.wav (audio/wav, PCM16 mono 16 kHz, cabeçalho RIFF de 44 bytes)
  model=openai/gpt-transcribe
  language=pt
  response_format=json
→ 200 {"text":"Qual é a previsão do tempo para amanhã em São Paulo?", ...}
```

Texto vazio (`{"text":""}`) é tratado como "sem fala" (não cai na reserva). Resposta em texto
puro também é aceita. Erros `{"error":{"message":…}}` viram um aviso curto com a 1ª linha.
Timeouts: conexão 5 s, leitura/escrita 10 s, total 12 s (a latência medida é 0,6–1,9 s).
Redirecionamentos não são seguidos (`followRedirects`/`followSslRedirects` desligados): um 3xx —
inclusive `https://` → `http://` — vira erro de protocolo e o comando cai no aparelho, sem
reenviar o WAV nem a API key a outro destino. Configure a URL base final.
Cancelar a interação cancela o HTTP.

Validado no LiteLLM do usuário (dez/2026): `openai/gpt-transcribe`, `transcricao` e
`openai/gpt-4o-mini-transcribe` respondem 200 com `json` e `text`; modelo inexistente → 400
"no healthy deployments"; modelo de chat → 400 "does not support audio transcription"; chave
inválida → 401. Para outro servidor LiteLLM sem modelo de áudio, adicione um ao `model_list`:

```yaml
model_list:
  - model_name: openai/gpt-transcribe
    litellm_params:
      model: openai/gpt-4o-transcribe   # ou whisper-1, groq/whisper-large-v3…
      api_key: os.environ/OPENAI_API_KEY
    model_info:
      mode: audio_transcription
```

e valide com:

```bash
curl -s -H "Authorization: Bearer $LITELLM_KEY" -F file=@frase.wav \
  --form-string model=openai/gpt-transcribe --form-string language=pt \
  --form-string response_format=json "$LITELLM_URL/v1/audio/transcriptions"
```

Teste JVM ao vivo opcional (pulado sem as variáveis; a chave é lida de arquivo e não é impressa):

```bash
STT_LIVE_URL=https://litellm.exemplo STT_LIVE_KEY_FILE=~/caminho/da/chave \
STT_LIVE_WAVS=/abs/frase1.wav:/abs/frase2.wav \
./gradlew testDebugUnitTest --tests '*LiteLlmTranscriptionLiveTest*' --rerun
```

## Investigação da baixa precisão (dez/2026)

Pipeline: `AudioCapture` (`VOICE_RECOGNITION`, 16 kHz mono, sem resampling) → Silero VAD
(limiar 0,5, silêncio 0,5 s, fala mín. 0,25 s, máx. 20 s) → Whisper tiny INT8, idioma forçado
`pt`, `task=transcribe`, greedy, sem prompt.

Causas encontradas, da maior para a menor:

1. **Modelo pequeno demais para voz real.** Nas 47 janelas de 30 s gravadas no A32
   (`files/diag/collect`, campo distante, TV ao fundo), "Hey Jarvis" sai do tiny como
   "Jaives!", "HJRB", "Rejearves", "Rejevens!"; o base acerta às vezes ("Hey Javis",
   "Rei de arbis"); o small quase sempre ("Rei Jarvis."). O `openai/gpt-transcribe` acertou
   todos os trechos com fala ("Rei Jarvis.", "Por que você fez café agora?" — o tiny deu
   "Por que é isso, fez que a feba?").
2. **O VAD cortava a 1ª palavra.** O segmento do Silero começa 130–260 ms depois da fala
   real. Com voz sintetizada pt-BR: "Quanto é 23 vezes 47?" → "é 23 vezes 47.",
   "Manda uma mensagem…" → "e dá uma mensagem…", "Qual é a previsão…" → "é a previsão…".
   Com 0,3 s de pre-roll a palavra volta ("quanto é 23 vezes 47?", "manda uma mensagem…").
   **Corrigido** para os dois modos: `VoiceActivityDetector` guarda um histórico circular e
   cola 300 ms anteriores ao segmento (`VadConfig.prerollSec`).
3. **Teto de tokens do sherpa-onnx.** O padrão `max_tokens_per_second=6` do greedy search
   corta frases rápidas em português ("decode stopped at the token limit"). **Corrigido**:
   o stream do Whisper usa 15 (`WHISPER_MAX_TOKENS_PER_SECOND`); o teto absoluto de 224 segue.

Idioma já era forçado (`pt`), sem resampling (captura nativa a 16 kHz) — não eram causa.

### Modelo on-device maior?

Medido no Mac (sherpa-onnx 2.0.4, 4 threads, 558 s de áudio real) e estimado para o A32 pela
razão com o tiny (RTF 0,33 medido no A32):

| Modelo INT8 | Download | RTF Mac | RTF A32 (estimado) | 5 s de fala no A32 |
|---|---|---|---|---|
| tiny (atual) | ~104 MB | 0,032 | 0,33 (medido) | ~1,7 s |
| base | ~160 MB | 0,060 | ~0,6 | ~3 s |
| small | ~375 MB | 0,140 | ~1,4 | ~7 s, mais RAM |

O small é o único on-device que chega perto do remoto em precisão, mas fica lento demais e
pesado para o A32 (4 GB). O base melhora pouco no áudio real. Por isso a melhoria principal é
o LiteLLM, com o tiny (agora com pre-roll e teto de tokens corrigidos) como reserva/offline.
Os números do A32 são estimativa, não medição.

Scripts da comparação (Python com `sherpa-onnx` e `numpy`) não estão no repositório; os
trechos de áudio do usuário não são versionados.
