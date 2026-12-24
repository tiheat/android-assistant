"""O job github-release deve fazer checkout do commit do workflow, não do commit da tag.

Num dispatch de tag antiga o commit da tag não tem github-release.sh (exit 127 no v0.1.0). Sem dependências.
"""
import pathlib
import re
import sys

sys.dont_write_bytecode = True
text = (pathlib.Path(__file__).resolve().parents[2] / ".github" / "workflows" / "release.yml").read_text()
m = re.search(r"^  github-release:\n(.*?)(?=^  \S|\Z)", text, re.S | re.M)
if not m:
    sys.exit("release.yml: job github-release não encontrado")
job = m.group(1)
ref = re.search(r"actions/checkout@.*?\n\s+with:\n(?:\s+.*\n)*?\s+ref:\s*(.+)", job)
if not ref:
    sys.exit("github-release: checkout sem ref")
if "github.workflow_sha" not in ref.group(1) or "needs.plan.outputs.sha" in ref.group(1):
    sys.exit(f"github-release: o checkout deve usar github.workflow_sha, não o sha da tag (ref: {ref.group(1).strip()})")
if re.search(r"\$\{\{[^}]*secrets\.", job):
    sys.exit("github-release não pode usar secrets")
print("ok   github-release faz checkout do workflow_sha e não usa secrets")
