#!/usr/bin/env bash
# Artefatos do build de release (ADR 0019), em duas etapas separadas de propósito:
#   prepare  copia o APK/AAB que o Gradle gerou para o diretório do artifact e calcula o SHA256SUMS.
#            NUNCA falha por arquivo ausente ou inválido (só avisa e registra em `missing`): assim o
#            artifact é publicado mesmo que a conferência ou o envio à Play falhem depois.
#   verify   confere o que o build gerou (formatos pedidos, assinatura, versionName/versionCode,
#            mapping do R8) e falha o run se algo estiver errado.
# O mapping.txt do R8 nunca é copiado (repositório público): só o checksum vai ao resumo.
# Variáveis: IN_ARTIFACT (apk|aab|both), SRC_DIR (padrão app/build/outputs), OUT_DIR (padrão
# $SRC_DIR/release-artifact), GITHUB_OUTPUT, RUNNER_TEMP; verify: MINIFY, WANT_NAME, WANT_CODE,
# APKSIGNER, AAPT2, JARSIGNER (padrão: build-tools 37.0.0 do ANDROID_HOME e jarsigner do PATH).
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
src="${SRC_DIR:-app/build/outputs}"
out="${OUT_DIR:-$src/release-artifact}"
want="${IN_ARTIFACT:-both}"
tmp="${RUNNER_TEMP:-${TMPDIR:-/tmp}}"
apk="$src/apk/release/app-release.apk"
aab="$src/bundle/release/app-release.aab"
mapping="$src/mapping/release/mapping.txt"
gh_out() { if [ -n "${GITHUB_OUTPUT:-}" ]; then echo "$1" >> "$GITHUB_OUTPUT"; else echo "$1"; fi; }
sha256() { if command -v sha256sum >/dev/null 2>&1; then sha256sum "$@"; else shasum -a 256 "$@"; fi; }
wants_apk() { [ "$want" != "aab" ]; }
wants_aab() { [ "$want" != "apk" ]; }

prepare() {
  rm -rf "$out" && mkdir -p "$out"
  local missing=""
  if wants_apk; then
    if [ -f "$apk" ]; then cp "$apk" "$out/"; else missing="$missing apk"; fi
  fi
  if wants_aab; then
    if [ -f "$aab" ]; then cp "$aab" "$out/"; else missing="$missing aab"; fi
  fi
  missing="${missing# }"
  local ready=false
  if [ -f "$out/app-release.apk" ] || [ -f "$out/app-release.aab" ]; then
    ready=true
    (cd "$out" && sha256 ./app-release.* ) | sed 's|  \./|  |' > "$out/SHA256SUMS"
    cat "$out/SHA256SUMS"
    mkdir -p "$tmp" && cp "$out/SHA256SUMS" "$tmp/SHA256SUMS"
  fi
  if [ -n "$missing" ]; then
    echo "::warning title=Release::artefato(s) ausente(s) após o build: $missing (a conferência vai falhar)"
  fi
  gh_out "ready=$ready"
  gh_out "missing=$missing"
  gh_out "sha=$(git rev-parse --short HEAD 2>/dev/null || echo unknown)"
}

verify() {
  local apksigner="${APKSIGNER:-${ANDROID_HOME:-}/build-tools/37.0.0/apksigner}"
  local aapt2="${AAPT2:-${ANDROID_HOME:-}/build-tools/37.0.0/aapt2}"
  local jarsigner="${JARSIGNER:-jarsigner}"
  local want_name="${WANT_NAME:-}" want_code="${WANT_CODE:-}"
  if wants_apk; then
    [ -f "$apk" ] || { echo "::error title=Release::APK assinado não encontrado em $apk"; exit 1; }
    # apksigner falhar derruba o passo; o formato do --print-certs muda entre build-tools
    local sig badging
    sig=$("$apksigner" verify --print-certs "$apk")
    bash "$here/release-cert-info.sh" <<<"$sig"
    badging=$("$aapt2" dump badging "$apk" | grep '^package:')
    if [ -n "$want_code" ] && ! grep -q "versionCode='$want_code'" <<<"$badging"; then
      echo "::error title=Release::o APK não tem versionCode $want_code (esperado do version.properties/tag)"; exit 1
    fi
    if [ -n "$want_name" ] && ! grep -q "versionName='$want_name'" <<<"$badging"; then
      echo "::error title=Release::o APK não tem versionName $want_name (esperado do version.properties/tag)"; exit 1
    fi
  fi
  if wants_aab; then
    [ -f "$aab" ] || { echo "::error title=Release::AAB não encontrado em $aab"; exit 1; }
    "$jarsigner" -verify "$aab" >/dev/null || { echo "::error title=Release::AAB sem assinatura válida"; exit 1; }
  fi
  # O mapping fica fora do artifact (repositório público); só o checksum vai ao resumo.
  if [ "${MINIFY:-}" = "true" ]; then
    [ -f "$mapping" ] || { echo "::error title=Release::minify ligado, mas $mapping não foi gerado"; exit 1; }
    mkdir -p "$tmp"
    sha256 "$mapping" | sed 's|  .*|  mapping.txt (não publicado)|' > "$tmp/MAPPING_SHA256"
  fi
}

case "${1:-}" in
  prepare) prepare ;;
  verify) verify ;;
  *) echo "uso: release-artifacts.sh prepare|verify" >&2; exit 2 ;;
esac
