# ADR 0015 — Licenças de terceiros, atribuição e avisos (código próprio Apache-2.0)

- **Status:** em andamento — licença do código próprio decidida em Apache-2.0 (PR #24); WAVs de
  teste regenerados com TTS da OpenAI (pendência do macOS resolvida); tela in-app de licenças pendente
- **Registrado em:** 22/12/2026
- **Evidências:** [LICENSE](../../LICENSE), [THIRD_PARTY_NOTICES.md](../../THIRD_PARTY_NOTICES.md),
  [cópia no APK](../../app/src/main/assets/third_party_notices.md),
  [índice dos textos no APK](../../app/src/main/assets/licenses/INDEX.md),
  [README — Licenças e atribuições](../../README.md#licenças-e-atribuições),
  [app/build.gradle.kts](../../app/build.gradle.kts),
  [gradle/libs.versions.toml](../../gradle/libs.versions.toml),
  [mise.toml](../../mise.toml),
  [MicroWakeWord.kt](../../app/src/main/java/com/tiago/androidassistant/audio/wake/MicroWakeWord.kt),
  [MicroFrontend.kt](../../app/src/main/java/com/tiago/androidassistant/audio/wake/MicroFrontend.kt),
  [ModelStore.kt](../../app/src/main/java/com/tiago/androidassistant/audio/stt/ModelStore.kt),
  [ThirdPartyNoticesTest.kt](../../app/src/test/java/com/tiago/androidassistant/licenses/ThirdPartyNoticesTest.kt),
  [ADR 0004](0004-wake-word.md), [ADR 0012](0012-modelos-e-binarios.md)

## Contexto

> **Atualização (26/12/2026, issue #90):** o openWakeWord (modelos CC BY-NC-SA 4.0, código
> adaptado Apache-2.0), o ORT Java 1.28.0 e o KWS do ModelScope saíram do app; com eles saíram
> `licenses/OpenWakeWord-NOTICE.txt` e `licenses/CC-BY-NC-SA-4.0.txt` e os WAVs `wake/hey_jarvis_*`.
> Entraram LiteRT 1.4.2 (`licenses/LiteRT-LICENSE.txt`), o port Kotlin do micro_frontend/TFLite
> Micro e do kissfft (`licenses/kissfft-BSD-3-Clause.txt`) e o modelo próprio `oi_lume_v3.tflite`
> (Apache-2.0, `licenses/MicroWakeWord-oi-lume-NOTICE.txt` com as atribuições CC BY 4.0 dos dados de
> treino e as pendências `verificar`: base `lessac` da voz `libritts_r` e RIR do MIT). Os WAVs de
> teste da wake word agora são clipes Kokoro-82M (Apache-2.0) documentados em
> `THIRD_PARTY_NOTICES.md`. As menções ao openWakeWord abaixo são histórico.
> `ThirdPartyNoticesTest` cobra a ausência dos arquivos antigos.


Revisão geral apontou (P2-13) que o repositório público, à época, não tinha `LICENSE`,
`NOTICE`/aviso de terceiros nem tela de licenças; a atribuição do modelo `hey_jarvis` só aparecia
no README e em KDoc, e os WAVs de teste foram sintetizados com vozes do macOS sem registro de
licença. As dependências e modelos têm licenças variadas (Apache-2.0, MIT, EPL-1.0, BSD-3-Clause,
MPL-2.0 e CC BY-NC-SA 4.0) e os modelos do openWakeWord são de uso não comercial. À época, a
implementação do Design System ainda estava em andamento (fora da `main` consultada), então uma
tela nova em Compose fora de `ui/designsystem` falharia no guardrail e não podia aumentar a
baseline ([ADR 0010](0010-design-system-guardrails.md)).

A revisão do PR #18 apontou correções aplicadas neste mesmo PR: (1) o README oficial do
openWakeWord v0.5.1 licencia **todos os modelos pré-treinados incluídos** (`hey_jarvis_v0.1.onnx`,
`melspectrogram.onnx` e `embedding_model.onnx`) sob CC BY-NC-SA 4.0, não só o primeiro; (2) os
textos completos de licenças/avisos precisam ir como assets do APK, não só links; (3) o AAR
estático do sherpa-onnx embute **ONNX Runtime 1.28.2**, separado do `onnxruntime-android`/JVM
1.28.0; (4) o inventário precisava refletir o `releaseRuntimeClasspath` resolvido, com
runtime/teste/build separados e transitivas como Okio 3.6.0, listenablefuture 1.0, annotations
23.0.0 e o aviso MPL-2.0/Public Suffix List do OkHttp; (5) os links de "ADR 0015" no aviso não
podem apontar para o PR #18; (6) o teste precisava validar textos/versões/ADR/links e a ausência
de concessão de licença do código próprio; e (7) a atribuição devia citar CC BY-NC-SA 4.0 (não
"CC BY"), declarar o `OpenWakeWordDetector` como adaptação/reimplementação Apache-2.0 e registrar
o KWS do ModelScope como licença declarada sujeita a verificação de autoria.

**Numeração:** este ADR é o **0015** porque o PR #17 usa o `0014` (`0014-https-rede.md`) e o
PR #20 usa o `0016` (`0016-assistente-android-12-voice-service.md`); a numeração foi conferida
nos ADRs do `main` e dos PRs abertos.

## Decisão

- **Avisos de terceiros consolidados:** [`THIRD_PARTY_NOTICES.md`](../../THIRD_PARTY_NOTICES.md) na
  raiz inventaria o `releaseRuntimeClasspath` resolvido e separa runtime, modelos baixados em
  runtime, debug (fora do release), teste e build: sherpa-onnx 2.0.4 (Apache-2.0) com **ONNX
  Runtime 1.28.2 estático**; `onnxruntime-android` e `onnxruntime` JVM **1.28.0** (MIT, versões
  separadas); openWakeWord v0.5.1 (código Apache-2.0; `OpenWakeWordDetector`/`OnnxOwwInference` são
  adaptação/reimplementação em Kotlin, crédito no cabeçalho de `OpenWakeWord.kt` e em
  `licenses/OpenWakeWord-NOTICE.txt`); AndroidX/Jetpack Compose/Material 3/DataStore conforme
  versões resolvidas (Apache-2.0; `ui-tooling` fica só em debug; AndroidX Test fica só em teste);
  Kotlin/kotlinx.coroutines/kotlinx.serialization (Apache-2.0); OkHttp 4.12.0 com Public Suffix
  List embutida sujeita a **MPL-2.0** (aviso preservado em `licenses/OkHttp-PublicSuffix-NOTICE.txt`);
  Okio **3.6.0**, Guava listenablefuture **1.0** e JetBrains annotations **23.0.0** (Apache-2.0);
  JUnit 4.13.2 (EPL-1.0, teste), Hamcrest core 1.3 (BSD 3-Clause, teste), MockWebServer/
  coroutines-test (Apache-2.0, teste); Gradle 9.6.1, AGP 9.5.3 (Kotlin embutido; eram 8.14.3 e 8.13.0 até o [ADR 0028](0028-agp-9-r8-otimizado.md)) e Kotlin Gradle plugin 2.2.21
  (Apache-2.0, só build).
- **Licença correta dos modelos openWakeWord:** os três modelos pré-treinados usados
  (`hey_jarvis_v0.1.onnx`, `melspectrogram.onnx` e `embedding_model.onnx`) são © David Scripka,
  **CC BY-NC-SA 4.0** (uso não comercial, atribuição e share-alike), conforme a seção License do
  README oficial v0.5.1; o `embedding_model.onnx` deriva do `speech_embedding` do Google, mas o
  arquivo distribuído no openWakeWord está sob CC BY-NC-SA 4.0. Nenhum modelo vai no repositório
  nem no APK; o app baixa em runtime. README, ADR 0004, ADR 0012 e KDoc de `OwwModelStore.kt`
  foram corrigidos; atribuição e consequências ampliadas para os três modelos.
- **ONNX Runtime em duas versões:** `onnxruntime-android`/JVM **1.28.0** no app/testes; ONNX
  Runtime **1.28.2** linkado estaticamente no `libsherpa-onnx-jni.so` do AAR do sherpa-onnx 2.0.4.
  Evidência no próprio AAR: `strings` mostram `1.28.2` no JNI arm64 e `VERS_1.28.2` no
  `jni/x86/libonnxruntime.so`; o `ThirdPartyNotices.txt` do ONNX Runtime é idêntico nas tags
  v1.28.0 e v1.28.2 (SHA-256 `0e07b95f3a8d6230037707c5c4a2b554d12c4cb67369669ac255635528ffcee2`).
  Registrado em THIRD_PARTY_NOTICES, README, ADR 0004, ADR 0012 e comentário de `app/build.gradle.kts`.
- **Textos completos no APK (links não bastam):** assets em
  [`app/src/main/assets/licenses/`](../../app/src/main/assets/licenses/) — `Apache-2.0.txt`,
  `MIT-ONNX-Runtime.txt`, `ONNX-Runtime-ThirdPartyNotices.txt`, `MIT-Whisper.txt`,
  `MIT-Silero-VAD.txt`, `CC-BY-NC-SA-4.0.txt`, `OpenWakeWord-NOTICE.txt`, `EPL-1.0.txt`,
  `Hamcrest-LICENSE.txt`, `MPL-2.0.txt`, `OkHttp-PublicSuffix-NOTICE.txt` e `INDEX.md` — mais a
  cópia íntegra de `THIRD_PARTY_NOTICES.md` em
  [`app/src/main/assets/third_party_notices.md`](../../app/src/main/assets/third_party_notices.md).
  `licenses/INDEX.md` mapeia cada texto aos componentes e determina que a futura tela in-app exiba
  `third_party_notices.md` **e todos** os textos do índice.
- **Cópia no APK e teste reforçado:** `ThirdPartyNoticesTest` garante igualdade raiz × asset,
  existência e conteúdo mínimo de cada texto obrigatório/NOTICE, presença das versões resolvidas
  (inclusive contra `gradle/libs.versions.toml` e transitivas 1.28.2/3.6.0/1.0/23.0.0),
  existência/número do ADR 0015 e links canônicos, índice `licenses/INDEX.md` cobrindo todos os
  assets, `LICENSE` Apache-2.0 na raiz (texto oficial e apêndice `Copyright 2026 Tiago Almeida`) e
  a ressalva de que a licença do código próprio não altera nem concede direitos sobre
  terceiros/modelos.
- **Links do ADR:** referências a "ADR 0015" em `THIRD_PARTY_NOTICES.md` (e cópia no APK) apontam
  para a URL canônica do ADR no `main`
  (`https://github.com/tiheat/lume-android-assistant/blob/main/docs/decisions/0015-licencas-e-atribuicoes.md`),
  não para o PR #18.
- **Seção no README:** **Licenças e atribuições** aponta para `LICENSE` e `THIRD_PARTY_NOTICES.md`
  e para os assets em `app/src/main/assets/licenses/` (`licenses/INDEX.md`), declara o código
  próprio em Apache-2.0, explica que a Apache-2.0 não altera nem concede direitos sobre
  terceiros/modelos, que os três modelos openWakeWord são CC BY-NC-SA 4.0 e baixados em runtime
  (fora do APK/repositório; uso comercial exigiria trocar a wake word por licença permissiva como
  microWakeWord Apache-2.0 ou usar modelo próprio) e que a tela in-app está pendente; seção de
  wake word corrigida (licença/atribuição e adaptação Apache-2.0 do detector) e seção de testes
  registra a pendência dos WAVs.
- **Licença do código próprio — Apache-2.0 (decidida):** o proprietário decidiu licenciar o código
  próprio sob a **Apache License 2.0**; a raiz ganhou [`LICENSE`](../../LICENSE) com o texto
  oficial completo (<https://www.apache.org/licenses/LICENSE-2.0.txt>) e o apêndice preenchido com
  `Copyright 2026 Tiago Almeida`. A Apache-2.0 cobre **somente** o código próprio do projeto e
  **não altera nem concede direitos** sobre componentes, bibliotecas, fontes, modelos ou outros
  ativos de terceiros, que seguem sob suas próprias licenças — em especial os três modelos
  openWakeWord (`hey_jarvis_v0.1.onnx`, `melspectrogram.onnx` e `embedding_model.onnx`), © David
  Scripka, **CC BY-NC-SA 4.0** (uso não comercial, atribuição e share-alike), baixados em runtime,
  fora do APK e do repositório; uso comercial do app exigiria substituir a wake word por licença
  permissiva (ex.: microWakeWord, Apache-2.0) ou usar modelo próprio. README,
  `THIRD_PARTY_NOTICES.md` + cópia no APK, este ADR, o índice e `ThirdPartyNoticesTest` foram
  atualizados no PR #24; a pendência de licença do código próprio em
  [docs/decisions/README.md](README.md) foi resolvida.
- **Tela in-app de licenças — adiada como pendência:** não criar tela/tokens Compose neste PR para
  não conflitar com a migração do Design System/Lume v2 nem burlar o guardrail. A estrutura mínima
  já entra como assets no APK (`third_party_notices.md` + `licenses/`); a tela deve ser
  implementada depois na camada do Design System, exibindo o aviso e todos os textos do índice,
  com `@Preview` e prints no PR.
- **WAVs de teste — resolvido (TTS da OpenAI):** `wake/hey_jarvis_{alloy,echo,onyx}.wav` e
  `stt/frase{1,2,3}.wav` agora são áudio sintetizado pelo modelo `gpt-4o-mini-tts` da OpenAI
  (`/v1/audio/speech`, via LiteLLM), gerado em 23/12/2026, mp3 convertido com
  `afconvert -f WAVE -d LEI16@16000 -c 1` para PCM16 mono 16 kHz. Vozes: wake `alloy`/`echo`/`onyx`
  ("Hey Jarvis."); frase1 `nova`, frase2 `echo`, frase3 `shimmer`; textos exatos e procedimento em
  [THIRD_PARTY_NOTICES.md](../../THIRD_PARTY_NOTICES.md). Substituem os WAVs gerados com `say` (vozes do
  macOS; licença da Apple sem redistribuição pública), removidos da árvore de trabalho; o histórico
  do git não foi reescrito. Os arquivos só entram no APK de teste, não no de produção.
- **KWS sherpa alternativo:** modelo do ModelScope (`pkufool/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01`)
  com licença **declarada** como Apache License 2.0 no metadata do ModelScope; autoria do upload e
  licença não foram verificadas independentemente — `verificar` antes de redistribuir/uso
  comercial. Registrado em THIRD_PARTY_NOTICES e no KDoc de `KwsModelStore.kt`.
- **Registro de decisões:** este ADR, a linha no índice e o estado atual (pendências em
  "Aguardando decisão do usuário" e andamento da tela in-app) são mantidos no mesmo PR; o PR #18
  foi rebased sobre a `main` atual (`4b8953f`, merge do PR #14) preservando o conteúdo do #14.

## Alternativas e consequências

- **Licença própria Apache-2.0:** permite reuso, modificação e distribuição com atribuição e
  avisos, compatível com as dependências majoritariamente Apache-2.0 e com a atribuição já
  existente. A Apache-2.0 cobre só o código próprio e não altera as licenças de terceiros/modelos;
  os modelos openWakeWord continuam CC BY-NC-SA 4.0 (não comercial), então uso comercial do app
  exigiria trocar a wake word por licença permissiva (ex.: microWakeWord Apache-2.0) ou modelo
  próprio. Alternativa descartada: seguir sem `LICENSE` (repositório público sem permissão
  explícita de reuso) ou manter aviso provisório de todos os direitos reservados.
- **Textos completos no APK em vez de só links:** adiciona ~430 KB de assets de texto
  (ONNX Runtime `ThirdPartyNotices.txt` ~325 KB + demais licenças/avisos) e duplica conteúdo no
  repositório, mas cumpre Apache-2.0 §4a, MIT, EPL-1.0, CC BY-NC-SA 4.0 e MPL-2.0 off-line e sem
  depender de rede.
- **Tela adiada, assets já no APK:** evita conflito e mudanças de UI/prints no PR atual; a tela de
  licenças ainda falta exibir tudo e fica mapeada para a frente do Design System.
- **WAVs sintetizados por TTS da OpenAI, versionados:** os testes continuam funcionando sem
  download adicional e sem o risco de redistribuição das vozes macOS. Risco residual: voz sintética
  pode degradar a detecção de wake/STT; os testes de dispositivo e do CI a validam.
- **Avisos duplicados (raiz + asset):** o teste de consistência evita divergência; toda mudança de
  dependência/modelo deve atualizar raiz, cópia no APK, textos em `licenses/` e `INDEX.md`.

## Atualizações

- **WAVs de teste sem vozes do macOS (23/12/2026):** os 6 WAVs foram substituídos por áudio do
  `gpt-4o-mini-tts` da OpenAI (vozes alloy/echo/onyx para "Hey Jarvis." e nova/echo/shimmer para as
  frases pt-BR); a pendência do contrato das vozes macOS está resolvida.
- **Licença própria Apache-2.0 (PR #24):** `LICENSE` na raiz com o texto oficial completo e o
  apêndice `Copyright 2026 Tiago Almeida`; README, `THIRD_PARTY_NOTICES.md` + cópia no APK, este
  ADR, `docs/decisions/README.md` e `ThirdPartyNoticesTest` atualizados para declarar Apache-2.0 e
  a ressalva de que ela não altera nem concede direitos sobre terceiros/modelos. A pendência de
  licença do código próprio foi resolvida; permanece pendente a tela in-app de licenças.
- **PR #23 (Lume v2):** a fonte **Nunito** (SIL OFL 1.1) entra no runtime do APK com o texto
  completo em `assets/licenses/OFL-1.1-Nunito.txt`; `ui-test-manifest` (debug) e
  `ui-test-junit4`/`espresso-core` 3.7.0 (androidTest) entram no inventário de debug/teste de
  [THIRD_PARTY_NOTICES.md](../../THIRD_PARTY_NOTICES.md). A tela in-app de licenças continua
  pendente e deve usar os componentes do Design System ([ADR 0009](0009-design-lume-v2.md)).

## Links

- [LICENSE — Apache License 2.0 do código próprio](../../LICENSE)
- [README — Licenças e atribuições](../../README.md#licenças-e-atribuições)
- [THIRD_PARTY_NOTICES.md](../../THIRD_PARTY_NOTICES.md)
- [app/src/main/assets/third_party_notices.md](../../app/src/main/assets/third_party_notices.md)
- [app/src/main/assets/licenses/INDEX.md](../../app/src/main/assets/licenses/INDEX.md)
- [ADR 0004 — Wake word: openWakeWord hey_jarvis](0004-wake-word.md)
- [ADR 0012 — Modelos e binários fora do git](0012-modelos-e-binarios.md)
- [ADR 0010 — Design System: guardrails](0010-design-system-guardrails.md)
- [PR #18 — docs(licenças): avisos de terceiros, atribuição e pendências](https://github.com/tiheat/lume-android-assistant/pull/18)
- [PR #24 — docs(licenças): licencia código próprio em Apache-2.0](https://github.com/tiheat/lume-android-assistant/pull/24)
