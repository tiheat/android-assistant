#!/usr/bin/env bash
# Testes do cálculo de versão/tag (ADR 0019): mise run release-version-test
set -uo pipefail
cd "$(dirname "$0")/../.." || exit 1
script=.github/scripts/release-version.sh
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

expect_ok() { # descrição, saída esperada, comando...
  local desc="$1" want="$2"; shift 2
  local got
  if got=$("$@" 2>&1) && [ "$got" = "$want" ]; then echo "ok   $desc"; else echo "FAIL $desc: esperado '$want', obtido '$got'"; echo x >> "$tmp/fails"; fi
}
expect_fail() { # descrição, comando...
  local desc="$1"; shift
  if "$@" >/dev/null 2>&1; then echo "FAIL $desc: deveria falhar"; echo x >> "$tmp/fails"; else echo "ok   $desc"; fi
}

expect_ok "0.1.0 -> 100" 100 bash "$script" code 0.1.0
expect_ok "1.2.3 -> 10203" 10203 bash "$script" code 1.2.3
expect_ok "210.99.99 -> 2109999" 2109999 bash "$script" code 210.99.99
expect_fail "minor 100" bash "$script" code 1.100.0
expect_fail "patch 100" bash "$script" code 1.0.100
expect_fail "major 211" bash "$script" code 211.0.0
expect_fail "não é X.Y.Z" bash "$script" code 1.2
expect_fail "sufixo" bash "$script" code 1.2.3-rc1

props="$tmp/version.properties"
printf '# c\nversionName=0.2.0\n' > "$props"
expect_ok "name lê o arquivo" 0.2.0 env VERSION_FILE="$props" bash "$script" name
printf 'versionName=0.2\n' > "$props"
expect_fail "name inválido" env VERSION_FILE="$props" bash "$script" name
expect_fail "arquivo ausente" env VERSION_FILE="$tmp/nao-existe" bash "$script" name

# check-tag num repositório descartável
repo="$tmp/repo"
git init -q "$repo"
(
  cd "$repo" || exit 1
  git -c user.name=t -c user.email=t@t commit -q --allow-empty -m init
  printf 'versionName=0.2.0\n' > version.properties
  export VERSION_FILE="$repo/version.properties"
  s="$OLDPWD/$script"
  expect_ok "tag certa" $'version_name=0.2.0\nversion_code=200' bash "$s" check-tag v0.2.0
  expect_fail "tag diferente do arquivo" bash "$s" check-tag v0.2.1
  expect_fail "tag sem v" bash "$s" check-tag 0.2.0
  expect_fail "tag com sufixo" bash "$s" check-tag v0.2.0-rc1
  git tag v0.1.0
  expect_ok "tag maior que a existente" $'version_name=0.2.0\nversion_code=200' bash "$s" check-tag v0.2.0
  git tag v0.3.0
  expect_fail "tag menor que uma existente" bash "$s" check-tag v0.2.0
  expect_ok "tag-version ignora a monotonia" $'version_name=0.2.0\nversion_code=200' bash "$s" tag-version v0.2.0
  git tag -d v0.3.0 >/dev/null
  git tag v0.2.0
  expect_ok "re-run da mesma tag" $'version_name=0.2.0\nversion_code=200' bash "$s" check-tag v0.2.0
)
[ ! -s "$tmp/fails" ] || { echo "$(wc -l < "$tmp/fails" | tr -d ' ') teste(s) falharam" >&2; exit 1; }
