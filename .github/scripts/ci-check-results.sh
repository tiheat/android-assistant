#!/usr/bin/env bash
# Confere os XMLs dos instrumentados (classe inteira pulada = falha) com as exceções esperadas
# por suíte/API. Variáveis: SUITE, API_LEVEL, WAKE_SURFACE, TEST_CLASS.
set -euo pipefail
cd "$(dirname "$0")/../.."

SUITE="${SUITE:-full}"
API_LEVEL="${API_LEVEL:-35}"
WAKE_SURFACE="${WAKE_SURFACE:-true}"
TEST_CLASS="${TEST_CLASS:-}"
p=com.tiago.androidassistant  # package Kotlin das classes de teste (o applicationId é com.tiago.lume; ADR 0021)

# Roda num passe próprio (permissão revogada); no passe do Gradle é pulado por desenho.
args=(--allow-skipped-class "$p.e2e.E2ePermissionDeniedDeviceTest")
wake_classes=("$p.voice.WakeSurfaceDeviceTest" "$p.voice.VoiceServiceRebindDeviceTest" "$p.voice.WakeFollowUpDeviceTest" "$p.voice.WakeMicPolicyDeviceTest")
if [ "$API_LEVEL" -lt 31 ]; then
  # Assistente digital (VoiceInteractionService) só no Android 12+.
  args+=(--allow-skipped-class "$p.voice.VoiceInteractionManifestDeviceTest")
fi

if [ -n "$TEST_CLASS" ]; then
  args+=(--require-class "$TEST_CLASS")
elif [ "$SUITE" = "smoke" ]; then
  for c in e2e.E2eVoiceScenariosDeviceTest e2e.E2eLlmDeviceTest e2e.E2eServiceLifecycleDeviceTest e2e.E2eUiDeviceTest; do
    args+=(--require-class "$p.$c")
  done
  [ "$API_LEVEL" -ge 31 ] && args+=(--require-class "$p.voice.VoiceInteractionManifestDeviceTest")
else
  for c in e2e.E2eVoiceScenariosDeviceTest e2e.E2eLlmDeviceTest e2e.E2eServiceLifecycleDeviceTest e2e.E2eUiDeviceTest e2e.E2eTtsProbeDeviceTest core.VoicePipelineDeviceTest; do
    args+=(--require-class "$p.$c")
  done
  if [ "$WAKE_SURFACE" = "true" ] && [ "$API_LEVEL" -ge 31 ]; then
    for c in "${wake_classes[@]}"; do args+=(--require-class "$c"); done
  else
    for c in "${wake_classes[@]}"; do args+=(--allow-skipped-class "$c"); done
  fi
fi

python3 .github/scripts/check-instrumented-results.py "${args[@]}"
