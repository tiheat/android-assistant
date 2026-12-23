#!/usr/bin/env bash
# Funções de UI pelo host (uiautomator dump), usadas pelos scripts e2e do ciclo de vida e do
# smoke de release, que não rodam dentro do processo do app.
# Uso: source .github/scripts/e2e-ui.sh

ADB="${ADB:-adb}"

# Valor de uma string do app (res/values/strings*.xml), para não duplicar textos nos scripts.
app_string() {
  python3 - "$1" <<'PY'
import glob, sys, xml.etree.ElementTree as ET
name = sys.argv[1]
for path in sorted(glob.glob("app/src/main/res/values/strings*.xml")):
    for s in ET.parse(path).getroot().iter("string"):
        if s.get("name") == name:
            print((s.text or "").replace("\\'", "'"))
            sys.exit(0)
sys.exit(1)
PY
}

# Toca no primeiro nó cujo text/content-desc é exatamente $1. Falha se não achar em $2 s (padrão 20).
tap_text() {
  local text="$1" timeout="${2:-20}" end=$((SECONDS + ${2:-20})) xml bounds
  while [ "$SECONDS" -lt "$end" ]; do
    "$ADB" shell uiautomator dump /sdcard/e2e-ui.xml >/dev/null 2>&1 < /dev/null
    xml="$("$ADB" exec-out cat /sdcard/e2e-ui.xml 2>/dev/null)"
    bounds="$(python3 - "$text" "$xml" <<'PY'
import sys, re, xml.etree.ElementTree as ET
want, raw = sys.argv[1], sys.argv[2]
try:
    root = ET.fromstring(raw)
except ET.ParseError:
    sys.exit(0)
for n in root.iter("node"):
    if n.get("text") == want or n.get("content-desc") == want:
        m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", n.get("bounds", ""))
        if m:
            x1, y1, x2, y2 = map(int, m.groups())
            print((x1 + x2) // 2, (y1 + y2) // 2)
            break
PY
)"
    if [ -n "$bounds" ]; then
      # shellcheck disable=SC2086
      "$ADB" shell input tap $bounds < /dev/null
      return 0
    fi
    sleep 1
  done
  echo "não achei '$text' na tela em ${timeout}s" >&2
  return 1
}

# Texto atual da notificação do serviço (id 1001) do app.
service_notification_text() {
  "$ADB" shell dumpsys notification --noredact < /dev/null | tr -d '\r' | awk -v pkg="$1" '
    /NotificationRecord\(/ { inrec = (index($0, "pkg=" pkg) > 0 && index($0, "id=1001") > 0) }
    inrec && /android.text=/ { sub(/.*android.text=[^(]*\(/, ""); sub(/\)$/, ""); print; exit }'
}

service_running() {
  grep -q "ServiceRecord.*AssistantService" <<<"$("$ADB" shell dumpsys activity services "$1" < /dev/null)"
}

wake_unlock() {
  "$ADB" shell input keyevent KEYCODE_WAKEUP < /dev/null
  "$ADB" shell wm dismiss-keyguard < /dev/null >/dev/null 2>&1 || "$ADB" shell input keyevent 82 < /dev/null
  sleep 1
}

# ---------------------------------------------------------------- estado do aparelho do usuário
# Os scripts e2e mexem no assistente padrão (papel ASSISTANT) e no modo "sempre ouvindo". Estas
# funções guardam o valor de antes e restauram no fim (chamadas por um `trap ... EXIT`), para o
# aparelho real (A32) voltar como estava mesmo se o script ou a instrumentação morrer no meio.

E2E_PKG="${E2E_PKG:-com.tiago.androidassistant}"
E2E_RUNNER_CLASS="${RUNNER_CLASS:-com.tiago.androidassistant.DeviceModelsAndroidJUnitRunner}"
E2E_PREVIOUS_ASSISTANT="__unset__"
E2E_PREVIOUS_ALWAYS=""

_sdk() { "$ADB" shell getprop ro.build.version.sdk < /dev/null | tr -d '\r'; }

# Guarda quem é o assistente padrão agora (Android 10+; vazio = nenhum).
save_assistant_role() {
  [ "$(_sdk)" -ge 29 ] || return 0
  E2E_PREVIOUS_ASSISTANT="$("$ADB" shell cmd role get-role-holders android.app.role.ASSISTANT < /dev/null 2>/dev/null | tr -d '\r' | head -1 | xargs)"
  echo "Assistente padrão antes: ${E2E_PREVIOUS_ASSISTANT:-nenhum}"
}

# Volta o assistente padrão ao que era (o papel é exclusivo: adicionar outro troca).
restore_assistant_role() {
  [ "$E2E_PREVIOUS_ASSISTANT" != "__unset__" ] || return 0
  local now
  now="$("$ADB" shell cmd role get-role-holders android.app.role.ASSISTANT < /dev/null 2>/dev/null | tr -d '\r' | head -1 | xargs)"
  [ "$now" = "$E2E_PREVIOUS_ASSISTANT" ] && return 0
  if [ -n "$E2E_PREVIOUS_ASSISTANT" ]; then
    "$ADB" shell cmd role add-role-holder android.app.role.ASSISTANT "$E2E_PREVIOUS_ASSISTANT" 0 < /dev/null >/dev/null 2>&1
  else
    "$ADB" shell cmd role remove-role-holder android.app.role.ASSISTANT "$E2E_PKG" 0 < /dev/null >/dev/null 2>&1
  fi
  echo "Assistente padrão restaurado: ${E2E_PREVIOUS_ASSISTANT:-nenhum}"
}

# Lê o "sempre ouvindo" do app (precisa dos APKs debug + teste instalados); vazio se não deu.
read_always_listening() {
  "$ADB" shell am instrument -w -r -e readAlwaysListening true \
    -e class com.tiago.androidassistant.service.AlwaysListeningControlDeviceTest#informarModoSempreOuvindo \
    "$E2E_PKG.test/$E2E_RUNNER_CLASS" < /dev/null 2>/dev/null | tr -d '\r' \
    | sed -n 's/^INSTRUMENTATION_STATUS: alwaysListening=//p' | head -1
}

# Grava o "sempre ouvindo" (true|false); 0 se a instrumentação confirmou.
set_always_listening() {
  local out
  out="$("$ADB" shell am instrument -w -e alwaysListening "$1" \
    -e class com.tiago.androidassistant.service.AlwaysListeningControlDeviceTest#aplicarModoSempreOuvindo \
    "$E2E_PKG.test/$E2E_RUNNER_CLASS" < /dev/null 2>/dev/null | tr -d '\r')"
  grep -q '^OK (1 test)' <<<"$out"
}

save_always_listening() {
  E2E_PREVIOUS_ALWAYS="$(read_always_listening)"
  echo "Sempre ouvindo antes: ${E2E_PREVIOUS_ALWAYS:-desconhecido}"
}

# Restaura o valor guardado se ele mudou. O fim do `am instrument` força a parada do app: com o
# modo ligado, a escuta volta no próximo boot/atualização ou ao abrir o app.
restore_always_listening() {
  case "$E2E_PREVIOUS_ALWAYS" in true | false) ;; *) return 0 ;; esac
  [ "$(read_always_listening)" = "$E2E_PREVIOUS_ALWAYS" ] && return 0
  if set_always_listening "$E2E_PREVIOUS_ALWAYS"; then
    echo "Sempre ouvindo restaurado: $E2E_PREVIOUS_ALWAYS"
  else
    echo "AVISO: não deu para restaurar o sempre ouvindo ($E2E_PREVIOUS_ALWAYS); ajuste no app" >&2
  fi
}
