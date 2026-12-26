import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.sentry.android)
}

// Sentry (ADR 0018): DSN e environment fora do git. Ordem: variável de ambiente (CI), depois
// local.properties (dev). DSN vazio = SDK não inicializa (CI de PR, forks, testes).
val localProperties = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.isFile) f.inputStream().use { load(it) }
}

fun sentryProperty(env: String, local: String): String =
    System.getenv(env)?.takeIf { it.isNotBlank() } ?: localProperties.getProperty(local)?.trim().orEmpty()

fun buildConfigString(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

val sentryDsn = sentryProperty("SENTRY_DSN", "sentry.dsn")
val sentryEnvironmentOverride = sentryProperty("SENTRY_ENVIRONMENT", "sentry.environment")

android {
    namespace = "com.tiago.androidassistant"
    compileSdk = 37
    buildToolsVersion = "37.0.0"
    // Só ferramentas (strip/objcopy) para os .so pré-compilados e a tabela de símbolos do release
    // (ADR 0028); não há código nativo próprio. Fixado no NDK presente no runner ubuntu-latest (o
    // padrão do AGP 9.5, 28.2, não vem instalado lá). Sem esse NDK o build segue, só não faz strip
    // nem gera os símbolos (aviso "Unable to strip").
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "com.tiago.lume"
        minSdk = 26
        targetSdk = 37
        // Fonte de verdade: version.properties (ADR 0019). O versionCode é derivado do versionName
        // (major*10000 + minor*100 + patch); -PversionName/-PversionCode só para builds de teste.
        val versionProps = Properties().apply {
            val raw = providers.fileContents(rootProject.layout.projectDirectory.file("version.properties")).asText.get()
            load(raw.reader())
        }
        val effectiveVersionName = providers.gradleProperty("versionName").orNull?.trim()?.takeIf { it.isNotEmpty() }
            ?: versionProps.getProperty("versionName")?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw GradleException("version.properties sem versionName")
        versionName = effectiveVersionName
        versionCode = providers.gradleProperty("versionCode").orNull?.let { raw ->
            raw.toIntOrNull()?.takeIf { it in 1..2_100_000_000 }
                ?: throw GradleException("versionCode inválido: '$raw' (inteiro entre 1 e 2100000000)")
        } ?: Regex("""^(\d+)\.(\d+)\.(\d+)(?:[-+].*)?$""").find(effectiveVersionName)?.destructured?.let { (major, minor, patch) ->
            check(major.toInt() <= 210 && minor.toInt() <= 99 && patch.toInt() <= 99) {
                "versionName '$effectiveVersionName' fora do limite do versionCode derivado (major<=210, minor<=99, patch<=99)"
            }
            major.toInt() * 10_000 + minor.toInt() * 100 + patch.toInt()
        } ?: 1
        // No CI, o workflow passa -PandroidTestInstrumentationRunner=...DeviceModelsAndroidJUnitRunner
        // para semear os modelos do cache; localmente continua o runner padrão.
        testInstrumentationRunner = providers.gradleProperty("androidTestInstrumentationRunner")
            .orElse("androidx.test.runner.AndroidJUnitRunner")
            .get()

        ndk {
            // sherpa-onnx: device (arm64) e emulador (x86_64); evita empacotar armv7/x86.
            abiFilters += listOf("arm64-v8a", "x86_64")
        }

        buildConfigField("String", "SENTRY_DSN", buildConfigString(sentryDsn))
    }

    buildTypes {
        debug {
            buildConfigField(
                "String",
                "SENTRY_ENVIRONMENT",
                buildConfigString(sentryEnvironmentOverride.ifEmpty { "development" }),
            )
        }
        release {
            buildConfigField(
                "String",
                "SENTRY_ENVIRONMENT",
                buildConfigString(sentryEnvironmentOverride.ifEmpty { "production" }),
            )
            // R8 em full mode com ofuscação e otimização, e remoção de recursos sem uso (ADR 0025).
            // No AGP 9 (ADR 0028) a redução de recursos otimizada e o reempacotamento de classes
            // (-repackageclasses) vêm ligados por padrão; não há opt-out em gradle.properties. Regras próprias e o porquê de cada uma em proguard-rules.pro. O plugin
            // do Sentry gera o UUID do mapping e o envia com SENTRY_AUTH_TOKEN (bloco sentry {}).
            // O debug (dev e e2e) segue sem R8.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Tabela de símbolos nativos no AAB (BUNDLE-METADATA/...debugsymbols) para o Play Console
            // (ADR 0028). Os .so de sherpa/ORT/Sentry já vêm stripped dos AARs: só o JNI Java do ORT
            // (libonnxruntime4j_jni.so) contribui (~200 KB, fora do download do aparelho).
            ndk {
                debugSymbolLevel = "SYMBOL_TABLE"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            // ABIs fora do abiFilters. O AAR "static" do sherpa ainda traz um lib/x86/libonnxruntime.so,
            // que colidiria com o do onnxruntime-android no merge (que acontece antes do filtro de ABI).
            excludes += listOf("lib/x86/**", "lib/armeabi-v7a/**")
        }
    }

    testOptions {
        unitTests.all {
            // Modelos openWakeWord reais para OpenWakeWordOnnxTest (`mise run oww-models`); sem eles o teste é pulado.
            it.systemProperty("oww.models", layout.buildDirectory.dir("oww-models").get().asFile.absolutePath)
            // Opcional: WAV real do usuário (kws_last.wav do device) para o relatório de scores.
            System.getenv("OWW_USER_WAV")?.let { wav -> it.systemProperty("oww.userWav", wav) }
        }
    }
}

// Assinatura do release (ADR 0019). Keystore e senhas só por variável de ambiente (secrets do CI
// ou shell local), nunca no git. -PreleaseDebugSigning=true assina com a chave de debug e vence o
// keystore (artefato manual do job sem keystore e release-smoke do e2e, que instala por cima do
// debug; só para instalar/testar, não serve para a Play); sem nada, o release sai sem assinatura.
val releaseDebugSigning = providers.gradleProperty("releaseDebugSigning").orNull == "true"
val releaseKeystorePath = providers.environmentVariable("ANDROID_KEYSTORE_PATH").orNull
    ?.takeIf { it.isNotBlank() && !releaseDebugSigning }

android {
    signingConfigs {
        if (releaseKeystorePath != null) {
            create("release") {
                fun required(name: String): String =
                    providers.environmentVariable(name).orNull?.takeIf { it.isNotEmpty() }
                        ?: throw GradleException("ANDROID_KEYSTORE_PATH definido, mas $name está vazio")
                storeFile = file(releaseKeystorePath)
                storePassword = required("KEYSTORE_PASSWORD")
                keyAlias = required("KEY_ALIAS")
                keyPassword = required("KEY_PASSWORD")
            }
        }
    }
    buildTypes.named("release") {
        when {
            releaseDebugSigning -> signingConfig = signingConfigs.getByName("debug")
            releaseKeystorePath != null -> signingConfig = signingConfigs.getByName("release")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Plugin do Sentry só para o mapping do R8 (e símbolos, se um dia forem ligados). Nada de
// instrumentação por bytecode: o OkHttp falaria com a URL base do LiteLLM (configuração do
// usuário) e o Logcat levaria mensagens do app; telemetria do plugin desligada. O SDK entra
// declarado em dependencies (sem auto-instalação), sem sentry-android-replay.
sentry {
    org.set("tiheat")
    projectName.set("lume-android-assistant")
    // Só em secret do CI ou no ambiente local; nunca no git. Sem token, nada é enviado.
    val token = System.getenv("SENTRY_AUTH_TOKEN")?.takeIf { it.isNotBlank() }
    authToken.set(token)
    includeProguardMapping.set(true)
    autoUploadProguardMapping.set(token != null)
    uploadNativeSymbols.set(false)
    includeSourceContext.set(false)
    includeDependenciesReport.set(false)
    telemetry.set(false)
    tracingInstrumentation {
        enabled.set(false)
        logcat {
            enabled.set(false)
        }
    }
    autoInstallation {
        enabled.set(false)
    }
}

// Sem token o build de release local continua (smoke, medição de tamanho), mas avisa: o mapping do
// R8 não vai ao Sentry e os stack traces desse APK/AAB não serão desofuscados. No pipeline o
// release.yml falha antes do build sem SENTRY_AUTH_TOKEN (ADR 0019). O mapping fica só em
// app/build/outputs/mapping/release (nunca no git nem no artifact).
if (System.getenv("SENTRY_AUTH_TOKEN").isNullOrBlank()) {
    gradle.taskGraph.whenReady {
        if (allTasks.any { it.project == project && it.name == "minifyReleaseWithR8" }) {
            logger.warn(
                "Sentry: SENTRY_AUTH_TOKEN ausente; o mapping do R8 deste release não será enviado " +
                    "(build local/teste; não distribuir sem desofuscação, ADR 0019/0025).",
            )
        }
    }
}

// Nos testes JVM, o ORT desktop (com nativos de macOS/Linux) substitui o AAR Android.
configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    exclude(group = "com.microsoft.onnxruntime", module = "onnxruntime-android")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.androidx.datastore.preferences)
    // sherpa-onnx (STT/VAD on-device). Não publicado no Maven Central: AAR do release, variante
    // com ONNX Runtime 1.28.2 linkado estático no JNI do sherpa (o ORT Java do openWakeWord é
    // 1.28.0; não exporta libonnxruntime.so, que viria em versão própria 1.28.2 e conflitaria):
    // https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-static-link-onnxruntime-2.0.4.aar
    implementation(files("libs/sherpa-onnx-static-link-onnxruntime-2.0.4.aar"))
    // openWakeWord (wake word "Hey Jarvis"): os 3 modelos ONNX rodam no ORT Java.
    implementation(libs.onnxruntime.android)
    // Sentry: erros, ANR, crashes nativos (sherpa/ORT), tracing e logs. Sem Session Replay (ADR 0018).
    implementation(libs.sentry.android.core)
    implementation(libs.sentry.android.ndk)
    debugImplementation(libs.androidx.compose.ui.tooling)
    // Testes de semântica do Compose (instrumentados): ComponentActivity vazia só no debug.
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    // Testes JVM rodam os modelos openWakeWord de verdade (paridade com a referência Python).
    testImplementation(libs.onnxruntime.jvm)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.espresso.core)
    // e2e: UI do sistema (diálogo de permissão, notificação, tela bloqueada) e LLM fake (SSE).
    androidTestImplementation(libs.androidx.test.uiautomator)
    androidTestImplementation(libs.okhttp.mockwebserver)
}
