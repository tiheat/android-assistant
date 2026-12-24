#!/usr/bin/env bash
# Roda os testes instrumentados/e2e num emulador ou aparelho (ANDROID_SERIAL escolhe).
#
#   SUITE=smoke|full|device|all  (padrão full)
#     smoke  -> só @Smoke (PR/push no CI)
#     full   -> tudo menos @DeviceOnly (nightly no CI, matriz de API)
#     device -> tudo, inclusive @DeviceOnly com -e deviceOnly true (Galaxy A32, áudio real)
#     all    -> sem filtro de categoria (os @DeviceOnly se pulam sem -e deviceOnly true)
#   TEST_CLASS=...       filtro de classe/método do runner (opcional)
#   WAKE_SURFACE=true    testes que mexem no papel de assistente/Home (padrão true)
#   SEED_MODELS=true     semeia app/build/device-models em files/models (só o que falta)
#   PERMISSION_DENIED_PASS=auto|true|false  passe extra com RECORD_AUDIO revogada (U-04)
#   ARTIFACTS_DIR=app/build/e2e-artifacts   logcat, screenshots/pilhas de falha, métricas
#   EXTRA_ARGS="-e metricsTolerance 1.5"    argumentos extras do runner (-e chave valor ...)
set -uo pipefail

PKG="com.tiago.lume"
TEST_PKG="$PKG.test"
RUNNER_CLASS="${RUNNER_CLASS:-com.tiago.androidassistant.DeviceModelsAndroidJUnitRunner}"
MODELS_DIR="app/build/device-models"
SUITE="${SUITE:-full}"
TEST_CLASS="${TEST_CLASS:-}"
WAKE_SURFACE="${WAKE_SURFACE:-true}"
SEED_MODELS="${SEED_MODELS:-true}"
PERMISSION_DENIED_PASS="${PERMISSION_DENIED_PASS:-auto}"
ARTIFACTS_DIR="${ARTIFACTS_DIR:-app/build/e2e-artifacts}"
EXTRA_ARGS="${EXTRA_ARGS:-}"
ADB="${ADB:-adb}"
GRADLEW="${GRADLEW:-./gradlew}"
ANNOTATION_PKG="com.tiago.androidassistant.e2e"

die() { echo "ERRO: $*" >&2; exit 1; }

[[ "$SUITE" =~ ^(smoke|full|device|all)$ ]] || die "SUITE inválida: '$SUITE' (smoke|full|device|all)"
if [ -n "$TEST_CLASS" ] && [[ ! "$TEST_CLASS" =~ ^[A-Za-z0-9_.,#$]+$ ]]; then die "TEST_CLASS inválido: '$TEST_CLASS'"; fi
[[ "$WAKE_SURFACE" =~ ^(true|false)$ ]] || die "WAKE_SURFACE deve ser true ou false: '$WAKE_SURFACE'"
[[ "$PERMISSION_DENIED_PASS" =~ ^(auto|true|false)$ ]] || die "PERMISSION_DENIED_PASS deve ser auto|true|false"
if [ -n "$EXTRA_ARGS" ] && [[ ! "$EXTRA_ARGS" =~ ^(-e\ [A-Za-z0-9_]+\ [A-Za-z0-9_.,:-]+\ ?)+$ ]]; then
  die "EXTRA_ARGS inválido: use pares '-e chave valor'"
fi

adb_sh() { "$ADB" shell "$@" < /dev/null; }
# shellcheck source=e2e-ui.sh
source "$(dirname "$0")/e2e-ui.sh"

"$ADB" wait-for-device < /dev/null
boot_end=$((SECONDS + 300))
until [ "$(adb_sh getprop sys.boot_completed | tr -d '\r')" = "1" ]; do
  [ "$SECONDS" -lt "$boot_end" ] || die "aparelho não terminou o boot em 300 s"
  sleep 2
done
SDK="$(adb_sh getprop ro.build.version.sdk | tr -d '\r')"
echo "==> Aparelho: API $SDK ($(adb_sh getprop ro.product.model | tr -d '\r')), suíte $SUITE"

echo "==> Instalando os APKs debug e de teste"
"$GRADLEW" installDebug installDebugAndroidTest "-PandroidTestInstrumentationRunner=$RUNNER_CLASS" --console=plain \
  || die "installDebug/installDebugAndroidTest falhou"

# Aparelho do usuário: o assistente padrão e o "sempre ouvindo" voltam ao que eram no fim, mesmo
# se a instrumentação morrer no meio (os testes também restauram no @After).
save_assistant_role
save_always_listening
cleanup() {
  restore_always_listening
  restore_assistant_role
}
trap cleanup EXIT

if [ "$SEED_MODELS" = "true" ]; then
  if [ ! -d "$MODELS_DIR" ] || [ -z "$(find "$MODELS_DIR" -type f -print -quit)" ]; then
    die "$MODELS_DIR vazio; rode mise run device-models antes"
  fi
  # Um arquivo por vez via "run-as sh -c 'cat > ...'": o app grava com o próprio uid. O tar tentava
  # chown para o uid/gid do runner (1001) e o toybox do API 26 falhava ("chown: Operation not
  # permitted"), sem extrair nada. cat > trunca, então um arquivo divergente é substituído.
  seed_one() {
    local rel="$1" file="$2" dir
    dir="$(dirname "files/models/$rel")"
    adb_sh "run-as $PKG mkdir -p $dir" || return 1
    "$ADB" shell "run-as $PKG sh -c 'cat > files/models/$rel'" < "$file"
  }
  missing=0
  while IFS= read -r file; do
    rel="${file#"$MODELS_DIR"/}"
    expected="$(wc -c < "$file" | tr -d ' ')"
    actual="$(adb_sh "run-as $PKG stat -c %s files/models/$rel" 2>/dev/null | tr -d '\r')"
    if [ "$actual" != "$expected" ]; then
      [ "$missing" -gt 0 ] || echo "==> Semeando modelos em files/models via run-as"
      missing=$((missing + 1))
      echo "    $rel ($expected bytes)"
      seed_one "$rel" "$file" || die "falha ao copiar $rel para files/models"
    fi
  done < <(find "$MODELS_DIR" -type f | sort)
  seeded=0
  while IFS= read -r file; do
    rel="${file#"$MODELS_DIR"/}"
    expected="$(wc -c < "$file" | tr -d ' ')"
    actual="$(adb_sh "run-as $PKG stat -c %s files/models/$rel" 2>/dev/null | tr -d '\r')"
    [ "$actual" = "$expected" ] || die "seed não aplicou $rel (esperado $expected bytes, no device '${actual:-}')"
    seeded=$((seeded + 1))
  done < <(find "$MODELS_DIR" -type f | sort)
  echo "Seed OK: $seeded arquivo(s) em files/models"
fi

grant_permissions() {
  adb_sh pm grant "$PKG" android.permission.RECORD_AUDIO
  if [ "$SDK" -ge 33 ]; then adb_sh pm grant "$PKG" android.permission.POST_NOTIFICATIONS; fi
}

echo "==> Permissões e papel de assistente"
grant_permissions || die "pm grant falhou"
if [ "$SDK" -ge 31 ]; then
  adb_sh cmd role add-role-holder android.app.role.ASSISTANT "$PKG" 0 || echo "AVISO: não deu para tornar o app o assistente"
fi
adb_sh "run-as $PKG rm -rf files/e2e-artifacts" || true
adb_sh logcat -c || true

args=(
  "-Pandroid.experimental.testOptions.uninstallIncompatibleApks=true"
  "-Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true"
  "-PandroidTestInstrumentationRunner=$RUNNER_CLASS"
)
# Com TEST_CLASS a classe escolhida roda inteira (o filtro de categoria não se soma a ela).
case "$SUITE" in
  smoke) [ -n "$TEST_CLASS" ] || args+=("-Pandroid.testInstrumentationRunnerArguments.annotation=$ANNOTATION_PKG.Smoke") ;;
  full) [ -n "$TEST_CLASS" ] || args+=("-Pandroid.testInstrumentationRunnerArguments.notAnnotation=$ANNOTATION_PKG.DeviceOnly") ;;
  device) args+=("-Pandroid.testInstrumentationRunnerArguments.deviceOnly=true") ;;
  all) ;;
esac
if [ -n "$TEST_CLASS" ]; then args+=("-Pandroid.testInstrumentationRunnerArguments.class=$TEST_CLASS"); fi
if [ "$WAKE_SURFACE" = "true" ]; then args+=("-Pandroid.testInstrumentationRunnerArguments.wakeSurface=true"); fi
if [ -n "$EXTRA_ARGS" ]; then
  read -r -a extra <<<"$EXTRA_ARGS"
  for ((i = 0; i + 2 < ${#extra[@]}; i += 3)); do
    args+=("-Pandroid.testInstrumentationRunnerArguments.${extra[i + 1]}=${extra[i + 2]}")
  done
fi

echo "==> connectedDebugAndroidTest ${args[*]}"
"$GRADLEW" connectedDebugAndroidTest "${args[@]}" --console=plain
status=$?

# U-04 (permissão negada): revogar mata o processo, então roda num passe próprio, com a
# permissão revogada antes de o processo subir.
run_denied=false
if [ "$PERMISSION_DENIED_PASS" = "true" ]; then run_denied=true; fi
if [ "$PERMISSION_DENIED_PASS" = "auto" ] && [ -z "$TEST_CLASS" ] && [ "$SUITE" != "device" ]; then run_denied=true; fi
if [ "$run_denied" = "true" ]; then
  echo "==> Passe com RECORD_AUDIO revogada (E2ePermissionDeniedDeviceTest)"
  adb_sh am force-stop "$PKG" || true
  # Zera "negado antes"/"não perguntar de novo" (Android 11+ não mostra o diálogo depois de 2 negações).
  adb_sh pm clear-permission-flags "$PKG" android.permission.RECORD_AUDIO user-set user-fixed >/dev/null 2>&1 || true
  adb_sh pm revoke "$PKG" android.permission.RECORD_AUDIO || true
  out="$(adb_sh am instrument -w -r -e permissionDenied true -e class "$ANNOTATION_PKG.E2ePermissionDeniedDeviceTest" "$TEST_PKG/$RUNNER_CLASS" | tr -d '\r')"
  echo "$out" | grep -E 'INSTRUMENTATION_(STATUS_CODE|CODE)|^OK|FAILURES|Tests run|stack=' | head -40
  mkdir -p "$ARTIFACTS_DIR"
  echo "$out" > "$ARTIFACTS_DIR/permission-denied-pass.txt"
  if ! grep -q '^OK (1 test)' <<<"$out" || grep -qE 'INSTRUMENTATION_STATUS_CODE: -(1|2|4)$' <<<"$out"; then
    echo "ERRO: passe de permissão negada falhou ou foi pulado (ver $ARTIFACTS_DIR/permission-denied-pass.txt)" >&2
    status=1
  fi
  grant_permissions || true
fi

echo "==> Coletando artefatos em $ARTIFACTS_DIR"
mkdir -p "$ARTIFACTS_DIR"
"$ADB" exec-out run-as "$PKG" sh -c 'test -d files/e2e-artifacts && tar cf - files/e2e-artifacts' 2>/dev/null \
  | tar xf - -C "$ARTIFACTS_DIR" 2>/dev/null || true
adb_sh logcat -d -v threadtime > "$ARTIFACTS_DIR/logcat.txt" 2>/dev/null || true
grep -h 'E2E_METRIC' "$ARTIFACTS_DIR/logcat.txt" | sed 's/.*E2E_METRIC/E2E_METRIC/' > "$ARTIFACTS_DIR/metrics.txt" || true
grep -h 'TTS_PROBE' "$ARTIFACTS_DIR/logcat.txt" | sed 's/.*TTS_PROBE/TTS_PROBE/' > "$ARTIFACTS_DIR/tts-probe.txt" || true
if [ -s "$ARTIFACTS_DIR/metrics.txt" ]; then
  echo "Métricas:"
  cat "$ARTIFACTS_DIR/metrics.txt"
fi
if [ "$status" -ne 0 ] && command -v adb >/dev/null; then
  adb_sh screencap -p /sdcard/e2e-final.png && "$ADB" pull /sdcard/e2e-final.png "$ARTIFACTS_DIR/final-screen.png" >/dev/null 2>&1 || true
fi
exit "$status"
