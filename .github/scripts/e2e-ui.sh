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
