#!/usr/bin/env bash
# Valida as entradas do workflow_dispatch e exporta TEST_CLASS/WAKE_SURFACE para os passos
# seguintes. Fora do dispatch: suíte inteira, wakeSurface só no API 35 (o papel de assistente/
# VoiceInteractionService só existe no Android 12+ e os testes do painel dependem dele).
set -euo pipefail

test_class=""
wake_surface="true"
if [ "${GITHUB_EVENT_NAME:-}" = "workflow_dispatch" ]; then
  test_class="${INPUT_TEST_CLASS:-}"
  wake_surface="${INPUT_WAKE_SURFACE:-true}"
fi
[ -n "$wake_surface" ] || wake_surface="true"
if [ "${API_LEVEL:-35}" -lt 31 ]; then wake_surface="false"; fi
if [[ ! "$test_class" =~ ^[A-Za-z0-9_.,#$]*$ ]]; then
  echo "ERRO: test_class inválido: use apenas letras, números, _, ., ,, # e \$" >&2
  exit 1
fi
if [ "$wake_surface" != "true" ] && [ "$wake_surface" != "false" ]; then
  echo "ERRO: wake_surface deve ser true ou false" >&2
  exit 1
fi
{
  echo "TEST_CLASS=$test_class"
  echo "WAKE_SURFACE=$wake_surface"
} >> "$GITHUB_ENV"
