"""Garante que as options de inputs choice dos workflows são strings (mise run release-version-test).

Em YAML 1.1 (o que o GitHub usa) yes/no/on/off/y/n sem aspas viram booleanos: `options: [auto, yes, no]`
foi registrado como auto/true/false, o dispatch com `no` deu 422 e `false` passou como "diferente de no".
Sem dependências: lê as linhas `options:` (lista em fluxo ou em bloco) e exige aspas nesses valores.
"""
import pathlib
import re
import sys

sys.dont_write_bytecode = True
RISKY = {"y", "n", "yes", "no", "on", "off", "true", "false", "null", "~"}
root = pathlib.Path(__file__).resolve().parents[2] / ".github" / "workflows"
errors: list[str] = []
seen_play_upload = False

for wf in sorted(root.glob("*.yml")):
    lines = wf.read_text().splitlines()
    for i, line in enumerate(lines):
        m = re.match(r"^(\s*)options:\s*(.*)$", line)
        if not m:
            continue
        indent, rest = len(m.group(1)), m.group(2).strip()
        items: list[str] = []
        if rest.startswith("["):
            items = [x.strip() for x in rest.strip("[]").split(",") if x.strip()]
        elif not rest:
            for nxt in lines[i + 1:]:
                lm = re.match(r"^(\s*)-\s+(.*)$", nxt)
                if not lm or len(lm.group(1)) < indent:
                    break
                items.append(lm.group(2).strip())
        for it in items:
            if it.lower() in RISKY:
                errors.append(f"{wf.name}:{i + 1}: option '{it}' sem aspas vira booleano/null em YAML 1.1; use \"{it}\"")
        if any('"yes"' in it or "'yes'" in it for it in items):
            seen_play_upload = True
            wanted = {'"yes"', '"no"'}
            if not wanted <= {it.replace("'", '"') for it in items}:
                errors.append(f"{wf.name}:{i + 1}: choice com yes/no precisa de \"yes\" e \"no\" entre aspas")

if not seen_play_upload:
    errors.append("release.yml: choice play_upload com \"yes\"/\"no\" entre aspas não encontrado")
if errors:
    print("\n".join(errors), file=sys.stderr)
    sys.exit(1)
print("ok   options de choice dos workflows são strings")
