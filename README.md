# Android Assistant

Fundação do app Android "assistente de IA": Kotlin + Jetpack Compose (Material 3), módulo único `:app`.

Nesta etapa existem apenas:

- `MainActivity` com tema Material 3;
- navegação mínima entre **Assistente** (placeholder com status "Em pausa") e **Configurações** (placeholder);
- permissões declaradas no manifest (`RECORD_AUDIO`, `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`);
- pacotes reservados para as próximas frentes: `service/`, `audio/`, `llm/`, `data/`.

Ainda **não** implementado: wake word (Porcupine), STT (sherpa-onnx), TTS, cliente LLM e foreground service.

## Requisitos

- JDK 17
- Android SDK com `platforms;android-35` e `build-tools;36.0.0` (`ANDROID_HOME` apontando para o SDK)
- Gradle vem pelo wrapper (`./gradlew`); `mise install` instala JDK 17 e Gradle 8.14.3 definidos em `mise.toml`

## Como construir

```sh
./gradlew assembleDebug
```

ou via mise:

```sh
mise run build
```

O APK de debug é gerado em `app/build/outputs/apk/debug/app-debug.apk`.

## Versões

As bibliotecas AndroidX estão fixadas em versões compatíveis com `compileSdk 35` (ver `gradle/libs.versions.toml`). Ao subir o `compileSdk`, atualize Compose BOM, `activity-compose`, `core-ktx` e `lifecycle` em conjunto.
