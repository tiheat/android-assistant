#!/usr/bin/env bash
# Uma sessão de emulador do CI (o android-emulator-runner roda o `script` linha a linha, então
# tudo o que usa o emulador fica aqui): suíte instrumentada, ciclo de vida e smoke de release.
#   SUITE=smoke|full, RUN_LIFECYCLE=true|false, RUN_RELEASE_SMOKE=true|false (+ variáveis do
#   run-instrumented.sh). Sai != 0 se qualquer etapa falhar, depois de rodar todas.
set -uo pipefail
cd "$(dirname "$0")/../.." || exit 1

status=0
bash .github/scripts/run-instrumented.sh || status=1
if [ "${RUN_LIFECYCLE:-false}" = "true" ] && [ -z "${TEST_CLASS:-}" ]; then
  bash .github/scripts/e2e-lifecycle.sh || status=1
fi
if [ "${RUN_RELEASE_SMOKE:-false}" = "true" ] && [ -z "${TEST_CLASS:-}" ]; then
  bash .github/scripts/release-smoke.sh || status=1
fi
exit "$status"
