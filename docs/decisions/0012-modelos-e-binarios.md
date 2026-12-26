# ADR 0012 — Modelos e binários fora do git (download lazy e AAR do sherpa)

- **Status:** aprovada
- **Registrado em:** 22/12/2026
- **Evidências:** [mise.toml](../../mise.toml), [.gitignore](../../.gitignore),
  [app/build.gradle.kts](../../app/build.gradle.kts),
  [MicroWakeWord.kt](../../app/src/main/java/com/tiago/androidassistant/audio/wake/MicroWakeWord.kt),
  [ModelStore.kt](../../app/src/main/java/com/tiago/androidassistant/audio/stt/ModelStore.kt),
  [ModelHttpClient.kt](../../app/src/main/java/com/tiago/androidassistant/audio/stt/ModelHttpClient.kt),
  [README — Modelos](../../README.md#arquitetura), [README — Wake word](../../README.md#wake-word-oi-lume-microwakeword-experimental)

## Contexto

> **Atualização (26/12/2026, issue #90):** a wake word passou a ser o modelo próprio "oi, Lume"
> (microWakeWord v3, **60.808 bytes**, Apache-2.0), **versionado no git e empacotado no APK**
> (`app/src/main/assets/wake/oi_lume_v3.tflite`, SHA-256 conferido ao carregar) — exceção
> deliberada a esta regra, por ser pequeno, de licença permissiva e sem download. O openWakeWord e o
> KWS sherpa saíram do app: não há mais download deles, nem `mise run oww-models`/`wake-score`, nem
> cache `app/build/oww-models`; `device-models` e o seed do CI ficam só com Whisper + Silero
> (~104 MB). Os itens abaixo sobre openWakeWord/KWS são histórico. Ver
> [ADR 0027](0027-wake-word-oi-lume-microwakeword.md#integração-no-app-issue-90).


Os modelos de voz são grandes (Whisper + VAD ~104 MB; openWakeWord ~3,7 MB; KWS sherpa ~6 MB), os
três modelos pré-treinados do openWakeWord (`hey_jarvis_v0.1.onnx`, `melspectrogram.onnx` e
`embedding_model.onnx`) têm licença **CC BY-NC-SA 4.0** (não comercial), e o AAR do sherpa-onnx
2.0.4 não está publicado no Maven Central. Versionar isso no git ou no APK deixaria o repositório
pesado, com binários de licença restritiva e builds lentos.

## Decisão

- **Modelos baixados em runtime na primeira escuta:** para `filesDir/models`, com tamanho e
  **SHA-256 conferidos** antes de usar; Wi-Fi recomendado na primeira vez. A verificação rápida
  (`refresh`) usa existência + tamanho; em falha de carga nativa com arquivos presentes, o
  conjunto é conferido por SHA-256 uma vez e os arquivos divergentes (mesmo com o tamanho certo)
  são apagados e baixados de novo — PR #21. Catálogos fixam URLs, tamanhos e hashes:
  - **Rede medida (P2-8):** o download automático (restauração do modo sempre ouvindo no
    boot/atualização/sticky/retry) só acontece em rede não medida
    (`ConnectivityManager.isActiveNetworkMetered` via `NetworkStatus`/`AndroidNetworkStatus`,
    fail-closed quando desconhecido/com erro); em 4G/5G o serviço adia com notificação de espera
    e retry (30 s … 10 min). O `SherpaVoiceEngineLoader.ensureModels` recebe
    `ModelDownloadMode`: `UNMETERED_ONLY` nos caminhos automáticos (não baixa e lança aviso se
    faltar modelo em rede medida; a rede é rechecada a cada arquivo/bloco e a troca para 4G no
    meio aborta apagando o `.part`) e `ALLOW_METERED` no uso manual pela UI, que não é
    bloqueado. Modelos já no disco restauram sem rede. Requer `ACCESS_NETWORK_STATE` no
    manifesto.
  - **openWakeWord v0.5.1** (`hey_jarvis_v0.1` + `melspectrogram.onnx` + `embedding_model.onnx`,
    ~3,7 MB) de `github.com/dscripka/openWakeWord/releases/download/v0.5.1/` para
    `filesDir/models/oww-0.5.1/` — **nenhum modelo vai no repositório nem no APK** (licença
    CC BY-NC-SA 4.0; ver [ADR 0004](0004-wake-word.md)).
  - **Whisper tiny INT8 + Silero VAD** (~104 MB) de Hugging Face/GitHub via `ModelStore`.
  - **KWS sherpa gigaspeech 3.3M** (~6 MB, ModelScope) só é baixado se o motor alternativo
    `WakeEngine.SHERPA_KWS` for escolhido.
- **Testes JVM do openWakeWord com modelos reais:** `mise run oww-models` baixa os 3 ONNX em
  `app/build/oww-models` com SHA-256 conferido; é dependência de `mise run test`/`check`; sem eles
  o `OpenWakeWordOnnxTest` é pulado. `app/build` não é versionado; o CI cacheia
  `app/build/oww-models`.
- **Testes instrumentados com modelos em cache:** `mise run device-models` baixa os mesmos
  modelos de voz (~114 MB: Whisper tiny INT8, Silero VAD, openWakeWord e KWS) para
  `app/build/device-models` com tamanho + SHA-256 conferidos; o CI cacheia esse diretório,
  semeia `filesDir/models` via `adb shell run-as` (com verificação de tamanho) e o runner
  `DeviceModelsAndroidJUnitRunner` confere o seed (incluindo KWS) antes dos testes.
- **AAR do sherpa-onnx fora do git:** `mise run deps` baixa
  `sherpa-onnx-static-link-onnxruntime-2.0.4.aar` (variante com ONNX Runtime **1.28.2 linkado
  estático**; evidência `1.28.2`/`VERS_1.28.2` no AAR) para `app/libs/`, confere o SHA-256 e as
  outras tasks dependem dela. `app/libs/*.aar` está no `.gitignore`. O AAR estático evita dois
  `libonnxruntime.so` no APK (ver [ADR 0004](0004-wake-word.md));
  `packaging.jniLibs` exclui `lib/x86/**` e `lib/armeabi-v7a/**`; `abiFilters` = `arm64-v8a` +
  `x86_64`.
- **Tamanho:** APK debug ~131 MB (arm64 ~55 MB de `.so` + x86_64 ~65 MB sem compressão; antes ~90 MB).
  Se pesar, remover `x86_64` do filtro corta ~65 MB (só serve a emulador x86; o emulador local é
  arm64).

## Alternativas e consequências

- **Baixar em runtime:** mantém o repo leve e respeita a licença CC BY-NC-SA; o custo é precisar
  de rede no primeiro uso (e em testes/CI sem cache) e validar integridade por hash.
- **AAR dinâmico do sherpa com ORT 1.28.2 + JNI do ORT Java 1.28.0:** descartado por misturar
  builds de ORT diferentes (economizaria ~12 MB por ABI).
- **`app/libs` e modelos fora do git:** cada máquina/CI precisa de `mise run deps`/`oww-models`;
  as tasks de `mise` já declaram essas dependências.

## Links

- [README — Arquitetura (Modelos)](../../README.md#arquitetura)
- [README — Wake word "oi, Lume"](../../README.md#wake-word-oi-lume-microwakeword-experimental)
- [README — Requisitos](../../README.md#requisitos)
- [PR #1 — openWakeWord e AAR estático](https://github.com/tiheat/lume-android-assistant/pull/1)
