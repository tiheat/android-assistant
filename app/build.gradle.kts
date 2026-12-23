import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.tiago.androidassistant"
    compileSdk = 35
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.tiago.androidassistant"
        minSdk = 26
        targetSdk = 35
        // Job de release (ADR 0019) sobrescreve com -PversionCode=/-PversionName=; local fica o padrão.
        versionCode = providers.gradleProperty("versionCode").orNull?.let { raw ->
            raw.toIntOrNull()?.takeIf { it in 1..2_100_000_000 }
                ?: throw GradleException("versionCode inválido: '$raw' (inteiro entre 1 e 2100000000)")
        } ?: 1
        versionName = providers.gradleProperty("versionName").orNull?.trim()?.takeIf { it.isNotEmpty() } ?: "0.1.0"
        // No CI, o workflow passa -PandroidTestInstrumentationRunner=...DeviceModelsAndroidJUnitRunner
        // para semear os modelos do cache; localmente continua o runner padrão.
        testInstrumentationRunner = providers.gradleProperty("androidTestInstrumentationRunner")
            .orElse("androidx.test.runner.AndroidJUnitRunner")
            .get()

        ndk {
            // sherpa-onnx: device (arm64) e emulador (x86_64); evita empacotar armv7/x86.
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    buildTypes {
        release {
            // Smoke de release (CI/local): -PreleaseSmoke=true assina com a chave de debug só para
            // o APK ser instalável no emulador. Nunca distribuir esse APK.
            if (providers.gradleProperty("releaseSmoke").orNull == "true") {
                signingConfig = signingConfigs.getByName("debug")
            }
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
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
// ou shell local), nunca no git. Sem keystore: -PreleaseDebugSigning=true assina com a chave de
// debug (artefato manual, só para instalar/testar; não serve para a Play); sem nada, o release
// segue sem assinatura, como antes.
val releaseKeystorePath = providers.environmentVariable("ANDROID_KEYSTORE_PATH").orNull?.takeIf { it.isNotBlank() }
val releaseDebugSigning = providers.gradleProperty("releaseDebugSigning").orNull == "true"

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
            releaseKeystorePath != null -> signingConfig = signingConfigs.getByName("release")
            releaseDebugSigning -> signingConfig = signingConfigs.getByName("debug")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Nos testes JVM, o ORT desktop (com nativos de macOS/Linux) substitui o AAR Android.
configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    exclude(group = "com.microsoft.onnxruntime", module = "onnxruntime-android")
}

dependencies {
    implementation(libs.androidx.core.ktx)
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
