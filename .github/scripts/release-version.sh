#!/usr/bin/env bash
# Versionamento de release (ADR 0019). Fonte de verdade: version.properties (versionName X.Y.Z).
#   versionCode = major*10000 + minor*100 + patch   (0.1.0 -> 100; major<=210, minor<=99, patch<=99)
#
#   release-version.sh name                 imprime o versionName de version.properties
#   release-version.sh code <X.Y.Z>         imprime o versionCode derivado
#   release-version.sh tag-version <vX.Y.Z> confere a tag contra version.properties; imprime
#                                           version_name=… e version_code=… (usado na promoção)
#   release-version.sh check-tag <vX.Y.Z>   o mesmo, mais a monotonia contra as outras tags vX.Y.Z
# VERSION_FILE muda o arquivo lido (testes). Não lê nem imprime segredos.
set -euo pipefail

file="${VERSION_FILE:-version.properties}"
semver='^([0-9]+)\.([0-9]+)\.([0-9]+)$'

die() { echo "$1" >&2; exit 1; }

version_name() {
  [ -f "$file" ] || die "$file não existe"
  local v
  v=$(sed -n 's/^versionName=//p' "$file" | head -n1 | tr -d '[:space:]')
  [ -n "$v" ] || die "$file sem versionName"
  [[ "$v" =~ $semver ]] || die "versionName '$v' não é X.Y.Z"
  echo "$v"
}

version_code() {
  [[ "$1" =~ $semver ]] || die "versão '$1' não é X.Y.Z"
  local major=$((10#${BASH_REMATCH[1]})) minor=$((10#${BASH_REMATCH[2]})) patch=$((10#${BASH_REMATCH[3]}))
  { [ "$major" -le 210 ] && [ "$minor" -le 99 ] && [ "$patch" -le 99 ]; } \
    || die "versão '$1' fora do limite do versionCode derivado (major<=210, minor<=99, patch<=99)"
  echo $((major * 10000 + minor * 100 + patch))
}

case "${1:-}" in
  name) version_name ;;
  code) [ $# -eq 2 ] || die "uso: $0 code <X.Y.Z>"; version_code "$2" ;;
  tag-version|check-tag)
    [ $# -eq 2 ] || die "uso: $0 $1 <vX.Y.Z>"
    tag="$2"
    [[ "$tag" =~ ^v([0-9]+\.[0-9]+\.[0-9]+)$ ]] || die "tag '$tag' não é vX.Y.Z"
    from_tag="${BASH_REMATCH[1]}"
    declared=$(version_name)
    [ "$from_tag" = "$declared" ] || die "a tag $tag não bate com version.properties (versionName=$declared): atualize o arquivo na main antes de taguear"
    code=$(version_code "$declared")
    if [ "$1" = "check-tag" ]; then
      # Monotonia local: nenhuma outra tag vX.Y.Z pode ter versionCode >= ao desta (a Play exige
      # versionCode crescente). Com credencial da Play, o upload confere de novo contra a própria Play.
      while IFS= read -r other; do
        [ "$other" = "$tag" ] && continue
        [[ "$other" =~ ^v([0-9]+\.[0-9]+\.[0-9]+)$ ]] || continue
        other_code=$(version_code "${BASH_REMATCH[1]}" 2>/dev/null) || continue
        [ "$other_code" -lt "$code" ] || die "a tag $tag (versionCode $code) não é maior que a existente $other (versionCode $other_code)"
      done < <(git tag --list 'v*')
    fi
    echo "version_name=$declared"
    echo "version_code=$code"
    ;;
  *) die "uso: $0 name | code <X.Y.Z> | tag-version <vX.Y.Z> | check-tag <vX.Y.Z>" ;;
esac
