# ADR 0004 — Wake word: openWakeWord `hey_jarvis`

- **Status:** validada (Galaxy A32, histórico) — **substituída** em 26/12/2026 pelo
  [ADR 0027](0027-wake-word-oi-lume-microwakeword.md): o "Hey Jarvis" (openWakeWord) e o KWS sherpa
  foram **removidos** do app na issue [#90](https://github.com/tiheat/lume-android-assistant/issues/90);
  a única wake word é "oi, Lume" (microWakeWord v3, experimental). Este registro fica como histórico.
- **Registrado em:** 22/12/2026
- **Evidências (até a issue #90; arquivos removidos, ver o histórico do git):** `OpenWakeWord.kt`,
  `OwwModelStore.kt`,
  [WakeDiagRecorder.kt](../../app/src/main/java/com/tiago/androidassistant/core/WakeDiagRecorder.kt),
  [AppContainer.kt](../../app/src/main/java/com/tiago/androidassistant/AppContainer.kt),
  [mise.toml](../../mise.toml),
  [PR #1](https://github.com/tiheat/lume-android-assistant/pull/1),
  [PR #13](https://github.com/tiheat/lume-android-assistant/pull/13)

## Substituição (issue #90, 26/12/2026)

O usuário decidiu trocar o "Hey Jarvis" (ambíguo com a identidade do Lume) pelo "oi, Lume" e
**remover o openWakeWord por completo**, sem rollback: motor (`OpenWakeWordDetector`,
`OnnxOwwInference`), catálogo/download (`OwwModelStore`, `filesDir/models/oww-0.5.1/`), KWS sherpa
(`SherpaKwsWakeWordDetector`, `KwsModelStore`, `keywords.txt`), `WakeEngine`, ORT Java
(`onnxruntime-android`/JVM 1.28.0), WAVs `hey_jarvis_*`, `mise run oww-models`/`wake-score` e os
avisos CC BY-NC-SA 4.0. Os modelos antigos já baixados ficam órfãos em `filesDir/models/oww-0.5.1/`
e `kws-*` em aparelhos que usaram versões anteriores (não são lidos; somem ao limpar os dados do
app). Motor novo, paridade, riscos e passos no A32: [ADR 0027](0027-wake-word-oi-lume-microwakeword.md#integração-no-app-issue-90).

## Contexto

A wake word precisa rodar offline, com a tela apagada, e reconhecer a voz real do usuário em
português brasileiro sem disparar com fala comum. A evolução avaliada foi: **Porcupine** (descartado
na pesquisa inicial por exigir AccessKey e ter free tier incerto — fonte: notas de projeto, não há
registro no repo; `verificar`), depois **KWS open-vocabulary do sherpa-onnx** (implementado como
primeiro motor), e por fim **openWakeWord**.

## Decisão

- **Motor padrão:** openWakeWord v0.5.1 com o modelo pré-treinado `hey_jarvis_v0.1`
  (`WakeEngine.OPEN_WAKE_WORD` no `AppContainer`), rodando sobre ONNX Runtime Java oficial
  `onnxruntime-android` 1.28.0 (nos testes JVM, `onnxruntime` desktop com a mesma API).
- **Por que substituiu o KWS sherpa:** o KWS gigaspeech 3.3M/zh-en disparava com TTS mas não com
  a voz real do usuário no A32 (0–1 de 3 falas claras, mesmo com limiar/boost baixos) e tinha
  falsos positivos em frases em português. No mesmo conjunto offline (3 falas reais, 3 TTS, 11
  negativos em pt), o openWakeWord acertou 3/3 reais (scores 0,86–0,98) e 3/3 TTS, com negativos
  ≤ 0,21 (README). Na calibração no A32 (nota de estado de 22/12/2026): **4 detecções reais com
  pico 0,97–0,99** e **vídeo de 10 min sem falso positivo (maior score 0,168)** — `verificar`
  registro formal dessa medição.
- **Limiar e ritmo:** dispara com score ≥ `OwwConfig.threshold` = **0,5** e refratário de 1,5 s;
  `files/diag/wake.conf` permite ajustar o limiar em runtime sem recompilar (build debuggable).
  Processa blocos de 1280 amostras (80 ms), mel-espectrograma das últimas 1280 + 480, embedding de
  96 e classificador sobre os últimos 16 embeddings (~1,3 s), com scores idênticos à referência
  Python no WAV real. Alimentado pelo mesmo `AudioRecord` (fan-out do `AudioCapture`).
- **Licença e distribuição:** os três modelos pré-treinados do openWakeWord v0.5.1 usados pelo app
  (`hey_jarvis_v0.1.onnx`, `melspectrogram.onnx` e `embedding_model.onnx`) são © David Scripka,
  **CC BY-NC-SA 4.0** (uso não comercial, atribuição, derivados sob a mesma licença), conforme a
  seção License do README oficial (que licencia **todos** os modelos pré-treinados incluídos sob
  CC BY-NC-SA 4.0; o backbone `embedding_model.onnx` deriva do `speech_embedding` do Google, mas o
  arquivo distribuído no openWakeWord está sob CC BY-NC-SA 4.0). O código do openWakeWord é
  Apache-2.0; `OpenWakeWordDetector`/`OnnxOwwInference` são adaptação/reimplementação em Kotlin do
  pipeline de inferência, com crédito preservado no cabeçalho de `OpenWakeWord.kt` e em
  `licenses/OpenWakeWord-NOTICE.txt`. Por isso **nenhum modelo vai no repositório nem no APK**: o
  app baixa os 3 arquivos em runtime do GitHub Releases v0.5.1 para `filesDir/models/oww-0.5.1/`,
  com URL, tamanho e SHA-256 fixados em `OwwModelCatalog` (ver [ADR 0012](0012-modelos-e-binarios.md),
  [THIRD_PARTY_NOTICES.md](../../THIRD_PARTY_NOTICES.md) e [ADR 0015](0015-licencas-e-atribuicoes.md)).
- **ONNX Runtime único no APK:** o sherpa-onnx (VAD/Whisper) usa a variante do AAR com ORT
  **linkado estático** (`sherpa-onnx-static-link-onnxruntime-2.0.4.aar`), que embute **ONNX Runtime
  1.28.2** no JNI do sherpa; o ORT Java do openWakeWord é **1.28.0** (versões separadas em
  `THIRD_PARTY_NOTICES.md`; evidência `1.28.2`/`VERS_1.28.2` no AAR). `lib/x86/libonnxruntime.so`
  do AAR é excluído em `packaging.jniLibs` para não haver dois `libonnxruntime.so`. Alternativa
  descartada: reaproveitar o `libonnxruntime.so` 1.28.2 do AAR dinâmico do sherpa com o JNI do ORT
  Java 1.28.0 (economizaria ~12 MB por ABI, mas mistura builds de ORT diferentes).
- **Alternativa mantida:** `WakeEngine.SHERPA_KWS` continua no código como motor alternativo (troca
  de uma linha no `AppContainer`); o KWS gigaspeech 3.3M (~6 MB, ModelScope) só é baixado se for
  escolhido. **Plano B:** microWakeWord `hey_jarvis` (Apache-2.0; 2/3 reais, negativos ≤ 0,004), que
  exigiria wrapper TFLite próprio.
- **Diagnóstico/calibração:** build debuggable loga `KWS diag` a cada 5 s e picos ≥ 0,1. A
  gravação de áudio em `files/diag` é **opt-in, desligada por padrão mesmo em debug** (correção
  de privacidade/armazenamento: antes `kws_last.wav` era regravado a cada 30 s por padrão,
  ~2,7 GB/dia de escrita em flash; com o opt-in desligado, o `kws_last.wav` legado é apagado).
  `files/diag/wake.conf` aceita `threshold` (que não grava áudio), `dump=1` (regrava só
  `kws_last.wav`, ~0,92 MiB, tamanho fixo) e `collect=1` (também grava
  `collect/kws_<epochMs>.wav`, podando para no máximo `max_files`, padrão 60 ≈ 55 MiB).
  `WakeDiagRecorder` faz a gravação atômica, a poda e a limpeza de `.tmp` órfãos em `diag/` e
  `collect/`; tasks
  `mise run wake-diag-pull` e `wake-score` analisam os WAVs no detector real da JVM; testes
  `WakeDiagRecorderTest`, `OpenWakeWordTest`/`OpenWakeWordOnnxTest` (JVM) e
  `OpenWakeWordDeviceTest` (device). No emulador arm64, 60 s de áudio processam em 1,1 s (1,8%
  de um núcleo do host); **memória/CPU no A32 ainda não medidas** (`verificar`).

## Alternativas e consequências

- **Licença não comercial:** adequada a projeto pessoal; uso comercial exigiria treinar modelo
  próprio ou migrar para microWakeWord (Apache-2.0).
- **Tamanho/empacotamento:** o AAR estático + ORT Java aumentou o APK debug para ~131 MB (arm64
  ~55 MB de `.so`, x86_64 ~65 MB; antes ~90 MB). Remover `x86_64` corta ~65 MB se necessário.
- **Modelo fora do git/APK:** primeiro uso exige rede (Wi-Fi recomendado) e validação de SHA-256.
- **Pendência de produto:** manter o nome "Hey Jarvis" ou adotar uma wake word própria (ex.: "Hey
  Lume") — o usuário escolheu **"oi, lume"** com microWakeWord e modelo próprio (opção B); spike,
  métricas e plano de integração no [ADR 0027](0027-wake-word-oi-lume-microwakeword.md). Até o modelo
  novo superar este baseline no A32, o `hey_jarvis` continua o padrão.

## Links

- [README — Wake word "oi, Lume" (atual)](../../README.md#wake-word-oi-lume-microwakeword-experimental)
- [README — Escuta sempre ligada](../../README.md#escuta-sempre-ligada)
- [PR #1 — openWakeWord com diagnóstico e calibração](https://github.com/tiheat/lume-android-assistant/pull/1)
- [PR #13 — dump de áudio de diagnóstico opt-in (privacidade/armazenamento)](https://github.com/tiheat/lume-android-assistant/pull/13)
