# ADR 0025 — R8 (minify, ofuscação e otimização) e remoção de recursos no release

- **Status:** em andamento (implementado na branch `openchamber/feat-r8-minify-dex`; `mise run check`,
  `release-smoke` no emulador API 37 e chat/LLM e download de modelos com o APK R8 no emulador
  API 30 verdes; Whisper com fala real, upload do mapping ao Sentry e A32 `verificar`)
- **Registrado em:** 25/12/2026
- **Evidências:** [app/build.gradle.kts](../../app/build.gradle.kts) (`buildTypes.release` e aviso
  do token), [app/proguard-rules.pro](../../app/proguard-rules.pro),
  [release-smoke.sh](../../.github/scripts/release-smoke.sh) (R-04 agora pega erro de JNI/R8),
  [release.yml](../../.github/workflows/release.yml) (já exigia `SENTRY_AUTH_TOKEN` com minify),
  [e2e-roteiro-device.md](../e2e-roteiro-device.md) (R-01..R-04)

## Contexto

O [ADR 0019](0019-build-de-release.md) deixou o R8 como pendência antes da produção: os builds de
internal testing saíram com `isMinifyEnabled = false` (sem ofuscação nem encolhimento). O workflow de
release e o plugin do Sentry ([ADR 0018](0018-sentry.md)) já estavam prontos para o mapping: com
minify ligado o `release.yml` falha sem `SENTRY_AUTH_TOKEN` ou sem o plugin, e o mapping nunca vai
para o artifact. Decisão do usuário: ligar o R8 em PR separado, antes da produção. O 0.1.3 saiu sem R8
(como combinado); o R8 entra no 0.1.4, que vai ao teste interno para a validação do Whisper no A32 (`verificar`: ainda não ocorreu).

## Decisão

1. **Release com `isMinifyEnabled = true` e `isShrinkResources = true`**, sobre
   `proguard-android-optimize.txt` (o arquivo padrão que o AGP 9 aceita;
   [ADR 0028](0028-agp-9-r8-otimizado.md)). O AGP 8.13 já usa o **R8 em full mode** por padrão (não há
   `android.enableR8.fullMode=false` no `gradle.properties`). O **debug não muda** (sem R8): dev,
   testes JVM e e2e instrumentados seguem no debug.
2. **Regras próprias mínimas** em `proguard-rules.pro`, cada uma com o porquê no arquivo:
   - `-keepattributes SourceFile,LineNumberTable` + `-renamesourcefileattribute SourceFile`: linhas
     nos stack traces do Sentry (desofuscados pelo mapping) sem expor o nome dos arquivos.
   - `-keep class com.k2fsa.sherpa.onnx.** { *; }`: o AAR do sherpa-onnx não traz regras
     (`proguard.txt` vazio) e o `libsherpa-onnx-jni.so` lê os campos dos `*Config` por nome
     (`GetFieldID`) e cria os resultados por nome de classe. Restrita ao pacote da biblioteca
     (~130 classes): listar cada `Config` quebraria em silêncio a cada versão do AAR.
   - `-keep class ai.onnxruntime.** { *; }`: o `onnxruntime-android` também não traz regras e o
     `libonnxruntime4j_jni.so` instancia `OnnxTensor`, `OrtException`, `TensorInfo` etc. por
     nome/assinatura.
   - **Sem regra manual** (e por quê): componentes do manifest e as classes citadas em
     `res/xml/voice_interaction_service.xml` (regras geradas pelo AAPT2); kotlinx.serialization
     (regras embutidas no jar; o app chama `X.serializer()` explicitamente e os nomes JSON vêm do
     descritor gerado, não de reflexão); OkHttp, Sentry (inclusive `sentry-android-ndk`), Compose,
     DataStore, coroutines e AndroidX (regras de consumidor das bibliotecas); `TestHooks` (só no
     debug); `activity-alias` do ícone por tema (nomes de componente, não classes); assets lidos por
     caminho (`wake/keywords.txt`), que o encolhimento de recursos não toca. Não há reflexão,
     `Class.forName`, `getIdentifier` nem `JavascriptInterface` no código do app.
3. **Mapping e Sentry:** o plugin gera o UUID (`generateSentryProguardUuidRelease`, embutido em
   `assets/sentry-debug-meta.properties`) e envia o `mapping.txt` só com `SENTRY_AUTH_TOKEN`. No
   pipeline, o `release.yml` já falha sem token/plugin com minify (inalterado, travado por
   `test_release_sentry.py`). **Localmente**, sem token o build segue (smoke, medição) e o Gradle
   avisa: `Sentry: SENTRY_AUTH_TOKEN ausente; o mapping do R8 deste release não será enviado…`; o
   plugin registra `skipping upload`. O mapping fica só em `app/build/outputs/mapping/release/`
   (fora do git e do artifact).
4. **Fora deste PR (avaliado):**
   - *Dex layout optimization / startup profile* (`baselineProfiles/startup-prof.txt`): exige gerar o
     perfil com Macrobenchmark num módulo próprio; fica para quando houver medição de startup.
   - `android.r8.optimizedResourceShrinking`: experimental no AGP 8.13 e o ganho restante é
     pequeno (recursos já caíram de 84 para 41 arquivos); reavaliar no AGP 9 (padrão lá).
     **Atualização:** ligado (padrão) com o reempacotamento de classes no upgrade para o AGP 9.5.3,
     [ADR 0028](0028-agp-9-r8-otimizado.md).
   - Símbolos nativos (`ndk.debugSymbolLevel`, upload ao Sentry): continua pendência do
     [ADR 0019](0019-build-de-release.md); os `.so` vêm prontos do sherpa/ORT. **Atualização:**
     a tabela de símbolos no AAB entrou no [ADR 0028](0028-agp-9-r8-otimizado.md) (só o JNI Java do
     ORT contribui); upload ao Sentry segue pendente.
   - Regras mais estreitas para sherpa/ORT (`-keepclassmembers` só nas classes usadas): ganho de
     dezenas de KB contra risco de crash de JNI só no aparelho; não compensa agora.

## Consequências

- APK/AAB menores e código do app ofuscado (tabela abaixo). O release passa a ser um binário
  diferente do debug: todo PR que mexe em JNI, reflexão ou biblioteca nova precisa rodar
  `mise run release-smoke` (e revisar `proguard-rules.pro`).
- Crash de release sem mapping no Sentry chega ofuscado; por isso o token é obrigatório no
  `release.yml` e o aviso local é explícito.
- `mise run release-inspect` passa a dar `minify=true` e `sentry_plugin=true`.

## Medições (25/12/2026, `assembleRelease bundleRelease -PreleaseDebugSigning=true`, mesmo commit)

| Artefato | Antes (sem R8) | Depois (R8 + shrinkResources) | Diferença |
| --- | --- | --- | --- |
| APK (total) | 131.069.567 B | 124.083.091 B | −6,99 MB (−5,3%) |
| `classes*.dex` (descomprimido) | 24.169.344 B (3 dex) | 3.763.640 B (1 dex) | −84,4% |
| `classes*.dex` (comprimido no APK/AAB) | 8.387.178 B | 1.760.609 B | −79,0% |
| `resources.arsc` | 533.572 B | 201.584 B | −62,2% |
| arquivos em `res/` | 84 | 41 | −43 |
| AAB (total) | 53.372.526 B | 49.662.423 B | −3,71 MB (−7,0%) |

O resto do APK são as libs nativas (~121,7 MB descomprimidas, armazenadas sem compressão e
alinhadas a 16 KB), que o R8 não toca.

**Ofuscação conferida no `mapping.txt`:** 4.597 classes renomeadas e 312 mantidas; do app, só ficam
com o nome original os 8 componentes do manifest (`AssistantApplication`, `MainActivity`,
`AssistActivity`, `AssistantService`, `ListeningRestoreReceiver` e os 3 serviços de voz); ex.:
`com.tiago.androidassistant.AppContainer -> c4.m`,
`OpenAiChatClient$ChatRequest$$serializer -> l4.f`. sherpa-onnx e ONNX Runtime mantêm os nomes
(só lambdas sintéticas do R8 são renomeadas).

## Validação

- `mise run check` verde (558 testes JVM, 0 falhas, 2 pulados; `assembleDebug`, `lintDebug` e
  `release-version-test`, inclusive `test_release_sentry.py`).
- `mise run release-inspect`: `minify=true`, `sentry_plugin=true`.
- **Emulador API 37 (Pixel 10 Pro XL, Play), `mise run release-smoke`** sobre o debug com modelos:
  R-01 (14 libs, 16 KB), R-02 (`debuggable=0`), R-03 (serviço em "Diga “Hey Jarvis”": openWakeWord
  no ORT carregado), R-04 (invocação; `Vad_newFromFile` do sherpa leu a `VadModelConfig` com o
  caminho do modelo, ou seja, o JNI achou os campos por nome) e CRASH: todos PASS. Sem
  `ClassNotFound`/`NoSuchField`/`NoSuchMethod`/`JNI DETECTED ERROR` no logcat.
- **Emulador API 30 (google_apis), APK R8 instalado do zero** (sem modelos):
  - *Testar conexão* e uma mensagem digitada contra um LLM fake HTTPS local (certificado de teste
    só no sistema do emulador, removido depois; sem LLM real, sem segredos): o fake recebeu
    `{"model":"fake-r8","messages":[…],"stream":true}` e o app mostrou "Ola do fake R8 ok" —
    `ChatRequest`/`StreamResponse` (kotlinx.serialization), OkHttp/TLS/SSE, DataStore (Salvar) e
    Compose funcionando ofuscados.
  - "Iniciar escuta" baixou os modelos (~110 MB, OkHttp) e chegou em "Ouvindo “Hey Jarvis”".
  - O `release-smoke.sh` nesse AVD deu R-03 FAIL por não achar o botão "Iniciar escuta"
    (uiautomator devolve `bounds [0,0][0,0]` para o botão fora da área visível); o **debug** no
    mesmo AVD tem o mesmo comportamento, então não é do R8. Tocando direto no botão o fluxo passou.
- **`verificar`:**
  - Whisper (sherpa `OfflineRecognizer`) com fala real: o emulador sem microfone não chega ao
    reconhecimento local; a regra cobre o pacote inteiro e o VAD provou o acesso JNI por nome, mas
    falta a evidência. No A32: instalar o release (`mise run release-smoke` com o A32 conectado),
    escolher *Whisper no celular* nas Configurações, invocar e falar; esperado: transcrição sem
    crash e nenhum `NoSuchFieldError`/`NoSuchMethodError` no `adb logcat`.
  - Primeiro run do `release.yml` com minify: upload do mapping (`uploadSentryProguardMappingsRelease`
    sem `skipping upload`) e um erro de teste desofuscado no Sentry
    ([ADR 0018](0018-sentry.md#pendências)).
  - KWS do sherpa (`SherpaKwsWakeWordDetector`): motor alternativo, não usado no padrão
    (openWakeWord); coberto pela mesma regra do pacote.

## Referências

- [ADR 0018 — Sentry](0018-sentry.md) (mapping e plugin)
- [ADR 0019 — Build de release](0019-build-de-release.md) (workflow, token obrigatório com minify)
- [ADR 0017 — Testes e2e](0017-testes-e2e-ci.md) e [roteiro](../e2e-roteiro-device.md) (R-01..R-04)

## Atualização (26/12/2026, issue #90)

O ORT Java (`ai.onnxruntime`, openWakeWord) saiu do app; a regra `-keep class ai.onnxruntime.**` foi
trocada por `-keep class org.tensorflow.lite.**` (LiteRT 1.4.2 da wake word "oi, Lume": o
`TensorFlowLite` carrega o `InterpreterFactoryImpl` por `Class.forName` e o JNI usa classes do
pacote pelo nome). `release-smoke` R-01 passa a exigir `libsherpa-onnx-jni.so` +
`libtensorflowlite_jni.so` ([ADR 0027](0027-wake-word-oi-lume-microwakeword.md#integração-no-app-issue-90)).
