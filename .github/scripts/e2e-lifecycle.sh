#!/usr/bin/env bash
# Cenários de ciclo de vida do modo "sempre ouvindo" que não cabem num teste dentro do processo
# do app (IDs C-xx em docs/e2e-roteiro-device.md):
#   C-01 atualização (adb install -r -> MY_PACKAGE_REPLACED) restaura a escuta
#   C-02 processo morto (kill -9) -> serviço sticky volta e restaura
#   C-03 tela apagada por 30 s com a escuta ligada: serviço e processo seguem vivos
#   C-04 boot simulado (BOOT_COMPLETED via adb root; só emulador/userdebug) restaura ou avisa
#   C-05 reboot real (só com REAL_REBOOT=true; manual no A32)
#
# Pré-requisito: APKs debug e de teste instalados e modelos semeados (run-instrumented.sh).
# Resultado em $ARTIFACTS_DIR/lifecycle.txt; sai != 0 se algum cenário falhar.
set -uo pipefail
cd "$(dirname "$0")/../.." || exit 1
# shellcheck source=e2e-ui.sh
source .github/scripts/e2e-ui.sh

PKG="com.tiago.androidassistant"
RUNNER_CLASS="${RUNNER_CLASS:-com.tiago.androidassistant.DeviceModelsAndroidJUnitRunner}"
ARTIFACTS_DIR="${ARTIFACTS_DIR:-app/build/e2e-artifacts}"
REAL_REBOOT="${REAL_REBOOT:-false}"
APK="app/build/outputs/apk/debug/app-debug.apk"
mkdir -p "$ARTIFACTS_DIR"
report="$ARTIFACTS_DIR/lifecycle.txt"
: > "$report"
failures=0

adb_sh() { "$ADB" shell "$@" < /dev/null; }
result() { # id status detalhe
  printf '%-5s %-5s %s\n' "$1" "$2" "$3" | tee -a "$report"
  [ "$2" = "FAIL" ] && failures=$((failures + 1))
  return 0
}
always() {
  local out
  out="$(adb_sh am instrument -w -e alwaysListening "$1" \
    -e class com.tiago.androidassistant.service.AlwaysListeningControlDeviceTest#aplicarModoSempreOuvindo \
    "$PKG.test/$RUNNER_CLASS" | tr -d '\r')"
  grep -q '^OK (1 test)' <<<"$out"
}
wait_log() { # regex timeout_s -> 0 se apareceu no logcat
  local end=$((SECONDS + $2))
  while [ "$SECONDS" -lt "$end" ]; do
    grep -qE "$1" <<<"$(adb_sh logcat -d -s 'ListeningRestore:*' 'AssistantService:*')" && return 0
    sleep 2
  done
  return 1
}
restore_outcome() { # serviço de pé ou notificação "toque para reativar" (Android 14+/15 restringem FGS de microfone em segundo plano)
  local end=$((SECONDS + ${1:-30}))
  while [ "$SECONDS" -lt "$end" ]; do
    if service_running "$PKG"; then echo "serviço em execução"; return 0; fi
    if grep -q "pkg=$PKG.*id=1002" <<<"$(adb_sh dumpsys notification --noredact)"; then
      echo "início recusado pelo sistema: notificação 'toque para reativar'"; return 0
    fi
    sleep 2
  done
  echo "nem serviço nem notificação de reativação"
  return 1
}
no_crash() { ! grep -q "Process: $PKG" <<<"$(adb_sh logcat -d -b crash)"; }

SDK="$(adb_sh getprop ro.build.version.sdk | tr -d '\r')"
echo "==> Ciclo de vida (API $SDK)" | tee -a "$report"
wake_unlock
adb_sh pm grant "$PKG" android.permission.RECORD_AUDIO
[ "$SDK" -ge 33 ] && adb_sh pm grant "$PKG" android.permission.POST_NOTIFICATIONS
# Guarda o modo do usuário (aparelho real) para restaurar no fim.
previous="$(adb_sh am instrument -w -r -e readAlwaysListening true \
  -e class com.tiago.androidassistant.service.AlwaysListeningControlDeviceTest#informarModoSempreOuvindo \
  "$PKG.test/$RUNNER_CLASS" | tr -d '\r' | sed -n 's/^INSTRUMENTATION_STATUS: alwaysListening=//p' | head -1)"
echo "Sempre ouvindo antes: ${previous:-desconhecido}" | tee -a "$report"
always true || { result SETUP FAIL "não liguei o sempre ouvindo"; exit 1; }
adb_sh logcat -c

# C-01: atualização do app
"$ADB" install -r -t "$APK" >/dev/null
if wait_log "MY_PACKAGE_REPLACED: restaurando" 30; then
  detail="$(restore_outcome 30)" && result C-01 PASS "MY_PACKAGE_REPLACED -> $detail" || result C-01 FAIL "$detail"
else
  result C-01 FAIL "receiver não restaurou depois do install -r"
fi

# Garante o serviço de pé pela tela (início em primeiro plano é sempre permitido).
if ! service_running "$PKG"; then
  adb_sh am start -W -n "$PKG/.MainActivity" >/dev/null
  tap_text "$(app_string assistant_start_listening)" 30 || true
  sleep 5
fi

# C-02: processo morto
if service_running "$PKG"; then
  pid="$(adb_sh pidof "$PKG" | tr -d '\r')"
  adb_sh logcat -c
  adb_sh run-as "$PKG" kill -9 "$pid"
  if wait_log "Restaurando a escuta sempre ligada|startForeground falhou" 90; then
    newpid="$(adb_sh pidof "$PKG" | tr -d '\r')"
    detail="$(restore_outcome 30)" && result C-02 PASS "pid $pid -> $newpid; $detail" || result C-02 FAIL "$detail"
  else
    result C-02 FAIL "serviço sticky não voltou em 90 s depois do kill -9"
  fi
else
  result C-02 FAIL "serviço não estava de pé para matar o processo"
fi

# C-03: tela apagada
if service_running "$PKG"; then
  pid="$(adb_sh pidof "$PKG" | tr -d '\r')"
  adb_sh input keyevent KEYCODE_SLEEP
  sleep 30
  if service_running "$PKG" && [ "$(adb_sh pidof "$PKG" | tr -d '\r')" = "$pid" ]; then
    result C-03 PASS "serviço e processo ($pid) vivos depois de 30 s de tela apagada"
  else
    result C-03 FAIL "serviço/processo caiu com a tela apagada"
  fi
  wake_unlock
else
  result C-03 SKIP "serviço não estava de pé"
fi

# C-04: boot simulado (precisa de adb root: emulador google_apis/userdebug)
if grep -qiE "restarting|already running as root" <<<"$("$ADB" root 2>&1)"; then
  sleep 3
  "$ADB" wait-for-device
  adb_sh am force-stop "$PKG"
  adb_sh logcat -c
  adb_sh am broadcast -a android.intent.action.BOOT_COMPLETED -p "$PKG" >/dev/null
  if wait_log "BOOT_COMPLETED: restaurando" 30; then
    detail="$(restore_outcome 30)" && result C-04 PASS "BOOT_COMPLETED -> $detail" || result C-04 FAIL "$detail"
  else
    result C-04 FAIL "receiver não reagiu ao BOOT_COMPLETED"
  fi
  "$ADB" unroot >/dev/null 2>&1 || true
  sleep 3
  "$ADB" wait-for-device
else
  result C-04 SKIP "sem adb root (aparelho de produção): use o reboot real do roteiro"
fi

# C-05: reboot real (opcional)
if [ "$REAL_REBOOT" = "true" ]; then
  "$ADB" reboot
  "$ADB" wait-for-device
  until [ "$(adb_sh getprop sys.boot_completed | tr -d '\r')" = "1" ]; do sleep 2; done
  echo "Desbloqueie o aparelho (o BOOT_COMPLETED só chega depois do 1º desbloqueio)…"
  if wait_log "BOOT_COMPLETED: restaurando" 300; then
    detail="$(restore_outcome 60)" && result C-05 PASS "reboot -> $detail" || result C-05 FAIL "$detail"
  else
    result C-05 FAIL "sem restauração em 5 min depois do reboot"
  fi
else
  result C-05 SKIP "REAL_REBOOT=true para reiniciar o aparelho"
fi

if no_crash; then result CRASH PASS "nenhum crash do app no buffer de crash"; else result CRASH FAIL "crash do app (ver logcat -b crash)"; fi
adb_sh logcat -d -b crash > "$ARTIFACTS_DIR/lifecycle-crash.txt" 2>/dev/null || true
adb_sh logcat -d -v threadtime > "$ARTIFACTS_DIR/lifecycle-logcat.txt" 2>/dev/null || true

# Desliga o modo e o serviço; volta ao valor do usuário se ele estava ligado.
always false || true
if [ "$previous" = "true" ]; then always true || true; fi
echo "Ciclo de vida: $failures falha(s). Relatório: $report"
exit $((failures > 0))
