#!/usr/bin/env bash
# Regressão: release-cert-info.sh aceita o formato antigo e o novo do apksigner (build-tools 37).
set -euo pipefail
s="$(cd "$(dirname "$0")" && pwd)/release-cert-info.sh"
fail=0
check() { # nome esperado-contém entrada
  local out; out=$(printf '%s\n' "$3" | bash "$s")
  grep -qF -- "$2" <<<"$out" || { echo "FALHOU: $1 (saída: $out)" >&2; fail=1; }
}
old=$'Signer #1 certificate DN: CN=Upload\nSigner #1 certificate SHA-256 digest: ab12\nSigner #1 certificate SHA-1 digest: cd'
new=$'V2 Signer: certificate DN: CN=Upload\nV2 Signer: certificate SHA-256 digest: ab12\nV3 Signer: certificate DN: CN=Upload'
check "formato antigo (DN)" "Signer #1 certificate DN: CN=Upload" "$old"
check "formato antigo (SHA-256)" "Signer #1 certificate SHA-256 digest: ab12" "$old"
check "formato novo (DN)" "V2 Signer: certificate DN: CN=Upload" "$new"
check "formato novo (SHA-256)" "V2 Signer: certificate SHA-256 digest: ab12" "$new"
# sem nada: não falha, só avisa
out=$(printf 'nada\n' | bash "$s") || { echo "FALHOU: sem match derrubou" >&2; fail=1; }
grep -q '::warning' <<<"$out" || { echo "FALHOU: sem aviso" >&2; fail=1; }
exit $fail
