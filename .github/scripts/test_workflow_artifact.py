"""O artifact do release deve ser publicado mesmo se um passo posterior falhar; a Play só com conferência ok.

Sem dependências; lê o release.yml como texto.
"""
import pathlib
import re
import sys

sys.dont_write_bytecode = True
text = (pathlib.Path(__file__).resolve().parents[2] / ".github" / "workflows" / "release.yml").read_text()
m = re.search(r"^  release:\n(.*?)(?=^  \S|\Z)", text, re.S | re.M)
if not m:
    sys.exit("release.yml: job release não encontrado")
steps = {}
order = []
for blk in re.split(r"^      - name: ", m.group(1), flags=re.M)[1:]:
    name = blk.split("\n", 1)[0].strip()
    cond = re.search(r"^        if: (.*)$", blk, re.M)
    steps[name] = (blk, cond.group(1) if cond else "")
    order.append(name)


def need(cond, msg):
    if not cond:
        sys.exit(msg)


pub_blk, pub_if = steps["Publica o artefato"]
need("!cancelled()" in pub_if or "always()" in pub_if, f"Publica o artefato precisa de !cancelled()/always() (sem success() implícito): {pub_if}")
need("!inputs.dry_run" in pub_if, "dry_run não pode publicar artifact")
need("steps.prepare.outputs.ready" in pub_if, "publicar só quando o preparo achou arquivos")
need("steps.outputs." not in pub_blk, "o nome do artifact não pode depender da conferência (steps.outputs)")
need("steps.prepare.outputs.sha" in pub_blk, "o nome do artifact deve usar o sha do preparo")
prep_blk, prep_if = steps["Prepara o artefato"]
need("!cancelled()" in prep_if and "steps.build.outcome == 'success'" in prep_if, f"preparo só após build ok e sem cancelamento: {prep_if}")
need(order.index("Prepara o artefato") < order.index("Publica o artefato") < order.index("Confere artefatos e assinatura"),
     "ordem esperada: prepara, publica, confere")
ver_blk, ver_if = steps["Confere artefatos e assinatura"]
need("!cancelled()" in ver_if, "a conferência precisa rodar mesmo se o passo anterior falhar? (sem success() implícito)")
play_if = steps["Envia o AAB ao internal da Play"][1]
need(order.index("Confere artefatos e assinatura") < order.index("Envia o AAB ao internal da Play"), "a Play deve vir depois da conferência")
need("always()" not in play_if and "!cancelled()" not in play_if and "failure()" not in play_if,
     f"o envio à Play usa success() implícito (só com a conferência ok): {play_if}")
need("always()" in steps["Remove o keystore"][1], "o keystore deve ser removido sempre")
need("always()" in steps["Resumo"][1], "o resumo deve rodar sempre")
# Scripts do workflow vêm do commit do workflow; o build segue no commit da tag (v0.1.1: tag sem os scripts).
need(order.index("Checkout do commit aprovado") < order.index("Checkout dos scripts do workflow"), "scripts do workflow vêm depois do checkout da tag")
tag_blk = steps["Checkout do commit aprovado"][0]
need("needs.plan.outputs.sha" in tag_blk and "path:" not in tag_blk, "o checkout da tag (build) deve usar needs.plan.outputs.sha e a raiz do workspace")
tools_blk = steps["Checkout dos scripts do workflow"][0]
need(re.search(r"ref: \$\{\{ github\.workflow_sha \}\}", tools_blk), "scripts do workflow: ref deve ser github.workflow_sha")
need("path: workflow-tools" in tools_blk, "scripts do workflow em path separado (não sobrescreve a tag)")
for name, (blk, _) in steps.items():
    need(not re.search(r"(?<!workflow-tools/)\.github/scripts/(release-artifacts|release-cert-info|play-publish)", blk),
         f"{name}: scripts do release devem ser chamados de workflow-tools/, não do checkout da tag")
need("workflow-tools/.github/scripts/release-artifacts.sh prepare" in prep_blk and "workflow-tools/.github/scripts/release-artifacts.sh verify" in ver_blk,
     "prepare/verify devem usar workflow-tools/")
print("ok   artifact publicado mesmo com passo posterior falho; Play só após conferência ok")
