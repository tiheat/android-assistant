# ADR 0028 — AGP 9 (Kotlin embutido), R8 com redução de recursos otimizada e reempacotamento, e símbolos nativos no AAB

- **Status:** em andamento (implementado na branch `openchamber/chore-agp-9-r8-otimizado`;
  `mise run check`, `release-inspect` e `release-smoke` no emulador API 37 verdes; Play Console da
  próxima versão e A32 `verificar`)
- **Registrado em:** 26/12/2026
- **Evidências:** [gradle/libs.versions.toml](../../gradle/libs.versions.toml),
  [build.gradle.kts](../../build.gradle.kts), [app/build.gradle.kts](../../app/build.gradle.kts)
  (`ndkVersion`, `buildTypes.release`), [gradle-wrapper.properties](../../gradle/wrapper/gradle-wrapper.properties),
  [gradle.properties](../../gradle.properties), [mise.toml](../../mise.toml),
  [release.yml](../../.github/workflows/release.yml) (NDK nos pacotes do SDK),
  [THIRD_PARTY_NOTICES.md](../../THIRD_PARTY_NOTICES.md)

## Contexto

O Play Console, na análise do R8 da 0.1.5 (`versionCode` 105), apontou dois itens não usados —
"Redução de recursos otimizada" e "Classes de reempacotamento" — e o aviso de que o AAB tem código
nativo sem símbolos de depuração. O build estava no AGP 8.13.0 + Gradle 8.14.3, com
`android.suppressUnsupportedCompileSdk=37.0` porque o AGP 8.13 não conhece a API 37
([ADR 0022](0022-target-sdk-37.md)). O [ADR 0025](0025-r8-minify-release.md) deixou a redução de
recursos otimizada para "reavaliar no AGP 9 (padrão lá)".

Fatos das notas de versão do AGP: o 9.1.1+ suporta a API 37.0; o 9.5.3 é o estável mais novo
(mínimo Gradle 9.6.0, JDK 17). O AGP 9 traz o Kotlin embutido (o plugin `org.jetbrains.kotlin.android`
não deve mais ser aplicado), liga `android.r8.optimizedResourceShrinking` por padrão e, a partir do
9.1, o R8 reempacota as classes no pacote padrão (`-repackageclasses`) por padrão.

## Decisão

1. **AGP 9.5.3 e Gradle 9.6.1** (patch mais novo da 9.6; wrapper regenerado pelo `./gradlew wrapper`,
   `mise.toml` e os nomes dos passos nos workflows acompanham). JDK 17, `compileSdk`/`targetSdk` 37,
   `buildToolsVersion` 37.0.0 e `minSdk` 26 não mudam.
2. **Kotlin embutido do AGP:** `org.jetbrains.kotlin.android` saiu do catálogo, do `build.gradle.kts`
   raiz e do app. Ficam `kotlin.plugin.compose` e `kotlin.plugin.serialization` 2.2.21 (alinham o KGP
   usado pelo AGP). O bloco `kotlin { compilerOptions { jvmTarget = 17 } }` continua valendo sem mudança
   de DSL. Nenhuma outra mudança de DSL foi necessária (o build configura sem aviso de depreciação
   com `--warning-mode all`).
3. **`android.suppressUnsupportedCompileSdk=37.0` removido** do `gradle.properties`.
4. **R8 sem opt-out:** full mode, `isMinifyEnabled`/`isShrinkResources`, redução de recursos otimizada
   e reempacotamento ficam nos padrões do AGP 9; não há `android.r8.optimizedResourceShrinking=false`
   nem `-dontrepackage`. O `r8.json` do AAB confirma `isRepackageClassesEnabled: true` e
   `resourceOptimization.isOptimizedShrinkingEnabled: true`. As regras do
   [ADR 0025](0025-r8-minify-release.md) (`-keep` de `com.k2fsa.sherpa.onnx.**` e `ai.onnxruntime.**`)
   continuam: com elas, as classes do sherpa/ORT mantêm nome e pacote (o JNI as acha por nome); só o
   resto é reempacotado.
5. **Plugin do Sentry 6.30.0 mantido:** já é o estável mais novo e funciona com o AGP 9.5.3;
   `release-inspect` segue com `minify=true`/`sentry_plugin=true` e o build roda
   `generateSentryProguardUuidRelease`/`uploadSentryProguardMappingsRelease` (local sem token:
   `skipping upload`).
6. **Símbolos nativos: `ndk { debugSymbolLevel = "SYMBOL_TABLE" }` no release, com
   `ndkVersion = "30.0.16248370"`.** Sem NDK instalado o AGP não tem `strip`/`objcopy`: avisa "Unable
   to strip" e não gera nada (e o NDK padrão do AGP 9.5.3, 28.2.13676358, não vem no runner
   `ubuntu-latest`, que tem 27.3, 29.0 e 30.0). Com o NDK 30.0 fixado (presente no runner e garantido
   no `setup-android` do `release.yml`):
   - Gera `app/build/outputs/native-debug-symbols/release/native-debug-symbols.zip` e o AAB leva
     `BUNDLE-METADATA/com.android.tools.build.debugsymbols/<abi>/libonnxruntime4j_jni.so.sym`
     (109.200 B arm64-v8a + 98.768 B x86_64), que o Play usa para simbolizar e que não vai para o
     aparelho.
   - Só o `libonnxruntime4j_jni.so` (JNI Java do ORT, 111 KB, único não stripped) contribui; os
     outros `.so` (sherpa-onnx 26,5 MB, ORT 28,6 MB, Sentry, AndroidX) já vêm stripped dos AARs e o
     AGP registra "native debug metadata has already been stripped" (só em `--info`). Crashes
     dentro do sherpa/ORT continuam sem símbolos no Play: exigiriam compilar essas libs do fonte,
     fora de escopo.
   - Efeito colateral: com o NDK presente o AGP passa a fazer strip do `libonnxruntime4j_jni.so` no
     APK/AAB (111.648 → 83.224 B arm64), −56 KB no total.
   - Upload de símbolos ao Sentry continua desligado (`uploadNativeSymbols=false`), pendência do
     [ADR 0019](0019-build-de-release.md).

## O que o Play Console deve mostrar na próxima versão (`verificar`)

- Na análise do R8: "Redução de recursos otimizada" e "Classes de reempacotamento" como usados.
- O aviso de símbolos nativos deve sumir (o AAB passa a ter `debugsymbols`); se o Console continuar
  avisando por causa das libs já stripped, não há o que fazer sem compilar sherpa/ORT.

## Medições (26/12/2026, `assembleRelease bundleRelease -PreleaseDebugSigning=true`, sem segredos)

Antes = `main` em `7d3bbf5` (AGP 8.13.0); depois = esta branch (AGP 9.5.3, com símbolos).

| Artefato | Antes | Depois | Diferença |
| --- | --- | --- | --- |
| APK (total) | 124,15 MB | 124,10 MB | −0,05 MB (strip do JNI do ORT) |
| `classes*.dex` (descomprimido) | 3.856 KB (1 dex) | 3.724 KB (1 dex) | −3,4% |
| `classes*.dex` (comprimido no APK) | 1.807 KB | 1.798 KB | −0,5% |
| `resources.arsc` (APK) | 218,9 KB | 217,6 KB | −0,6% |
| `resources.pb` (AAB) | 118,4 KB | 109,4 KB | −7,6% |
| arquivos em `res/` | 41 | 41 | 0 |
| AAB (total) | 49,77 MB | 49,87 MB | +0,10 MB (≈ 200 KB de `.sym` em metadata) |

Sem os símbolos o AAB do AGP 9 deu 49,82 MB (o `proguard.map` do metadata cresce um pouco).
Estatísticas do R8 (`r8.json`) depois: sem otimização 14,48%, sem ofuscação 13,43%, sem
encolhimento 13,72% (≈ 85,5/86,6/86,3% aplicados; a 0.1.5 no Console mostrava 85/86/86%). No
`mapping.txt`, antes 4.333 classes ofuscadas ficavam em pacotes (ex.: `c4.m`); depois todas as
renomeadas vão para o pacote padrão.

## Consequências

- Remove o suppress do `compileSdk` e o plugin Kotlin separado; o próximo upgrade de Kotlin passa
  pelo AGP (KGP embutido) e pelos plugins compose/serialization.
- Stack traces de release continuam desofuscados pelo mapping (o Sentry recebe o mesmo
  `mapping.txt`, agora com classes no pacote padrão).
- O NDK 30.0 passa a ser requisito para gerar símbolos/strip no release; sem ele o build não falha,
  só sai sem símbolos (aviso "Unable to strip").

## Validação

- `mise run check` verde: 647 testes JVM (0 falhas, 2 pulados; inclui o guardrail do Design System e o
  `ThirdPartyNoticesTest` com as versões novas), `assembleDebug`, `lintDebug` e `release-version-test`
  (inclui `test_release_sentry.py`).
- `mise run release-inspect`: `minify=true`, `sentry_plugin=true`.
- Build do release com `--warning-mode all`: nenhum aviso de depreciação do Gradle/AGP; os avisos do
  compilador Kotlin são os mesmos 11 da `main`.
- **Emulador próprio API 37 (`google_apis_playstore`, arm64), criado e apagado nesta validação:**
  - `mise run e2e-smoke`: 12 testes instrumentados, 0 falhas, 1 pulado, e o passe com `RECORD_AUDIO`
    revogada OK (V-01: escuta em 1,2 s, turno total 3,5 s).
  - `mise run release-smoke` (APK R8 do AGP 9 por cima do debug com modelos): R-01 (14 libs, 16 KB),
    R-02 (`debuggable=0`), R-03 (serviço em "Diga “Hey Jarvis”": ORT carregado), R-04 (invocação com
    o VAD do sherpa via JNI) e CRASH: todos PASS; 0 ocorrências de
    `NoSuchField`/`NoSuchMethod`/`ClassNotFound`/`JNI DETECTED ERROR` no logcat do release.
- Sem aparelho físico, sem LLM real e sem segredos.

## Pendências (`verificar`)

- **A32:** instalar o release desta versão (`mise run release-smoke` com o A32) e repetir o roteiro
  do [ADR 0025](0025-r8-minify-release.md#validação) (Whisper com fala, wake word, chat): o R8 do
  AGP 9 (versão 9.5.x, novos padrões de keep/full mode, reempacotamento) é outro binário.
- **Play Console** da próxima versão: itens do R8 e aviso de símbolos (acima).
- **Primeiro `release.yml` com AGP 9:** upload do mapping ao Sentry e passo do NDK.

## Referências

- [ADR 0025 — R8 no release](0025-r8-minify-release.md)
- [ADR 0022 — Target SDK 37](0022-target-sdk-37.md) (suppress removido aqui)
- [ADR 0019 — Build de release](0019-build-de-release.md) (símbolos nativos)
- [ADR 0018 — Sentry](0018-sentry.md)
- Notas de versão do AGP: <https://developer.android.com/build/releases/gradle-plugin>

## Atualização (26/12/2026, issue #90)

Sem o ORT Java, o `libonnxruntime4j_jni.so` saiu do APK; o novo `.so` é o `libtensorflowlite_jni.so`
do LiteRT 1.4.2 (wake word "oi, Lume"). O tamanho da tabela de símbolos nativos no AAB com ele
fica `verificar` no próximo release ([ADR 0027](0027-wake-word-oi-lume-microwakeword.md#integração-no-app-issue-90)).
