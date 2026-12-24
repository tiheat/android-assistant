#!/usr/bin/env bash
# Filtra a saída de `apksigner verify --print-certs` (stdin) para as linhas do certificado
# (DN e SHA-256), em qualquer formato das build-tools:
#   antigo: "Signer #1 certificate DN: ..." / "Signer #1 certificate SHA-256 digest: ..."
#   novo:   "V2 Signer: certificate DN: ..." / "V2 Signer: certificate SHA-256 digest: ..."
# Nunca falha por falta de match (só avisa): quem decide se o APK é válido é o exit do apksigner.
set -euo pipefail
lines=$(grep -E 'certificate (DN|SHA-256)' || true)
if [ -z "$lines" ]; then
  echo "::warning title=Release::apksigner não imprimiu DN/SHA-256 do certificado (formato desconhecido)"
else
  printf '%s\n' "$lines"
fi
