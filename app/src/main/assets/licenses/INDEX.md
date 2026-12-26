# Textos de licenças e avisos de terceiros (assets do APK)

A futura tela in-app de licenças deve exibir `../third_party_notices.md` (avisos
consolidados) e **todos** os textos completos abaixo, carregados de `assets/licenses/`
no APK. Links não substituem os textos completos. A tela ainda não foi implementada
neste PR (pendente na frente do Design System; ver ADR 0015).

| Arquivo | Conteúdo | Componentes |
| --- | --- | --- |
| `Apache-2.0.txt` | Apache License 2.0 (texto completo) | sherpa-onnx, LiteRT, microWakeWord, micro_frontend (TFLite Micro), modelo próprio `oi_lume_v3.tflite`, AndroidX/Jetpack Compose/Material 3, Kotlin/kotlinx.coroutines/kotlinx.serialization, OkHttp/Okio, listenablefuture, JetBrains annotations, Gradle/AGP/Kotlin Gradle plugin (build), AndroidX Test (teste) |
| `MIT-ONNX-Runtime.txt` | MIT (Microsoft Corporation) | ONNX Runtime estático 1.28.2 no AAR do sherpa-onnx |
| `ONNX-Runtime-ThirdPartyNotices.txt` | ThirdPartyNotices.txt do ONNX Runtime (texto completo, tag v1.28.2) | ONNX Runtime 1.28.2 (estático no AAR do sherpa) |
| `MIT-Whisper.txt` | MIT (OpenAI) | Whisper tiny (runtime) |
| `MIT-Silero-VAD.txt` | MIT (Silero Team) | Silero VAD (runtime) |
| `LiteRT-LICENSE.txt` | `LICENSE` do AAR do LiteRT 1.4.2 (Apache-2.0 + aviso BSD do Caffe) | LiteRT / TensorFlow Lite 1.4.2 (runtime) |
| `kissfft-BSD-3-Clause.txt` | BSD-3-Clause (Mark Borgerding) | kissfft de ponto fixo portado em `MicroFrontend.kt` (runtime) |
| `MicroWakeWord-oi-lume-NOTICE.txt` | Modelo próprio "oi, Lume", créditos do microWakeWord/micro_frontend e atribuições CC BY 4.0 dos dados de treino | `wake/oi_lume_v3.tflite` (runtime, experimental) |
| `EPL-1.0.txt` | Eclipse Public License 1.0 (texto completo) | JUnit 4.13.2 (somente teste) |
| `Hamcrest-LICENSE.txt` | BSD 3-clause (Hamcrest) | Hamcrest core 1.3 (somente teste, transitiva do JUnit) |
| `MPL-2.0.txt` | Mozilla Public License 2.0 (texto completo) | Public Suffix List embutida no OkHttp 4.12.0 |
| `OFL-1.1-Nunito.txt` | SIL Open Font License 1.1 (texto completo, com copyright do Nunito Project) | Fonte Nunito em `res/font/nunito.ttf` (runtime) |
| `OkHttp-PublicSuffix-NOTICE.txt` | Aviso de MPL-2.0/Public Suffix List do OkHttp 4.12.0 | OkHttp 4.12.0 (runtime) |

Também empacotado no APK: `../third_party_notices.md` (cópia idêntica a
`THIRD_PARTY_NOTICES.md` na raiz) e `INDEX.md` (este arquivo). No repositório os
textos ficam em `app/src/main/assets/licenses/`; no APK, em `assets/licenses/`.
`ThirdPartyNoticesTest` valida a existência, o conteúdo mínimo e a referência de cada
arquivo neste índice.
