#!/usr/bin/env bash
# Resumo em Markdown (GITHUB_STEP_SUMMARY) dos artefatos e2e: métricas, sondagem de TTS,
# ciclo de vida e smoke de release. Nunca falha.
d="${ARTIFACTS_DIR:-app/build/e2e-artifacts}"
echo "## E2E ${SUITE:-?} — API ${API_LEVEL:-?}"
section() { # título arquivo
  if [ -s "$d/$2" ]; then
    echo
    echo "### $1"
    echo '```'
    cat "$d/$2"
    echo '```'
  fi
}
section "Métricas (E2E_METRIC; tetos em app/src/androidTest/assets/e2e/metrics-baseline.json)" metrics.txt
section "Sondagem do TTS do sistema" tts-probe.txt
section "Ciclo de vida (C-xx)" lifecycle.txt
section "Smoke de release (R-xx)" release-smoke.txt
fails="$(find "$d/files/e2e-artifacts" -name '*.png' 2>/dev/null | wc -l | tr -d ' ')"
if [ "${fails:-0}" -gt 0 ]; then
  echo
  echo "Falhas com screenshot/logcat: $fails (artifact \`e2e-*\`, pasta files/e2e-artifacts)."
fi
exit 0
