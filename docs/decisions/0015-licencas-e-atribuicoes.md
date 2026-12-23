# ADR 0015 — Licenças de terceiros, atribuição e avisos (código sem LICENSE)

- **Status:** em andamento — avisos, textos completos e atribuição documentados; escolha da licença
  do código, contrato das vozes macOS dos WAVs de teste e tela in-app de licenças pendentes
- **Registrado em:** 22/12/2026
- **Evidências:** [THIRD_PARTY_NOTICES.md](../../THIRD_PARTY_NOTICES.md),
  [cópia no APK](../../app/src/main/assets/third_party_notices.md),
  [índice dos textos no APK](../../app/src/main/assets/licenses/INDEX.md),
  [README — Licenças e atribuições](../../README.md#licenças-e-atribuições),
  [app/build.gradle.kts](../../app/build.gradle.kts),
  [gradle/libs.versions.toml](../../gradle/libs.versions.toml),
  [mise.toml](../../mise.toml),
  [OwwModelStore.kt](../../app/src/main/java/com/tiago/androidassistant/audio/wake/OwwModelStore.kt),
  [OpenWakeWord.kt](../../app/src/main/java/com/tiago/androidassistant/audio/wake/OpenWakeWord.kt),
  [KwsModelStore.kt](../../app/src/main/java/com/tiago/androidassistant/audio/wake/KwsModelStore.kt),
  [ModelStore.kt](../../app/src/main/java/com/tiago/androidassistant/audio/stt/ModelStore.kt),
  [ThirdPartyNoticesTest.kt](../../app/src/test/java/com/tiago/androidassistant/licenses/ThirdPartyNoticesTest.kt),
  [ADR 0004](0004-wake-word.md), [ADR 0012](0012-modelos-e-binarios.md)

## Contexto

Revisão geral apontou (P2-13) que o repositório é público mas não tem `LICENSE`, `NOTICE`/aviso de
terceiros nem tela de licenças; a atribuição do modelo `hey_jarvis` só aparecia no README e em
KDoc, e os WAVs de teste foram sintetizados com vozes do macOS sem registro de licença. As
dependências e modelos têm licenças variadas (Apache-2.0, MIT, EPL-1.0, BSD-3-Clause, MPL-2.0 e
CC BY-NC-SA 4.0) e os modelos do openWakeWord são de uso não comercial. A implementação do Design
System ainda está em andamento (fora da `main` consultada), então uma tela nova em Compose fora de
`ui/designsystem` falharia no guardrail e não pode aumentar a baseline
([ADR 0010](0010-design-system-guardrails.md)).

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
  coroutines-test (Apache-2.0, teste); Gradle 8.14.3, AGP 8.13.0 e Kotlin Gradle plugin 2.2.21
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
  assets, e ausência de `LICENSE`/concessão de licença própria (aviso provisório mantido).
- **Links do ADR:** referências a "ADR 0015" em `THIRD_PARTY_NOTICES.md` (e cópia no APK) apontam
  para a URL canônica do ADR no `main`
  (`https://github.com/tiheat/android-assistant/blob/main/docs/decisions/0015-licencas-e-atribuicoes.md`),
  não para o PR #18.
- **Seção no README:** **Licenças e atribuições** aponta para `THIRD_PARTY_NOTICES.md` e para os
  assets em `app/src/main/assets/licenses/` (`licenses/INDEX.md`), explica que os três modelos
  openWakeWord são CC BY-NC-SA 4.0 e baixados em runtime, que o código próprio segue sem licença
  definida e que a tela in-app está pendente; seção de wake word corrigida (licença/atribuição e
  adaptação Apache-2.0 do detector) e seção de testes registra a pendência dos WAVs.
- **Licença do código próprio — NÃO decidida aqui:** o repositório continua **sem arquivo
  `LICENSE`**; a escolha (licença open source, proprietária ou outra) depende de decisão e
  aprovação do usuário. Até lá, o aviso provisório é de que não há licença de uso concedida além
  do permitido por lei (todos os direitos reservados), sujeito a definição futura; as licenças de
  terceiros não são afetadas. Registrar a pendência em [docs/decisions/README.md](README.md).
- **Tela in-app de licenças — adiada como pendência:** não criar tela/tokens Compose neste PR para
  não conflitar com a migração do Design System/Lume v2 nem burlar o guardrail. A estrutura mínima
  já entra como assets no APK (`third_party_notices.md` + `licenses/`); a tela deve ser
  implementada depois na camada do Design System, exibindo o aviso e todos os textos do índice,
  com `@Preview` e prints no PR.
- **WAVs de teste — pendência do contrato das vozes macOS:** `wake/hey_jarvis_{samantha,daniel,eddy}.wav`
  e `stt/frase{1,2,3}.wav` foram gerados com `say -v Samantha|Daniel|Eddy|Luciana` + `afconvert`.
  O repositório não tem licença/autorização registrada para redistribuir o áudio das vozes do
  macOS; fica pendente confirmar o contrato das vozes macOS ou substituir os WAVs por gravações
  próprias/síntese com licença explícita. Os arquivos só entram no APK de teste, não no de produção.
- **KWS sherpa alternativo:** modelo do ModelScope (`pkufool/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01`)
  com licença **declarada** como Apache License 2.0 no metadata do ModelScope; autoria do upload e
  licença não foram verificadas independentemente — `verificar` antes de redistribuir/uso
  comercial. Registrado em THIRD_PARTY_NOTICES e no KDoc de `KwsModelStore.kt`.
- **Registro de decisões:** este ADR, a linha no índice e o estado atual (pendências em
  "Aguardando decisão do usuário" e andamento da tela in-app) são mantidos no mesmo PR; o PR #18
  foi rebased sobre a `main` atual (`4b8953f`, merge do PR #14) preservando o conteúdo do #14.

## Alternativas e consequências

- **Sem LICENSE por enquanto:** evita escolher uma licença em nome do proprietário; o custo é o
  repositório público seguir sem permissão explícita de reuso até a decisão. Criar `LICENSE`
  provisório "todos os direitos reservados" foi descartado para não parecer definitivo; o aviso
  provisório fica apenas nos documentos, marcado como pendente de aprovação.
- **Textos completos no APK em vez de só links:** adiciona ~430 KB de assets de texto
  (ONNX Runtime `ThirdPartyNotices.txt` ~325 KB + demais licenças/avisos) e duplica conteúdo no
  repositório, mas cumpre Apache-2.0 §4a, MIT, EPL-1.0, CC BY-NC-SA 4.0 e MPL-2.0 off-line e sem
  depender de rede.
- **Tela adiada, assets já no APK:** evita conflito e mudanças de UI/prints no PR atual; a tela de
  licenças ainda falta exibir tudo e fica mapeada para a frente do Design System.
- **WAVs mantidos com pendência:** os testes continuam funcionando sem download adicional; o risco
  de redistribuição das vozes macOS segue até a confirmação/substituição.
- **Avisos duplicados (raiz + asset):** o teste de consistência evita divergência; toda mudança de
  dependência/modelo deve atualizar raiz, cópia no APK, textos em `licenses/` e `INDEX.md`.

## Atualizações

- **PR #23 (Lume v2):** a fonte **Nunito** (SIL OFL 1.1) entra no runtime do APK com o texto
  completo em `assets/licenses/OFL-1.1-Nunito.txt`; `ui-test-manifest` (debug) e
  `ui-test-junit4`/`espresso-core` 3.7.0 (androidTest) entram no inventário de debug/teste de
  [THIRD_PARTY_NOTICES.md](../../THIRD_PARTY_NOTICES.md). A tela in-app de licenças continua
  pendente e deve usar os componentes do Design System ([ADR 0009](0009-design-lume-v2.md)).

## Links

- [README — Licenças e atribuições](../../README.md#licenças-e-atribuições)
- [THIRD_PARTY_NOTICES.md](../../THIRD_PARTY_NOTICES.md)
- [app/src/main/assets/third_party_notices.md](../../app/src/main/assets/third_party_notices.md)
- [app/src/main/assets/licenses/INDEX.md](../../app/src/main/assets/licenses/INDEX.md)
- [ADR 0004 — Wake word: openWakeWord hey_jarvis](0004-wake-word.md)
- [ADR 0012 — Modelos e binários fora do git](0012-modelos-e-binarios.md)
- [ADR 0010 — Design System: guardrails](0010-design-system-guardrails.md)
- [PR #18 — docs(licenças): avisos de terceiros, atribuição e pendências](https://github.com/tiheat/android-assistant/pull/18)
