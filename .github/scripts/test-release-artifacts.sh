#!/usr/bin/env bash
# shellcheck disable=SC2015
# Testes de release-artifacts.sh (prepare/verify) com arquivos falsos e stubs, sem runner nem SDK.
set -euo pipefail
s="$(cd "$(dirname "$0")" && pwd)/release-artifacts.sh"
fail=0
bad() { echo "FALHOU: $1" >&2; fail=1; }
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT

mk() { # dir formatos...  (apk aab mapping)
  local d="$1"; shift
  mkdir -p "$d/apk/release" "$d/bundle/release" "$d/mapping/release"
  for f in "$@"; do
    case "$f" in
      apk) echo apk > "$d/apk/release/app-release.apk" ;;
      aab) echo aab > "$d/bundle/release/app-release.aab" ;;
      mapping) echo map > "$d/mapping/release/mapping.txt" ;;
    esac
  done
}
run() { # modo artifact dir [env...]
  local mode="$1" art="$2" d="$3"; shift 3
  env IN_ARTIFACT="$art" SRC_DIR="$d" GITHUB_OUTPUT="$d/gh_out" RUNNER_TEMP="$d/rt" "$@" bash "$s" "$mode"
}

# stubs: apksigner falha (bug do formato) ou passa; aapt2 imprime a versão; jarsigner passa/falha
cat > "$work/ok" <<'S'
#!/usr/bin/env bash
case "$1" in
  dump) echo "package: name='x' versionCode='10100' versionName='0.1.1'" ;;
  verify) echo "Signer #1 certificate DN: CN=Upload" ;;
esac
S
cat > "$work/boom" <<'S'
#!/usr/bin/env bash
exit 1
S
chmod +x "$work/ok" "$work/boom"

# 1) both: copia APK+AAB, SHA256SUMS sem o mapping, ready=true
d="$work/a"; mk "$d" apk aab mapping
run prepare both "$d" >/dev/null
for f in app-release.apk app-release.aab SHA256SUMS; do [ -f "$d/release-artifact/$f" ] || bad "both: falta $f"; done
[ ! -e "$d/release-artifact/mapping.txt" ] || bad "mapping copiado para o artifact"
grep -q 'app-release.apk' "$d/release-artifact/SHA256SUMS" && grep -q 'app-release.aab' "$d/release-artifact/SHA256SUMS" || bad "SHA256SUMS incompleto"
grep -q '^ready=true' "$d/gh_out" || bad "ready deveria ser true"
grep -q '^sha=' "$d/gh_out" || bad "sha não definido"

# 2) conferência falha (apksigner quebrado) mas o prepare já deixou o artifact pronto
if run verify both "$d" APKSIGNER="$work/boom" AAPT2="$work/ok" JARSIGNER="$work/ok" >/dev/null 2>&1; then bad "verify devia falhar com apksigner quebrado"; fi
[ -f "$d/release-artifact/app-release.aab" ] || bad "artifact sumiu após falha da conferência"

# 3) verify ok, e versionCode/versionName errados falham
run verify both "$d" APKSIGNER="$work/ok" AAPT2="$work/ok" JARSIGNER="$work/ok" WANT_CODE=10100 WANT_NAME=0.1.1 >/dev/null || bad "verify ok falhou"
if run verify both "$d" APKSIGNER="$work/ok" AAPT2="$work/ok" JARSIGNER="$work/ok" WANT_CODE=999 >/dev/null 2>&1; then bad "versionCode errado devia falhar"; fi
if run verify both "$d" APKSIGNER="$work/ok" AAPT2="$work/ok" JARSIGNER="$work/boom" >/dev/null 2>&1; then bad "AAB sem assinatura devia falhar"; fi

# 4) minify: mapping só em checksum, fora do artifact; ausente falha
run verify both "$d" APKSIGNER="$work/ok" AAPT2="$work/ok" JARSIGNER="$work/ok" MINIFY=true >/dev/null || bad "verify com mapping falhou"
grep -q 'não publicado' "$d/rt/MAPPING_SHA256" || bad "sem MAPPING_SHA256"
d2="$work/b"; mk "$d2" apk aab
if run verify both "$d2" APKSIGNER="$work/ok" AAPT2="$work/ok" JARSIGNER="$work/ok" MINIFY=true >/dev/null 2>&1; then bad "mapping ausente devia falhar"; fi

# 5) só AAB / só APK pedidos
d3="$work/c"; mk "$d3" aab
run prepare aab "$d3" >/dev/null
[ -f "$d3/release-artifact/app-release.aab" ] && [ ! -e "$d3/release-artifact/app-release.apk" ] || bad "aab: conteúdo errado"
grep -q '^missing=$' "$d3/gh_out" || bad "aab: missing deveria ser vazio"
d4="$work/d"; mk "$d4" apk
run prepare apk "$d4" >/dev/null
[ -f "$d4/release-artifact/app-release.apk" ] && [ ! -e "$d4/release-artifact/app-release.aab" ] || bad "apk: conteúdo errado"

# 6) um formato ausente: prepare não falha, publica o que existe e registra missing; verify falha
d5="$work/e"; mk "$d5" apk
run prepare both "$d5" >/dev/null || bad "prepare falhou por formato ausente"
grep -q '^missing=aab$' "$d5/gh_out" && grep -q '^ready=true' "$d5/gh_out" || bad "both sem aab: missing/ready errados"
if run verify both "$d5" APKSIGNER="$work/ok" AAPT2="$work/ok" JARSIGNER="$work/ok" >/dev/null 2>&1; then bad "verify devia falhar sem AAB"; fi

# 7) nada gerado: prepare não falha e ready=false (nada a publicar)
d6="$work/f"; mk "$d6"
run prepare both "$d6" >/dev/null || bad "prepare falhou sem arquivos"
grep -q '^ready=false' "$d6/gh_out" || bad "sem arquivos: ready deveria ser false"

[ "$fail" -eq 0 ] && echo "ok   release-artifacts.sh"
exit $fail
