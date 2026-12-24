#!/usr/bin/env bash
# Cria ou atualiza a GitHub Release de uma tag vX.Y.Z (ADR 0019). SEM assets: nunca anexa APK, AAB,
# mapping nem checksums (o binário fica só no artifact do Actions, 14 dias). Idempotente.
#
#   github-release.sh <vX.Y.Z> <versionName> <versionCode> <sha>
# Ambiente: GH_TOKEN (github.token, contents: write), GITHUB_REPOSITORY, GITHUB_SERVER_URL e
# GITHUB_RUN_ID (opcional, para o link do run). Não lê nem imprime segredos.
set -euo pipefail

die() { echo "::error title=GitHub Release::$1" >&2; exit 1; }
[ $# -eq 4 ] || die "uso: $0 <vX.Y.Z> <versionName> <versionCode> <sha>"
tag="$1" name="$2" code="$3" sha="$4"
[[ "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]] || die "tag '$tag' não é vX.Y.Z"
[ "$tag" = "v$name" ] || die "a tag $tag não bate com o versionName $name"
[[ "$code" =~ ^[0-9]+$ ]] || die "versionCode inválido: $code"
repo="${GITHUB_REPOSITORY:?GITHUB_REPOSITORY ausente}"
title="$tag"

if gh release view "$tag" --repo "$repo" >/dev/null 2>&1; then
  # Re-run: mantém as notas (inclusive o changelog gerado) e só garante o título. Não mexe em assets.
  gh release edit "$tag" --repo "$repo" --title "$title" >/dev/null
  echo "GitHub Release $tag já existia: título conferido, notas e assets intactos"
else
  run_link=""
  if [ -n "${GITHUB_RUN_ID:-}" ]; then run_link=$'\n'"Build assinado: ${GITHUB_SERVER_URL:-https://github.com}/$repo/actions/runs/$GITHUB_RUN_ID (artifact por 14 dias; esta release não tem arquivos anexados)."; fi
  notes="Lume $name (versionCode $code), commit \`${sha:0:12}\`.${run_link}"
  gh release create "$tag" --repo "$repo" --verify-tag --title "$title" --notes "$notes" --generate-notes >/dev/null
  echo "GitHub Release $tag criada (sem assets)"
fi
