"""Garante que o release.yml exige Sentry em todo run (mise run release-version-test; ADR 0018).

Sem opt-out: não pode existir input require_sentry, o SENTRY_DSN é conferido antes do checkout/build,
o SENTRY_AUTH_TOKEN falha (não só avisa) com minify, e o build recebe RELEASE_REQUIRE_SENTRY=true.
"""
import pathlib
import sys

sys.dont_write_bytecode = True
text = (pathlib.Path(__file__).resolve().parents[2] / ".github" / "workflows" / "release.yml").read_text()
errors = []
if "require_sentry" in text or "REQUIRE_SENTRY: ${{" in text:
    errors.append("release.yml: não pode haver opt-out de Sentry (require_sentry)")
dsn_check = text.find('"$HAS_SENTRY_DSN" != "true"')
if dsn_check < 0:
    errors.append("release.yml: falta a checagem de SENTRY_DSN")
elif dsn_check > text.find("Checkout do commit aprovado"):
    errors.append("release.yml: SENTRY_DSN precisa ser conferido antes do checkout/build")
if 'RELEASE_REQUIRE_SENTRY: "true"' not in text:
    errors.append("release.yml: o build precisa de RELEASE_REQUIRE_SENTRY=\"true\"")
if "::warning title=Sentry" in text:
    errors.append("release.yml: ausência de plugin/token do Sentry com minify não pode ser só aviso")
if text.count('echo "::error title=Sentry::$msg"; exit 1') < 2:
    errors.append("release.yml: minify sem plugin/SENTRY_AUTH_TOKEN precisa falhar")
if errors:
    print("\n".join(errors), file=sys.stderr)
    sys.exit(1)
print("ok   release.yml exige Sentry em todo run")
