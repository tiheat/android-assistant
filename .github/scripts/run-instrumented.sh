#!/usr/bin/env bash
set -euo pipefail

PKG="com.tiago.androidassistant"
MODELS_DIR="app/build/device-models"
TEST_CLASS="${TEST_CLASS:-}"
WAKE_SURFACE="${WAKE_SURFACE:-true}"
ADB="${ADB:-adb}"
GRADLEW="${GRADLEW:-./gradlew}"

if [ -n "$TEST_CLASS" ] && [[ ! "$TEST_CLASS" =~ ^[A-Za-z0-9_.,#$]+$ ]]; then
  echo "ERRO: TEST_CLASS inválido: '$TEST_CLASS'" >&2
  exit 1
fi
if [ "$WAKE_SURFACE" != "true" ] && [ "$WAKE_SURFACE" != "false" ]; then
  echo "ERRO: WAKE_SURFACE deve ser true ou false: '$WAKE_SURFACE'" >&2
  exit 1
fi

if [ ! -d "$MODELS_DIR" ] || [ -z "$(find "$MODELS_DIR" -type f -print -quit)" ]; then
  echo "ERRO: $MODELS_DIR vazio; rode mise run device-models antes." >&2
  exit 1
fi

echo "==> Instalando o APK debug para semear os modelos em filesDir"
"$GRADLEW" installDebug --console=plain

echo "==> Semeando modelos em files/models via run-as"
"$ADB" wait-for-device < /dev/null
"$ADB" shell "run-as $PKG mkdir -p files/models" < /dev/null
tar -C "$MODELS_DIR" -cf - . | "$ADB" shell "run-as $PKG tar -C files/models -xf -"

seeded=0
while IFS= read -r file; do
  rel="${file#"$MODELS_DIR"/}"
  expected="$(wc -c < "$file" | tr -d ' ')"
  if ! actual="$("$ADB" shell "run-as $PKG stat -c %s files/models/$rel" < /dev/null 2>/dev/null | tr -d '\r')" || [ "$actual" != "$expected" ]; then
    echo "ERRO: seed não aplicou $rel (esperado $expected bytes, no device '${actual:-}')" >&2
    exit 1
  fi
  seeded=$((seeded + 1))
done < <(find "$MODELS_DIR" -type f | sort)
if [ "$seeded" -eq 0 ]; then
  echo "ERRO: nenhum arquivo de modelo encontrado em $MODELS_DIR" >&2
  exit 1
fi
echo "Seed OK: $seeded arquivo(s) em files/models"

echo "==> Preparando permissões e papel de assistente para os testes"
"$ADB" shell pm grant "$PKG" android.permission.RECORD_AUDIO < /dev/null
"$ADB" shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS < /dev/null
"$ADB" shell cmd role add-role-holder android.app.role.ASSISTANT "$PKG" 0 < /dev/null

args=(
  "-Pandroid.experimental.testOptions.uninstallIncompatibleApks=true"
  "-PandroidTestInstrumentationRunner=com.tiago.androidassistant.DeviceModelsAndroidJUnitRunner"
)
if [ -n "$TEST_CLASS" ]; then
  args+=("-Pandroid.testInstrumentationRunnerArguments.class=$TEST_CLASS")
fi
if [ "$WAKE_SURFACE" = "true" ]; then
  args+=("-Pandroid.testInstrumentationRunnerArguments.wakeSurface=true")
fi

echo "==> Rodando connectedDebugAndroidTest"
"$GRADLEW" connectedDebugAndroidTest "${args[@]}"
