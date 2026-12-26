#!/usr/bin/env python3
"""Upload e promoção de AAB pela Google Play Developer API (ADR 0019). Só biblioteca padrão + openssl.

  play-publish.py upload  --aab ARQ --version-code N --version-name V [--track internal] [--status completed] [--dry-run]
  play-publish.py promote --version-code N --from-track internal --to-track alpha|production [--user-fraction F] [--replace-rollout] [--dry-run]
  play-publish.py check   [--version-code N]   # só credencial/acesso (e versionCode, se dado); sem AAB, nada é enviado

Ambiente:
  PLAY_SERVICE_ACCOUNT_JSON  JSON da service account (nunca é impresso; vai a um arquivo 0600 só para assinar o JWT)
  PLAY_PACKAGE               applicationId (padrão com.tiago.lume)

A promoção SUBSTITUI as releases da faixa de destino (a Play guarda uma lista por faixa): o script
imprime o que será substituído e recusa trocar uma release em andamento/pausada (inProgress, halted)
sem --replace-rollout.

--dry-run abre um edit, faz todas as conferências (credencial, versionCode contra a Play, release na
faixa de origem) e descarta o edit sem publicar nada. Sem credencial, sai com erro claro.
"""
from __future__ import annotations

import argparse
import base64
import json
import os
import re
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request

API = "https://androidpublisher.googleapis.com/androidpublisher/v3/applications"
UPLOAD = "https://androidpublisher.googleapis.com/upload/androidpublisher/v3/applications"
SCOPE = "https://www.googleapis.com/auth/androidpublisher"
if sys.version_info < (3, 10):
    sys.exit("play-publish.py exige Python 3.10+ (o runner ubuntu-latest e o mise atendem)")
TRACK_RE = re.compile(r"^[A-Za-z0-9_-]{1,64}$")


class PlayError(Exception):
    pass


def b64url(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()


def load_credentials() -> dict:
    raw = os.environ.get("PLAY_SERVICE_ACCOUNT_JSON", "")
    if not raw.strip():
        raise PlayError(
            "PLAY_SERVICE_ACCOUNT_JSON ausente: cadastre o JSON da service account no environment do workflow "
            "(veja docs/decisions/0019-build-de-release.md) ou rode sem publicar (dry_run / sem publish)."
        )
    try:
        cred = json.loads(raw)
        for key in ("client_email", "private_key"):
            if not isinstance(cred.get(key), str) or not cred[key]:
                raise ValueError(key)
    except (ValueError, AttributeError):
        raise PlayError("PLAY_SERVICE_ACCOUNT_JSON não é o JSON de uma service account (faltam client_email/private_key)") from None
    return cred


def sign_rs256(private_key_pem: str, message: bytes) -> bytes:
    fd, path = tempfile.mkstemp(prefix="play-key-")
    try:
        os.chmod(path, 0o600)
        with os.fdopen(fd, "w") as f:
            f.write(private_key_pem)
        res = subprocess.run(["openssl", "dgst", "-sha256", "-sign", path], input=message, capture_output=True, check=False)
    finally:
        os.unlink(path)
    if res.returncode != 0:
        raise PlayError("openssl não conseguiu assinar o JWT: a private_key da service account é inválida")
    return res.stdout


def http(method: str, url: str, token: str | None = None, body: bytes | None = None, content_type: str | None = None) -> dict:
    req = urllib.request.Request(url, data=body, method=method)
    if token:
        req.add_header("Authorization", f"Bearer {token}")
    if content_type:
        req.add_header("Content-Type", content_type)
    try:
        with urllib.request.urlopen(req, timeout=300) as resp:
            payload = resp.read()
    except urllib.error.HTTPError as e:
        detail = ""
        try:
            detail = json.loads(e.read()).get("error", {}).get("message", "")
        except (ValueError, AttributeError):
            pass
        raise PlayError(f"{method} {urllib.parse.urlsplit(url).path} -> HTTP {e.code}: {detail[:300]}") from None
    except urllib.error.URLError as e:
        raise PlayError(f"{method} {urllib.parse.urlsplit(url).path} falhou: {e.reason}") from None
    return json.loads(payload) if payload else {}


def access_token(cred: dict) -> str:
    now = int(time.time())
    token_uri = cred.get("token_uri") or "https://oauth2.googleapis.com/token"
    header = b64url(json.dumps({"alg": "RS256", "typ": "JWT"}).encode())
    claims = b64url(json.dumps({"iss": cred["client_email"], "scope": SCOPE, "aud": token_uri, "iat": now, "exp": now + 3000}).encode())
    signing_input = f"{header}.{claims}".encode()
    jwt = f"{header}.{claims}.{b64url(sign_rs256(cred['private_key'], signing_input))}"
    form = urllib.parse.urlencode({"grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer", "assertion": jwt}).encode()
    resp = http("POST", token_uri, body=form, content_type="application/x-www-form-urlencoded")
    if "access_token" not in resp:
        raise PlayError("a resposta do OAuth não trouxe access_token")
    return resp["access_token"]


class Edit:
    """Um edit da Play; delete() descarta sem publicar, commit() publica."""

    def __init__(self, package: str, token: str):
        self.package, self.token = package, token
        self.base = f"{API}/{package}/edits"
        self.id = http("POST", self.base, token, b"{}", "application/json")["id"]

    def get(self, path: str) -> dict:
        return http("GET", f"{self.base}/{self.id}/{path}", self.token)

    def put_track(self, track: str, release: dict) -> None:
        body = json.dumps({"track": track, "releases": [release]}).encode()
        http("PUT", f"{self.base}/{self.id}/tracks/{track}", self.token, body, "application/json")

    def upload_bundle(self, aab: str) -> int:
        with open(aab, "rb") as f:
            data = f.read()
        url = f"{UPLOAD}/{self.package}/edits/{self.id}/bundles?uploadType=media"
        return int(http("POST", url, self.token, data, "application/octet-stream")["versionCode"])

    def commit(self) -> None:
        http("POST", f"{self.base}/{self.id}:commit", self.token, b"", None)

    def delete(self) -> None:
        try:
            http("DELETE", f"{self.base}/{self.id}", self.token)
        except PlayError:
            pass  # o edit expira sozinho; não mascara o resultado real


def known_codes(edit: Edit) -> set[int]:
    codes: set[int] = set()
    for track in edit.get("tracks").get("tracks", []):
        for rel in track.get("releases", []):
            codes.update(int(c) for c in rel.get("versionCodes", []))
    for bundle in edit.get("bundles").get("bundles", []):
        codes.add(int(bundle["versionCode"]))
    return codes


def release_in_track(edit: Edit, track: str, code: int) -> dict:
    for tr in edit.get("tracks").get("tracks", []):
        if tr.get("track") == track:
            for rel in tr.get("releases", []):
                if str(code) in [str(c) for c in rel.get("versionCodes", [])]:
                    return rel
    raise PlayError(f"versionCode {code} não está em nenhuma release da faixa '{track}': envie primeiro a ela")


def cmd_upload(args, edit_factory) -> None:
    if not TRACK_RE.match(args.track):
        raise PlayError(f"faixa inválida: {args.track}")
    edit = edit_factory()
    try:
        codes = known_codes(edit)
        top = max(codes, default=0)
        if args.version_code <= top:
            raise PlayError(f"versionCode {args.version_code} não é maior que o maior já conhecido pela Play ({top})")
        print(f"versionCode {args.version_code} > {top} (maior na Play): ok")
        if args.dry_run:
            print("dry-run: nada enviado; edit descartado")
            return
        uploaded = edit.upload_bundle(args.aab)
        if uploaded != args.version_code:
            raise PlayError(f"o AAB enviado tem versionCode {uploaded}, esperado {args.version_code}")
        edit.put_track(args.track, {"name": args.version_name, "versionCodes": [str(uploaded)], "status": args.status})
        edit.commit()
        edit = None  # publicado: não descartar
        print(f"enviado {args.version_name} ({uploaded}) à faixa {args.track} (status {args.status})")
    finally:
        if edit is not None:
            edit.delete()


def cmd_check(args, edit_factory) -> None:
    """Valida credencial e acesso ao app (abre e descarta um edit); não envia nada, não precisa de AAB."""
    edit = edit_factory()
    try:
        top = max(known_codes(edit), default=0)
        print(f"credencial e acesso ao app ok (maior versionCode na Play: {top or 'nenhum'})")
        if args.version_code is not None:
            if args.version_code <= top:
                raise PlayError(f"versionCode {args.version_code} não é maior que o maior já conhecido pela Play ({top})")
            print(f"versionCode {args.version_code} > {top}: ok")
    finally:
        edit.delete()


def cmd_promote(args, edit_factory) -> None:
    for t in (args.from_track, args.to_track):
        if not TRACK_RE.match(t):
            raise PlayError(f"faixa inválida: {t}")
    if args.from_track == args.to_track:
        raise PlayError("faixa de origem e destino iguais")
    fraction = args.user_fraction
    if args.to_track == "production" and fraction is None:
        raise PlayError("promoção para production exige --user-fraction (0 < f <= 1; 1 = 100%)")
    if fraction is not None and not 0 < fraction <= 1:
        raise PlayError("--user-fraction precisa estar em (0, 1]")
    edit = edit_factory()
    try:
        source = release_in_track(edit, args.from_track, args.version_code)
        existing = next((t.get("releases", []) for t in edit.get("tracks").get("tracks", []) if t.get("track") == args.to_track), [])
        for rel in existing:
            print(f"::warning title=Play::a promoção substitui a release '{rel.get('name', '?')}' de {args.to_track} "
                  f"(status {rel.get('status')}, versionCodes {rel.get('versionCodes')})")
        live = [r for r in existing if r.get("status") in ("inProgress", "halted")]
        if live and not args.replace_rollout:
            raise PlayError(f"{args.to_track} tem uma release {live[0].get('status')} que seria substituída: conclua/encerre o rollout no Console ou use replace_rollout")
        print(f"release '{source.get('name', '?')}' ({args.version_code}) encontrada em {args.from_track}")
        if args.dry_run:
            print("dry-run: nada promovido; edit descartado")
            return
        release = {"name": source.get("name"), "versionCodes": [str(args.version_code)]}
        if source.get("releaseNotes"):
            release["releaseNotes"] = source["releaseNotes"]
        if fraction is not None and fraction < 1:
            release.update(status="inProgress", userFraction=fraction)
        else:
            release["status"] = "completed"
        edit.put_track(args.to_track, release)
        edit.commit()
        edit = None
        print(f"promovido {args.version_code} de {args.from_track} para {args.to_track} ({release['status']})")
    finally:
        if edit is not None:
            edit.delete()


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    up = sub.add_parser("upload")
    up.add_argument("--aab", required=True)
    up.add_argument("--version-code", type=int, required=True)
    up.add_argument("--version-name", required=True)
    up.add_argument("--track", default="internal")
    up.add_argument("--status", default="completed", choices=["completed", "draft"])
    up.add_argument("--dry-run", action="store_true")
    pr = sub.add_parser("promote")
    pr.add_argument("--version-code", type=int, required=True)
    pr.add_argument("--from-track", default="internal")
    pr.add_argument("--to-track", required=True)
    pr.add_argument("--user-fraction", type=float)
    pr.add_argument("--replace-rollout", action="store_true")
    pr.add_argument("--dry-run", action="store_true")
    ck = sub.add_parser("check")
    ck.add_argument("--version-code", type=int)
    args = ap.parse_args(argv)
    try:
        if args.cmd == "upload" and not os.path.isfile(args.aab):
            raise PlayError(f"AAB não encontrado: {args.aab}")
        package = os.environ.get("PLAY_PACKAGE", "com.tiago.lume")
        token = access_token(load_credentials())
        factory = lambda: Edit(package, token)  # noqa: E731
        {"upload": cmd_upload, "promote": cmd_promote, "check": cmd_check}[args.cmd](args, factory)
    except PlayError as e:
        print(f"::error title=Play::{e}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
