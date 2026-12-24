#!/usr/bin/env bash
# Testa github-release.sh com um `gh` falso (mise run release-version-test): criação, idempotência,
# ausência de assets e validação de argumentos.
set -uo pipefail
cd "$(dirname "$0")/../.." || exit 1
script=.github/scripts/github-release.sh
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir "$tmp/bin"
cat > "$tmp/bin/gh" <<'FAKE'
#!/usr/bin/env bash
echo "$*" >> "$FAKE_LOG"
case "$1 $2" in
  "release view") [ -f "$FAKE_STATE/$3" ] ;;
  "release create") touch "$FAKE_STATE/$3" ;;
  "release edit") [ -f "$FAKE_STATE/$3" ] ;;
esac
FAKE
chmod +x "$tmp/bin/gh"
export PATH="$tmp/bin:$PATH" FAKE_LOG="$tmp/log" FAKE_STATE="$tmp" GITHUB_REPOSITORY=o/r GH_TOKEN=x
fails=0
# expect <descrição> <0|1 (status esperado)> <comando...>
expect() {
  local desc="$1" want="$2"; shift 2
  "$@" >/dev/null 2>&1
  local got=$?
  if { [ "$want" = 0 ] && [ "$got" -eq 0 ]; } || { [ "$want" = 1 ] && [ "$got" -ne 0 ]; }; then
    echo "ok   $desc"
  else
    echo "FAIL $desc"
    fails=$((fails + 1))
  fi
}
log_has() { grep -Eq "$1" "$tmp/log"; }

expect "cria a release" 0 bash "$script" v0.1.0 0.1.0 100 0123456789abcdef
expect "create com verify-tag e notas geradas" 0 log_has '^release create v0.1.0 .*--verify-tag.*--generate-notes'
: > "$tmp/log"
expect "re-run não falha" 0 bash "$script" v0.1.0 0.1.0 100 0123456789abcdef
expect "re-run não cria de novo" 1 log_has '^release create'
expect "re-run só edita o título" 0 log_has '^release edit v0.1.0 .*--title v0.1.0'
expect "nenhum asset/arquivo no gh" 1 grep -Eqi 'upload|\.aab|\.apk|mapping|SHA256SUMS' "$tmp/log"
expect "tag diferente do versionName recusada" 1 bash "$script" v0.1.1 0.1.0 100 abc
expect "tag sem v recusada" 1 bash "$script" 0.1.0 0.1.0 100 abc
expect "versionCode inválido recusado" 1 bash "$script" v0.1.0 0.1.0 x abc
[ "$fails" -eq 0 ] || { echo "$fails teste(s) falharam" >&2; exit 1; }
