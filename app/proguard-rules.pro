# Regras de R8 do módulo :app (release; o debug não passa pelo R8). Decisão e evidências: ADR 0025
# (docs/decisions/0025-r8-minify-release.md). Base: proguard-android-optimize.txt do AGP + regras de
# consumidor que as bibliotecas já trazem (OkHttp, kotlinx.serialization, Sentry, Compose,
# DataStore, coroutines, AndroidX). Só entra aqui o que não vem de nenhuma delas.
#
# Componentes do manifest (Application, Activities, Services, Receiver) e as classes citadas em
# res/xml/voice_interaction_service.xml são mantidos pelas regras que o AAPT2 gera a partir do
# manifest e dos recursos; não precisam de regra manual. Os activity-alias do ícone por tema são
# só nomes de componente (não são classes).

# --- Stack traces legíveis no Sentry --------------------------------------------------------------
# Linhas nos frames (desofuscadas pelo mapping enviado pelo plugin do Sentry); o nome do arquivo de
# origem vira "SourceFile" para não vazar nomes de arquivo no APK.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# --- sherpa-onnx (VAD Silero e Whisper via JNI) ----------------------------------------------
# O AAR não traz regras (proguard.txt vazio). O libsherpa-onnx-jni.so lê os campos dos *Config por
# nome (GetFieldID: "encoder", "tokens", "numThreads"...) e cria os objetos de resultado pelo nome
# da classe/construtor; nada disso é visível ao R8, que renomearia ou removeria esses membros
# (campos só lidos pelo nativo parecem "write-only"). A regra fica restrita ao pacote da
# biblioteca (~130 classes, ~260 KB de bytecode) em vez de listar cada Config: a lista mudaria a
# cada versão do AAR e um campo esquecido só quebra em runtime (crash de JNI no aparelho).
-keep class com.k2fsa.sherpa.onnx.** { *; }

# --- LiteRT / TensorFlow Lite (wake word "oi, Lume", ADR 0027) ----------------------------------
# O AAR só mantém o que tem @UsedByReflection. O TensorFlowLite carrega o InterpreterFactoryImpl
# por Class.forName e o libtensorflowlite_jni.so cria/lê classes do pacote pelo nome (JNI); como no
# sherpa, regra restrita ao pacote da biblioteca (~40 classes), não ao app.
-keep class org.tensorflow.lite.** { *; }
