# Avisos e licenças de terceiros

Este repositório e o aplicativo **Lume - Android Assistant** (`com.tiago.lume`) usam
componentes, bibliotecas e modelos de terceiros. Este arquivo reúne os avisos e atribuições
exigidos pelas licenças aplicáveis. Cada componente continua licenciado pelos seus respectivos
autores; em caso de divergência, prevalece o texto original da licença em
`app/src/main/assets/licenses/`.

Uma cópia idêntica deste arquivo é empacotada no APK em
`app/src/main/assets/third_party_notices.md`. Os **textos completos** de licenças e avisos
obrigatórios ficam em `app/src/main/assets/licenses/` (índice em `licenses/INDEX.md`; no APK,
`assets/licenses/`), e a futura tela in-app de licenças deve exibir este arquivo e todos os
textos listados em `INDEX.md` (pendente de implementação junto do Design System — ver
[ADR 0015](https://github.com/tiheat/lume-android-assistant/blob/main/docs/decisions/0015-licencas-e-atribuicoes.md)).

> **Licença do código próprio:** o código-fonte próprio deste projeto é licenciado sob a
> [Apache License 2.0](https://github.com/tiheat/lume-android-assistant/blob/main/LICENSE) (texto
> completo em `LICENSE` na raiz; Copyright 2026 Tiago Almeida), conforme o
> [ADR 0015](https://github.com/tiheat/lume-android-assistant/blob/main/docs/decisions/0015-licencas-e-atribuicoes.md).
> A Apache-2.0 cobre **somente** o código próprio e **não altera nem concede direitos** sobre
> componentes, bibliotecas, fontes, modelos ou outros ativos de terceiros, que permanecem sob suas
> próprias licenças. A wake word "oi, Lume" usa um **modelo próprio** do microWakeWord
> (`oi_lume_v3.tflite`, Apache-2.0, treinado só com dados sintéticos/públicos e atribuições CC BY
> 4.0 abaixo). Os modelos do openWakeWord (`hey_jarvis_v0.1.onnx`, `melspectrogram.onnx`,
> `embedding_model.onnx`, CC BY-NC-SA 4.0, uso não comercial) **deixaram de ser usados e baixados**
> desde a issue #90 (ADR 0004 superado pelo ADR 0027); nenhum deles está no APK, no repositório ou
> é baixado em runtime.

## Runtime do APK release (`releaseRuntimeClasspath` resolvido)

| Componente | Versão / origem | Licença | Aviso e texto completo |
| --- | --- | --- | --- |
| **sherpa-onnx** | 2.0.4 — AAR `sherpa-onnx-static-link-onnxruntime-2.0.4.aar`, baixado por `mise run deps` para `app/libs/` (fora do git) | Apache-2.0 | © k2-fsa / sherpa-onnx contributors. Inclui ONNX Runtime **1.28.2** linkado estaticamente em `libsherpa-onnx-jni.so` (confirmado por `strings`: `1.28.2` e `VERS_1.28.2` em `jni/x86/libonnxruntime.so`). <https://github.com/k2-fsa/sherpa-onnx> · <https://github.com/k2-fsa/sherpa-onnx/blob/master/LICENSE> · `licenses/Apache-2.0.txt` |
| **ONNX Runtime (estático no AAR do sherpa-onnx)** | **1.28.2** compilado dentro do JNI estático do AAR `sherpa-onnx-static-link-onnxruntime-2.0.4.aar` (único ONNX Runtime do APK) | MIT | Versão evidenciada pelos símbolos `1.28.2`/`VERS_1.28.2` no AAR; `ThirdPartyNotices.txt` da tag v1.28.2 (SHA-256 `0e07b95f3a8d6230037707c5c4a2b554d12c4cb67369669ac255635528ffcee2`). <https://github.com/microsoft/onnxruntime> · `licenses/MIT-ONNX-Runtime.txt` · `licenses/ONNX-Runtime-ThirdPartyNotices.txt` |
| **LiteRT (TensorFlow Lite)** | `com.google.ai.edge.litert:litert` **1.4.2** (+ `litert-api` 1.4.2) — roda o modelo da wake word "oi, Lume"; `libtensorflowlite_jni.so` ~4,5 MB (arm64) / ~6,3 MB (x86_64) | Apache-2.0 (inclui aviso BSD do Caffe) | © The TensorFlow Authors. <https://github.com/google-ai-edge/LiteRT> · `licenses/LiteRT-LICENSE.txt` · `licenses/Apache-2.0.txt` |
| **microWakeWord (código de referência)** | commit `4665173` — `MicroWakeWordDetector` segue `microwakeword/inference.py` (fatias de 3 × 40, saída uint8, média de 5) | Apache-2.0 | © 2024 Kevin Ahrendt; © The Google Research Authors. <https://github.com/kahrendt/microWakeWord> · `licenses/MicroWakeWord-oi-lume-NOTICE.txt` · `licenses/Apache-2.0.txt` |
| **micro_frontend (TensorFlow Lite Micro) + kissfft** | `MicroFrontend.kt` é um **port em Kotlin**, bit a bit, de `tensorflow/lite/experimental/microfrontend` na configuração do pymicro-features 2.0.2, com o kiss_fftr de ponto fixo de 16 bits | Apache-2.0 (micro_frontend, pymicro-features); BSD-3-Clause (kissfft) | © 2018 The TensorFlow Authors; © 2003-2010 Mark Borgerding. <https://github.com/tensorflow/tflite-micro> · <https://github.com/rhasspy/pymicro-features> · `licenses/kissfft-BSD-3-Clause.txt` · `licenses/Apache-2.0.txt` |
| **AndroidX / Jetpack Compose / Material 3** | Resolvidos no runtime: `core`/`core-ktx` 1.15.0; `lifecycle` 2.8.7; `activity`/`activity-ktx`/`activity-compose` 1.9.2; Compose BOM 2024.09.03 (módulos Compose 1.7.3: runtime, animation, foundation, `ui`, `ui-graphics`, `ui-tooling-preview`, material-icons-core, material-ripple); Material 3 1.3.0; `navigation` 2.8.1; `datastore` 1.1.7; `annotation` 1.8.1 / `annotation-experimental` 1.4.1; `collection` 1.4.4; `arch.core` 2.2.0; `concurrent-futures` 1.1.0; `profileinstaller` 1.3.1; `savedstate` 1.2.1; `startup-runtime` 1.1.1; `tracing` 1.2.0; `emoji2` 1.3.0; `autofill` 1.0.0; `customview-poolingcontainer` 1.0.0; `graphics-path` 1.0.1; `interpolator` 1.0.0; `versionedparcelable` 1.1.1 | Apache-2.0 | © Android Open Source Project / Google. <https://github.com/androidx/androidx> · <https://github.com/androidx/androidx/blob/androidx-main/LICENSE.txt> · `licenses/Apache-2.0.txt` |
| **Kotlin / kotlinx** | `kotlin-stdlib` 2.2.21 (e transitivas `kotlin-stdlib-common` 2.2.21, `kotlin-stdlib-jdk7`/`jdk8` 1.9.10, `kotlin-android-extensions-runtime`/`kotlin-parcelize-runtime` 1.9.22); `kotlinx-coroutines` 1.10.2 (android, core, core-jvm, bom); `kotlinx-serialization` 1.7.3 (core, json, bom) | Apache-2.0 | © JetBrains e contribuidores. <https://github.com/JetBrains/kotlin/blob/master/license/LICENSE.txt> · <https://github.com/Kotlin/kotlinx.coroutines/blob/master/LICENSE.txt> · <https://github.com/Kotlin/kotlinx.serialization/blob/master/LICENSE.txt> · `licenses/Apache-2.0.txt` |
| **OkHttp** | 4.12.0 — inclui `okhttp3/internal/publicsuffix/publicsuffixes.gz` compilado da **Public Suffix List** | Apache-2.0 (OkHttp); a Public Suffix List embutida é sujeita à **MPL-2.0** | © Square, Inc. Aviso do OkHttp preservado em `licenses/OkHttp-PublicSuffix-NOTICE.txt` (texto original do `NOTICE` do jar); licença MPL-2.0 completa em `licenses/MPL-2.0.txt`; fonte da lista em <https://publicsuffix.org/list/public_suffix_list.dat>. <https://github.com/square/okhttp/blob/main/LICENSE.txt> · `licenses/Apache-2.0.txt` |
| **Okio** | 3.6.0 (`okio`/`okio-jvm`, transitiva do OkHttp/DataStore) | Apache-2.0 | © Square, Inc. <https://github.com/square/okio/blob/main/LICENSE.txt> · `licenses/Apache-2.0.txt` |
| **Guava listenablefuture** | 1.0 (`com.google.guava:listenablefuture`, transitiva de `androidx.concurrent:concurrent-futures`) | Apache-2.0 | © The Guava Authors. <https://github.com/google/guava> · `licenses/Apache-2.0.txt` |
| **Fonte Nunito** | Variável (`wght` 200–1000), arquivo `Nunito[wght].ttf` do repositório google/fonts, empacotado como `app/src/main/res/font/nunito.ttf` (Lume v2, PR #23) | SIL Open Font License 1.1 (OFL-1.1) | Copyright 2014 The Nunito Project Authors (<https://github.com/googlefonts/nunito>). Texto completo em `licenses/OFL-1.1-Nunito.txt`. A fonte não é vendida isoladamente nem renomeada. |
| **JetBrains annotations** | 23.0.0 (`org.jetbrains:annotations`, transitiva de kotlinx.coroutines) | Apache-2.0 | © JetBrains s.r.o. <https://github.com/JetBrains/java-annotations> · `licenses/Apache-2.0.txt` |

## Modelos e dados — empacotado no APK

| Componente | Origem / versão | Licença | Aviso e link |
| --- | --- | --- | --- |
| **oi_lume_v3.tflite** (wake word "oi, Lume", **experimental**) | Modelo **próprio** do Lume, treinado com o microWakeWord (run v3, ADR 0027); `app/src/main/assets/wake/oi_lume_v3.tflite`, 60.808 bytes, SHA-256 `d54134d4b0667eb02ce2842b981059c737439cde251ae07d56b6a9bc71336706` conferido ao carregar | Apache-2.0 (modelo próprio) | Sem áudio de usuário no treino. Dados de treino com atribuição CC BY 4.0 (TTS-Portuguese Corpus, Hi-Fi TTS, LibriTTS-R, VCTK, MLS-pt, FLEURS, MUSAN) e riscos para distribuição pública/comercial (base `lessac` da voz `libritts_r` só pesquisa; RIR do MIT CC BY 4.0 só por fontes secundárias; app privado/teste interno) em `licenses/MicroWakeWord-oi-lume-NOTICE.txt` e `tools/wakeword/DATA_SOURCES.md`. |

## Modelos e dados — baixados em runtime (não incluídos no repositório nem no APK)

Por tamanho, os modelos de STT/VAD não são versionados no git nem empacotados no APK. O app baixa
os arquivos em runtime com tamanho e SHA-256 fixados no código.

| Componente | Origem / versão | Licença | Aviso e link |
| --- | --- | --- | --- |
| **Whisper tiny multilíngue (INT8, ONNX)** | OpenAI Whisper (MIT), convertido para sherpa-onnx no repositório Hugging Face `csukuangfj/sherpa-onnx-whisper-tiny` (revisão fixada `65176e2deb88badc814a94058666cadccc29b61c`); `ModelStore` baixa encoder, decoder e tokens em runtime | MIT | © OpenAI. <https://github.com/openai/whisper> · <https://github.com/openai/whisper/blob/main/LICENSE> · <https://huggingface.co/csukuangfj/sherpa-onnx-whisper-tiny> · `licenses/MIT-Whisper.txt` |
| **Silero VAD (`silero_vad.onnx`)** | Modelo Silero VAD (MIT), distribuído no release `asr-models` do sherpa-onnx (`github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx`); baixado em runtime | MIT | © Silero Team. <https://github.com/snakers4/silero-vad> · <https://github.com/snakers4/silero-vad/blob/master/LICENSE> · `licenses/MIT-Silero-VAD.txt` |

## Somente debug (`debugImplementation`, fora do release)

| Componente | Versão | Licença | Aviso e texto completo |
| --- | --- | --- | --- |
| **AndroidX Compose UI Tooling** | `ui-tooling` 1.7.3 + `ui-tooling-data` 1.7.3 (só debug; não entra no `releaseRuntimeClasspath`) | Apache-2.0 | © Android Open Source Project / Google. <https://github.com/androidx/androidx/blob/androidx-main/LICENSE.txt> · `licenses/Apache-2.0.txt` |
| **AndroidX Compose UI Test Manifest** | `ui-test-manifest` 1.7.3 (Compose BOM 2024.09.03; só debug, para os testes instrumentados de semântica) | Apache-2.0 | © Android Open Source Project / Google. `licenses/Apache-2.0.txt` |

## Somente teste (`testImplementation` JVM e `androidTestImplementation`)

| Componente | Versão / uso | Licença | Aviso e texto completo |
| --- | --- | --- | --- |
| **JUnit 4** | 4.13.2 — testes JVM | Eclipse Public License 1.0 (EPL-1.0) | © JUnit Team. <https://github.com/junit-team/junit4/blob/main/LICENSE-junit.txt> · `licenses/EPL-1.0.txt` |
| **Hamcrest core** | 1.3 — transitiva do JUnit 4 (testes JVM) | BSD 3-Clause | © 2000–2006 www.hamcrest.org. Texto do jar preservado em `licenses/Hamcrest-LICENSE.txt`. |
| **OkHttp MockWebServer** | 4.12.0 — testes JVM (OkHttp/Okio já listados no runtime) | Apache-2.0 | © Square, Inc. <https://github.com/square/okhttp/blob/main/LICENSE.txt> · `licenses/Apache-2.0.txt` |
| **kotlinx-coroutines-test** | 1.10.2 — testes JVM | Apache-2.0 | © JetBrains e contribuidores. <https://github.com/Kotlin/kotlinx.coroutines/blob/master/LICENSE.txt> · `licenses/Apache-2.0.txt` |
| **Compose UI Test / Espresso** | `ui-test-junit4` 1.7.3 (Compose BOM 2024.09.03) e `espresso-core` 3.7.0 — testes instrumentados de semântica (`androidTest`) | Apache-2.0 | © Android Open Source Project / Google. `licenses/Apache-2.0.txt` |
| **AndroidX Test** | `runner` 1.6.2, `ext:junit` 1.2.1, `core` 1.6.1, `monitor` 1.7.2, `services:storage` 1.5.0 — testes instrumentados (`androidTest`) | Apache-2.0 | © Android Open Source Project / Google. <https://github.com/androidx/androidx/blob/androidx-main/LICENSE.txt> · `licenses/Apache-2.0.txt` |

## Somente build (não entra no APK)

| Componente | Versão | Licença | Aviso e texto completo |
| --- | --- | --- | --- |
| **Gradle (wrapper e build)** | 9.6.1 — `gradle/wrapper/gradle-wrapper.jar` versionado e execução do build | Apache-2.0 | © Gradle, Inc. <https://github.com/gradle/gradle/blob/master/LICENSE> · `licenses/Apache-2.0.txt` |
| **Android Gradle Plugin** | 9.5.3 (`gradle/libs.versions.toml`; Kotlin embutido) | Apache-2.0 | © Android Open Source Project / Google. <https://developer.android.com/build/releases/gradle-plugin> · `licenses/Apache-2.0.txt` |
| **Kotlin Gradle plugin** | 2.2.21 (`gradle/libs.versions.toml`) | Apache-2.0 | © JetBrains. <https://github.com/JetBrains/kotlin/blob/master/license/LICENSE.txt> · `licenses/Apache-2.0.txt` |

## Ativos de teste (WAVs sintetizados por TTS)

Os WAVs versionados em `app/src/androidTest/assets/` são usados apenas pelos testes instrumentados e
pelos testes JVM (APK de teste; não entram no APK de produção). Não contêm voz de pessoa real.

**Frases de comando (`stt/`)** — áudio sintetizado pelo modelo `gpt-4o-mini-tts` (OpenAI, endpoint
`/v1/audio/speech`), gerado em 23/12/2026 e convertido para PCM16 mono 16 kHz. Eles substituíram
WAVs antigos gerados com vozes do macOS (`say`), cuja licença da Apple não permite redistribuição
pública (removidos da árvore; o histórico do git os preserva). Pelos termos da OpenAI, a saída
gerada pertence a quem a solicitou; a divulgação de que o áudio é gerado por IA está neste aviso.

| Arquivo | Voz OpenAI | Texto exato |
| --- | --- | --- |
| `stt/frase1.wav` | `nova` | `Qual vai ser a previsão do tempo amanhã em São Paulo?` |
| `stt/frase2.wav` | `echo` | `Liga a luz da sala e coloca uma música tranquila.` |
| `stt/frase3.wav` | `shimmer` | `Liga a luz da sala e coloca uma música tranquila.` |

Os antigos `wake/hey_jarvis_*.wav` (`gpt-4o-mini-tts`, texto `Hey Jarvis.`) saíram com o
openWakeWord (issue #90).

**Wake word (`wake/`)** — clipes de **Kokoro-82M** (hexgrad, Apache-2.0; mistura de estilos de voz)
do conjunto de validação do pipeline `tools/wakeword/` (nunca usados no treino), com 1,0 s antes e
0,6 s depois de piso de ruído gaussiano (σ = 3 em int16, semente 7), gerados por
`tools/wakeword/golden.py --pad 7 --write-padded`. A saída do Kokoro não tem restrição de uso.

| Arquivo | Vozes Kokoro | Texto | Papel |
| --- | --- | --- | --- |
| `wake/oi_lume_dora.wav` | `pf_dora+bm_george` | `oi, lume` | positivo |
| `wake/oi_lume_santa.wav` | `pm_santa+am_michael+bm_george` | `ôi, lume` | positivo |
| `wake/oi_lume_alex.wav` | `pm_alex+am_adam` | `oii, lume` | positivo |
| `wake/neg_oi_boa_noite.wav` | `pm_santa+hf_beta+am_onyx` | `oi, boa noite` | negativo |
| `wake/neg_oi_mae.wav` | `pm_santa+hm_omega+af_jessica` | `oi, mãe` | negativo |
| `wake/neg_boi_lume.wav` | `pm_alex` | `boi lume` | negativo parecido (dispara a 0,5: risco conhecido) |

**Procedimento reprodutível (`stt/`):** para cada linha da tabela de frases, chamar `POST /v1/audio/speech` (OpenAI ou
proxy compatível, como o LiteLLM) com `{"model": "gpt-4o-mini-tts", "voice": "<voz>", "input":
"<texto exato>", "response_format": "mp3"}` e converter o MP3 com
`afconvert -f WAVE -d LEI16@16000 -c 1 entrada.mp3 saida.wav` (macOS; qualquer conversor para WAV
PCM16 mono 16 kHz serve, por exemplo `ffmpeg -ar 16000 -ac 1 -c:a pcm_s16le`). A API não é
determinística: regenerar produz áudio ligeiramente diferente, então os arquivos versionados são a
referência dos testes. Não grave chaves de API no repositório.

**Risco conhecido:** voz sintética pode não ser transcrita exatamente como a voz real; os testes de
STT dos dispositivos e do CI validam os arquivos
([ADR 0015](https://github.com/tiheat/lume-android-assistant/blob/main/docs/decisions/0015-licencas-e-atribuicoes.md)).

## Textos completos (assets do APK)

Os textos completos exigidos pelas licenças/avisos ficam em `app/src/main/assets/licenses/`
(empacotados em `assets/licenses/` e listados em `licenses/INDEX.md`):

- `Apache-2.0.txt` — Apache License 2.0 (sherpa-onnx, LiteRT, microWakeWord, micro_frontend,
  modelo próprio `oi_lume_v3.tflite`, AndroidX/Compose/
  Material 3, Kotlin/kotlinx, OkHttp/Okio, listenablefuture, JetBrains annotations, Gradle/AGP/
  Kotlin Gradle plugin, AndroidX Test).
- `MIT-ONNX-Runtime.txt` — MIT da Microsoft (ONNX Runtime estático 1.28.2 no sherpa-onnx).
- `ONNX-Runtime-ThirdPartyNotices.txt` — `ThirdPartyNotices.txt` do ONNX Runtime 1.28.2.
- `LiteRT-LICENSE.txt` — `LICENSE` do AAR do LiteRT 1.4.2 (Apache-2.0 + aviso BSD do Caffe).
- `kissfft-BSD-3-Clause.txt` — BSD-3-Clause do kissfft (FFT de ponto fixo portada no frontend).
- `MicroWakeWord-oi-lume-NOTICE.txt` — modelo próprio "oi, Lume", créditos do microWakeWord/
  micro_frontend e atribuições CC BY 4.0 dos dados de treino.
- `MIT-Whisper.txt` — MIT da OpenAI (Whisper).
- `MIT-Silero-VAD.txt` — MIT da Silero Team (Silero VAD).
- `EPL-1.0.txt` — Eclipse Public License 1.0 (JUnit 4.13.2, teste).
- `Hamcrest-LICENSE.txt` — licença BSD 3-Clause do Hamcrest core 1.3 (teste).
- `MPL-2.0.txt` — Mozilla Public License 2.0 (Public Suffix List embutida no OkHttp).
- `OkHttp-PublicSuffix-NOTICE.txt` — aviso original do `publicsuffix/NOTICE` no jar do OkHttp
  4.12.0.
- `OFL-1.1-Nunito.txt` — SIL Open Font License 1.1 da fonte Nunito (runtime, Lume v2).
- `INDEX.md` — índice dos assets e regra para a futura tela in-app exibir este arquivo
  (`third_party_notices.md`) e todos os textos acima.

## Manutenção

- Ao adicionar, atualizar ou remover bibliotecas, modelos ou ativos de terceiros, atualize este
  arquivo, a cópia em `app/src/main/assets/third_party_notices.md`, os textos em
  `app/src/main/assets/licenses/` e `licenses/INDEX.md` juntos; o teste `ThirdPartyNoticesTest`
  confere igualdade raiz × asset, versões contra `gradle/libs.versions.toml`, textos obrigatórios,
  índice/ADR, `LICENSE` Apache-2.0 do código próprio e a ressalva de que ela não altera nem concede
  direitos sobre terceiros/modelos.
- A tela in-app de licenças (exibindo `assets/third_party_notices.md` e todos os textos listados
  em `assets/licenses/INDEX.md`) está **pendente** e deve ser implementada dentro da camada do
  Design System, com previews e prints no PR (ver
  [ADR 0010](https://github.com/tiheat/lume-android-assistant/blob/main/docs/decisions/0010-design-system-guardrails.md)
  e [ADR 0015](https://github.com/tiheat/lume-android-assistant/blob/main/docs/decisions/0015-licencas-e-atribuicoes.md)).
