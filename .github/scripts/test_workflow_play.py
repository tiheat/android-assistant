"""Regras do envio à Play no release.yml (ADR 0019): tag SEMPRE envia ao internal; ad-hoc nunca; dry_run só valida.

Executa o trecho de decisão do job `plan` (passo "Fixa o commit...") num repositório git descartável e
inspeciona o workflow. Sem dependências além de python3, git e bash (mise run release-version-test).
"""
import os
import pathlib
import re
import subprocess
import sys
import tempfile

sys.dont_write_bytecode = True
root = pathlib.Path(__file__).resolve().parents[2]
text = (root / ".github" / "workflows" / "release.yml").read_text()
errors: list[str] = []


def need(cond: bool, msg: str) -> None:
    if not cond:
        errors.append(msg)


# --- estrutura do workflow -------------------------------------------------------------------------
need(not re.search(r"^      play_upload:\n        description", text, re.M),
     "workflow_dispatch não pode ter input play_upload (tag sempre envia; não há como pular)")
need("inputs.play_upload" not in text, "nada deve ler inputs.play_upload")
need(re.search(r"Valida a credencial da Play antes do build\n\s+if: needs\.plan\.outputs\.play_upload == 'yes'", text),
     "falta o passo de credencial da Play antes do build, condicionado ao play_upload=yes do plan")
need(text.index("Valida a credencial da Play antes do build") < text.index("Build de release (mise run release)"),
     "a credencial da Play deve ser validada antes do build")
need("check --version-code" in text, "o passo pré-build deve chamar play-publish.py check")
need(re.search(r'if \[ "\$IN_PLAY_UPLOAD" = "yes" \]; then\s+if \[ "\$HAS_PLAY" != "true" \]; then\s+fail ', text),
     "tag sem PLAY_SERVICE_ACCOUNT_JSON precisa falhar (fail), não só avisar")
need("::warning title=Play" not in text, "não pode haver warning silencioso de 'não enviado à Play'")
need("if: steps.signing.outputs.play == 'yes'" in text, "o envio ao internal depende de play=yes")
need("if: inputs.dry_run && needs.plan.outputs.play_upload == 'yes'" in text, "dry_run em tag valida a Play sem enviar")

# --- decisão do plan, executada de verdade ---------------------------------------------------------
m = re.search(r"- name: Fixa o commit, confere a tag e resume o pedido\n.*?\n        run: \|\n(.*?)(?=\n  release:)", text, re.S)
need(m is not None, "passo de resolve do plan não encontrado")
if m:
    script = "\n".join(l[10:] if l.startswith("          ") else l for l in m.group(1).splitlines())
    script = script.split("          {\n            echo \"### Pedido")[0].split('\n{\n  echo "### Pedido')[0]
    script = re.split(r"\n\{\n\s+echo \"### Pedido", script)[0]


def run_plan(event: str, ref_input: str, artifact="both", signing="auto", dry="false", on_main=True, tag_cmd="v0.1.2"):
    with tempfile.TemporaryDirectory() as d:
        sh = lambda *a: subprocess.run(a, cwd=d, check=True, capture_output=True, text=True)
        sh("git", "init", "-q", "-b", "main")
        sh("git", "config", "user.email", "t@example.invalid")
        sh("git", "config", "user.name", "t")
        sh("mkdir", "-p", ".github/scripts")
        # stub: a validação de versão/tag é coberta por test-release-version.sh
        stub = pathlib.Path(d, ".github/scripts/release-version.sh")
        stub.write_text('#!/usr/bin/env bash\ncase "$1" in check-tag) echo version_name=0.1.2; echo version_code=102;;'
                        ' name) echo 0.1.2;; code) echo 102;; esac\n')
        sh("git", "add", "-A")
        sh("git", "commit", "-qm", "init")
        sh("git", "update-ref", "refs/remotes/origin/main", "HEAD")
        if not on_main:
            sh("git", "checkout", "-qb", "feature")
            pathlib.Path(d, "x").write_text("x")
            sh("git", "add", "-A")
            sh("git", "commit", "-qm", "x")
        sha = sh("git", "rev-parse", "HEAD").stdout.strip()
        sh("git", "tag", tag_cmd)
        out = pathlib.Path(d, "out")
        env = dict(os.environ, EVENT=event, GH_REF_NAME=tag_cmd if event == "push" else "main", IN_REF=ref_input,
                   IN_ARTIFACT=artifact, IN_VERSION_NAME="", IN_VERSION_CODE="", IN_SIGNING=signing,
                   IN_DRY_RUN=dry, GITHUB_SHA=sha, GITHUB_OUTPUT=str(out), GITHUB_STEP_SUMMARY=str(pathlib.Path(d, "sum")),
                   GITHUB_ACTOR="t", RUNNER_TEMP=d)
        res = subprocess.run(["bash", "-c", script], cwd=d, env=env, capture_output=True, text=True)
        outputs = dict(l.split("=", 1) for l in out.read_text().splitlines()) if out.exists() else {}
        return res.returncode, outputs, res.stdout + res.stderr


if m:
    rc, o, log = run_plan("push", "")
    need(rc == 0 and o.get("play_upload") == "yes" and o.get("mode") == "tag", f"push de tag deve ter play_upload=yes: {rc} {o} {log}")
    rc, o, log = run_plan("workflow_dispatch", "v0.1.2")
    need(rc == 0 and o.get("play_upload") == "yes", f"dispatch com ref=tag deve ter play_upload=yes: {rc} {o} {log}")
    rc, o, log = run_plan("workflow_dispatch", "v0.1.2", dry="true")
    need(rc == 0 and o.get("play_upload") == "yes", f"dry_run em tag mantém play_upload=yes (valida a Play): {rc} {o} {log}")
    rc, o, log = run_plan("workflow_dispatch", "v0.1.2", artifact="apk")
    need(rc != 0 and "internal da Play" in log, f"tag com artifact=apk deve falhar com mensagem clara: {rc} {log}")
    rc, o, log = run_plan("workflow_dispatch", "v0.1.2", signing="debug")
    need(rc != 0 and "chave de debug" in log, f"tag com signing=debug deve falhar: {rc} {log}")
    rc, o, log = run_plan("workflow_dispatch", "")
    need(rc == 0 and o.get("mode") == "adhoc" and o.get("play_upload") == "no", f"ad-hoc nunca envia à Play: {rc} {o} {log}")
    rc, o, log = run_plan("workflow_dispatch", "", artifact="aab", dry="true")
    need(rc == 0 and o.get("play_upload") == "no", f"ad-hoc dry_run nunca envia à Play: {rc} {o} {log}")

if errors:
    print("\n".join(errors), file=sys.stderr)
    sys.exit(1)
print("ok   release.yml: tag sempre envia ao internal; ad-hoc nunca; dry_run só valida; sem secret falha")
