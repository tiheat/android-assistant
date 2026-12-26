#!/usr/bin/env bash
# Smoke do APK de release (IDs R-xx em docs/e2e-roteiro-device.md):
#   R-01 APK release tem as libs nativas das duas ABIs (arm64-v8a, x86_64) e nada de x86/armv7
#   R-02 instala por cima (install -r) e abre a tela principal sem crash
#   R-03 "Iniciar escuta" sobe o serviço e chega a "ouvindo" (motores nativos carregados)
#   R-04 invocação do assistente (KEYCODE_ASSIST) abre a captura (sherpa-onnx: Silero) sem crash
#
# O APK é assinado com a chave de DEBUG (-PreleaseDebugSigning=true, ADR 0019) só para instalar;
# nunca distribuir.
# Mesma assinatura do debug: instalado por cima do debug, reaproveita os modelos já semeados
# (sem baixar ~114 MB). Sem modelos, o app baixa (rede) e o R-03 demora mais.
set -uo pipefail
cd "$(dirname "$0")/../.." || exit 1
# shellcheck source=e2e-ui.sh
source .github/scripts/e2e-ui.sh

PKG="com.tiago.lume"
ARTIFACTS_DIR="${ARTIFACTS_DIR:-app/build/e2e-artifacts}"
LISTEN_TIMEOUT="${LISTEN_TIMEOUT:-300}"
APK="app/build/outputs/apk/release/app-release.apk"
mkdir -p "$ARTIFACTS_DIR"
report="$ARTIFACTS_DIR/release-smoke.txt"
: > "$report"
failures=0
adb_sh() { "$ADB" shell "$@" < /dev/null; }
DEBUG_APK="app/build/outputs/apk/debug/app-debug.apk"
# No fim: assistente padrão de antes e, se houver APK debug, o debug de volta por cima do release
# (mesma assinatura: dados e modelos ficam). RESTORE_DEBUG=false mantém o release instalado.
save_assistant_role
cleanup() {
  if [ "${RESTORE_DEBUG:-true}" = "true" ] && [ -f "$DEBUG_APK" ]; then
    "$ADB" install -r -t "$DEBUG_APK" >/dev/null 2>&1 && echo "APK debug reinstalado (RESTORE_DEBUG=false mantém o release)"
  fi
  restore_assistant_role
}
trap cleanup EXIT
result() {
  printf '%-5s %-5s %s\n' "$1" "$2" "$3" | tee -a "$report"
  [ "$2" = "FAIL" ] && failures=$((failures + 1))
  return 0
}

if [ "${SKIP_BUILD:-false}" != "true" ]; then
  ./gradlew assembleRelease -PreleaseDebugSigning=true --console=plain || { result BUILD FAIL "assembleRelease"; exit 1; }
fi

# R-01: conteúdo nativo do APK
libs="$(unzip -Z1 "$APK" 'lib/*' 2>/dev/null)"
missing=""
for abi in arm64-v8a x86_64; do
  for lib in libsherpa-onnx-jni.so libonnxruntime4j_jni.so libonnxruntime.so; do
    grep -qx "lib/$abi/$lib" <<<"$libs" || missing="$missing $abi/$lib"
  done
done
extra="$(grep -E '^lib/(x86|armeabi-v7a)/' <<<"$libs" || true)"
if [ -z "$missing" ] && [ -z "$extra" ]; then
  result R-01 PASS "$(wc -l <<<"$libs" | tr -d ' ') libs nativas, arm64-v8a + x86_64"
else
  result R-01 FAIL "faltando:${missing:- nada}; ABIs a mais: ${extra:-nenhuma}"
fi
za="$(ls "${ANDROID_HOME:-$HOME/Library/Android/sdk}"/build-tools/*/zipalign 2>/dev/null | sort -V | tail -1)"
if [ -n "$za" ]; then
  if "$za" -c -P 16 4 "$APK" >/dev/null 2>&1; then
    echo "      info: libs alinhadas a 16 KB (zipalign -P 16)" | tee -a "$report"
  else
    echo "      aviso: libs NÃO alinhadas a 16 KB (zipalign -P 16); ver exigência do Play para targetSdk 35+" | tee -a "$report"
  fi
fi

# R-02: instala e abre
SDK="$(adb_sh getprop ro.build.version.sdk | tr -d '\r')"
wake_unlock
adb_sh logcat -c
adb_sh logcat -b crash -c
if "$ADB" install -r "$APK" >/dev/null; then
  adb_sh pm grant "$PKG" android.permission.RECORD_AUDIO
  [ "$SDK" -ge 33 ] && adb_sh pm grant "$PKG" android.permission.POST_NOTIFICATIONS
  [ "$SDK" -ge 31 ] && adb_sh cmd role add-role-holder android.app.role.ASSISTANT "$PKG" 0 >/dev/null 2>&1
  if grep -q "Status: ok" <<<"$(adb_sh am start -W -n "$PKG/com.tiago.androidassistant.MainActivity")" && sleep 3 && adb_sh pidof "$PKG" >/dev/null; then
    result R-02 PASS "release instalado e aberto (debuggable=$(adb_sh dumpsys package "$PKG" | grep -c 'DEBUGGABLE' || true))"
  else
    result R-02 FAIL "MainActivity não abriu"
  fi
else
  result R-02 FAIL "adb install -r recusou o APK"
fi

# R-03: escuta real pelo botão
listening="$(app_string assistant_service_listening)"
if tap_text "$(app_string assistant_start_listening)" 30; then
  end=$((SECONDS + LISTEN_TIMEOUT)); text=""
  while [ "$SECONDS" -lt "$end" ]; do
    text="$(service_notification_text "$PKG")"
    [ "$text" = "$listening" ] && break
    case "$text" in *Microfone*) break ;; esac
    sleep 3
  done
  if [ "$text" = "$listening" ]; then
    result R-03 PASS "serviço em '$text'"
  elif [[ "$text" == *Microfone* ]]; then
    # Passe FRACO: os modelos e o openWakeWord (ORT) carregaram, mas o microfone do emulador não
    # abriu; o sherpa-onnx só é exercido no R-04. No aparelho o esperado é o texto de escuta.
    result R-03 WEAK "motores carregados; microfone indisponível ('$text') — passe fraco, ver R-04"
  else
    result R-03 FAIL "notificação ficou em '${text:-<nenhuma>}' em ${LISTEN_TIMEOUT}s"
  fi
else
  result R-03 FAIL "botão Iniciar escuta não encontrado"
fi

# R-04: invocação do assistente (só Android 12+, onde o app é o assistente)
if [ "$SDK" -ge 31 ]; then
  adb_sh input keyevent KEYCODE_ASSIST
  invoked=false
  end=$((SECONDS + 60))
  while [ "$SECONDS" -lt "$end" ]; do
    if grep -q "Invocação do sistema" <<<"$(adb_sh logcat -d -s 'Assistant:*')"; then invoked=true; break; fi
    sleep 2
  done
  if [ "$invoked" = "true" ]; then
    sleep 10 # captura sem fala até o prazo (6 s): carrega o Silero (sherpa-onnx JNI)
    # Além da lib nativa ausente, os erros que o R8 causa quando uma regra keep falta: o JNI do
    # sherpa/ORT procura classe, campo ou método por nome (ADR 0025). Só o processo do app.
    app_pid="$(adb_sh pidof "$PKG" | tr -d '\r')"
    jni_err="$(adb_sh logcat -d ${app_pid:+--pid="$app_pid"} | grep -oE "UnsatisfiedLinkError|NoSuchFieldError|NoSuchMethodError|ClassNotFoundException|JNI DETECTED ERROR" | sort -u | tr '\n' ' ')"
    if [ -n "$jni_err" ]; then
      result R-04 FAIL "erro de JNI/R8 na captura: $jni_err"
    else
      result R-04 PASS "invocação capturou sem erro de lib nativa nem de JNI/R8"
    fi
  else
    result R-04 SKIP "KEYCODE_ASSIST não invocou o app (papel de assistente indisponível na imagem)"
  fi
else
  result R-04 SKIP "assistente digital só no Android 12+"
fi

if grep -q "Process: $PKG" <<<"$(adb_sh logcat -d -b crash)"; then
  result CRASH FAIL "crash do app (ver release-crash.txt)"
else
  result CRASH PASS "nenhum crash do app"
fi
adb_sh logcat -d -b crash > "$ARTIFACTS_DIR/release-crash.txt" 2>/dev/null || true
adb_sh logcat -d -v threadtime > "$ARTIFACTS_DIR/release-logcat.txt" 2>/dev/null || true
adb_sh am force-stop "$PKG" || true
echo "Smoke de release: $failures falha(s). Relatório: $report"
exit $((failures > 0))
