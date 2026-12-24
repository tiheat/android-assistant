#!/usr/bin/env bash
# Build de release (ADR 0019). Usado pelo workflow release.yml e localmente via mise:
#   mise run release-inspect   # imprime minify=… e sentry_plugin=… (sem compilar)
#   mise run release           # compila; variáveis abaixo
#
# RELEASE_ARTIFACT       apk | aab | both (padrão apk)
# RELEASE_VERSION_CODE   opcional, inteiro (-PversionCode)
# RELEASE_VERSION_NAME   opcional (-PversionName)
# RELEASE_DEBUG_SIGNING  true assina com a chave de debug quando não há ANDROID_KEYSTORE_PATH
# ANDROID_KEYSTORE_PATH, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD  assinatura de produção (opcional)
# SENTRY_DSN, SENTRY_AUTH_TOKEN  lidos pelo Gradle (opcionais localmente; no pipeline o release.yml os exige)
# RELEASE_REQUIRE_SENTRY true falha o build sem SENTRY_DSN (o release.yml sempre liga; local/smoke não)
#
# Nunca imprime valores de segredos.
set -euo pipefail

mode="${1:-build}"

case "$mode" in
  inspect)
    # Só configura o projeto: o task de R8 existe apenas com isMinifyEnabled = true no release, e o
    # de upload do mapping só com o plugin do Sentry aplicado (e minify ligado).
    tasks_out=$(./gradlew -q :app:tasks --all)
    if grep -q '^minifyReleaseWithR8' <<<"$tasks_out"; then echo "minify=true"; else echo "minify=false"; fi
    if grep -Eq '^(uploadSentryProguardMappings|generateSentryProguardUuid)Release' <<<"$tasks_out"; then echo "sentry_plugin=true"; else echo "sentry_plugin=false"; fi
    ;;
  build)
    if [ "${RELEASE_REQUIRE_SENTRY:-false}" = "true" ] && [ -z "${SENTRY_DSN:-}" ]; then
      echo "Sentry é obrigatório neste build (RELEASE_REQUIRE_SENTRY=true), mas SENTRY_DSN está vazio (ADR 0018)" >&2
      exit 2
    fi
    artifact="${RELEASE_ARTIFACT:-apk}"
    case "$artifact" in
      apk) tasks=(assembleRelease) ;;
      aab) tasks=(bundleRelease) ;;
      both) tasks=(assembleRelease bundleRelease) ;;
      *) echo "RELEASE_ARTIFACT inválido: '$artifact' (use apk, aab ou both)" >&2; exit 2 ;;
    esac
    props=()
    if [ -n "${RELEASE_VERSION_CODE:-}" ]; then props+=("-PversionCode=$RELEASE_VERSION_CODE"); fi
    if [ -n "${RELEASE_VERSION_NAME:-}" ]; then props+=("-PversionName=$RELEASE_VERSION_NAME"); fi
    if [ "${RELEASE_DEBUG_SIGNING:-false}" = "true" ]; then props+=("-PreleaseDebugSigning=true"); fi
    ./gradlew "${tasks[@]}" ${props[@]+"${props[@]}"}
    ;;
  *)
    echo "uso: $0 [inspect|build]" >&2
    exit 2
    ;;
esac
