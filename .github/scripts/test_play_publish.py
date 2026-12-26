"""Testes do play-publish.py sem rede (mise run release-version-test)."""
import sys

sys.dont_write_bytecode = True
import importlib.util
import os
import pathlib
import subprocess
import tempfile
import unittest
from unittest import mock

spec = importlib.util.spec_from_file_location("pp", pathlib.Path(__file__).with_name("play-publish.py"))
pp = importlib.util.module_from_spec(spec)
spec.loader.exec_module(pp)


class FakeEdit:
    def __init__(self, tracks=None, bundles=None, upload_code=None):
        self._data = {"tracks": {"tracks": tracks or []}, "bundles": {"bundles": bundles or []}}
        self.upload_code, self.puts, self.committed, self.deleted = upload_code, [], False, False

    def get(self, path):
        return self._data[path]

    def upload_bundle(self, aab):
        return self.upload_code

    def put_track(self, track, release):
        self.puts.append((track, release))

    def commit(self):
        self.committed = True

    def delete(self):
        self.deleted = True


def ns(**kw):
    import argparse
    return argparse.Namespace(**kw)


class PlayPublishTest(unittest.TestCase):
    def test_sem_credencial_falha_claro(self):
        with mock.patch.dict(os.environ, {"PLAY_SERVICE_ACCOUNT_JSON": ""}):
            with self.assertRaisesRegex(pp.PlayError, "PLAY_SERVICE_ACCOUNT_JSON ausente"):
                pp.load_credentials()

    def test_credencial_invalida_nao_vaza_conteudo(self):
        with mock.patch.dict(os.environ, {"PLAY_SERVICE_ACCOUNT_JSON": '{"segredo": "xyz"}'}):
            with self.assertRaises(pp.PlayError) as cm:
                pp.load_credentials()
            self.assertNotIn("xyz", str(cm.exception))

    def test_jwt_rs256_verifica_com_a_chave_publica(self):
        with tempfile.TemporaryDirectory() as d:
            key = os.path.join(d, "k.pem")
            pub = os.path.join(d, "p.pem")
            subprocess.run(["openssl", "genrsa", "-out", key, "2048"], check=True, capture_output=True)
            subprocess.run(["openssl", "rsa", "-in", key, "-pubout", "-out", pub], check=True, capture_output=True)
            sig = pp.sign_rs256(open(key).read(), b"msg")
            sigf, msgf = os.path.join(d, "s"), os.path.join(d, "m")
            open(sigf, "wb").write(sig)
            open(msgf, "wb").write(b"msg")
            r = subprocess.run(["openssl", "dgst", "-sha256", "-verify", pub, "-signature", sigf, msgf], capture_output=True)
            self.assertEqual(r.returncode, 0)

    def test_upload_exige_versioncode_maior(self):
        edit = FakeEdit(tracks=[{"track": "internal", "releases": [{"versionCodes": ["200"]}]}])
        args = ns(track="internal", version_code=200, version_name="0.2.0", status="completed", dry_run=False, aab="x")
        with self.assertRaisesRegex(pp.PlayError, "não é maior"):
            pp.cmd_upload(args, lambda: edit)
        self.assertTrue(edit.deleted)
        self.assertFalse(edit.committed)

    def test_upload_dry_run_descarta(self):
        edit = FakeEdit(bundles=[{"versionCode": 100}])
        args = ns(track="internal", version_code=200, version_name="0.2.0", status="completed", dry_run=True, aab="x")
        pp.cmd_upload(args, lambda: edit)
        self.assertTrue(edit.deleted)
        self.assertEqual(edit.puts, [])

    def test_upload_publica(self):
        edit = FakeEdit(bundles=[{"versionCode": 100}], upload_code=200)
        args = ns(track="internal", version_code=200, version_name="0.2.0", status="completed", dry_run=False, aab="x")
        pp.cmd_upload(args, lambda: edit)
        self.assertTrue(edit.committed)
        self.assertFalse(edit.deleted)
        self.assertEqual(edit.puts[0][0], "internal")
        self.assertEqual(edit.puts[0][1]["versionCodes"], ["200"])

    def test_upload_versioncode_do_aab_diferente(self):
        edit = FakeEdit(upload_code=999)
        args = ns(track="internal", version_code=200, version_name="0.2.0", status="completed", dry_run=False, aab="x")
        with self.assertRaisesRegex(pp.PlayError, "esperado 200"):
            pp.cmd_upload(args, lambda: edit)
        self.assertFalse(edit.committed)

    def _promote_args(self, **kw):
        base = dict(version_code=200, from_track="internal", to_track="alpha", user_fraction=None, dry_run=False, replace_rollout=False)
        base.update(kw)
        return ns(**base)

    def test_check_valida_acesso_sem_enviar(self):
        edit = FakeEdit(tracks=[{"track": "internal", "releases": [{"versionCodes": ["102"]}]}])
        pp.cmd_check(ns(version_code=None), lambda: edit)
        self.assertTrue(edit.deleted)
        self.assertFalse(edit.committed)
        self.assertEqual(edit.puts, [])

    def test_check_versioncode_ja_existente_falha_mas_descarta(self):
        edit = FakeEdit(tracks=[{"track": "internal", "releases": [{"versionCodes": ["102"]}]}])
        with self.assertRaisesRegex(pp.PlayError, "não é maior"):
            pp.cmd_check(ns(version_code=102), lambda: edit)
        self.assertTrue(edit.deleted)

    def test_promote_precisa_estar_na_origem(self):
        edit = FakeEdit(tracks=[{"track": "internal", "releases": [{"versionCodes": ["100"]}]}])
        with self.assertRaisesRegex(pp.PlayError, "não está em nenhuma release"):
            pp.cmd_promote(self._promote_args(), lambda: edit)

    def test_promote_producao_exige_fracao(self):
        with self.assertRaisesRegex(pp.PlayError, "exige --user-fraction"):
            pp.cmd_promote(self._promote_args(to_track="production"), lambda: FakeEdit())

    def test_promote_producao_gradual(self):
        edit = FakeEdit(tracks=[{"track": "internal", "releases": [{"name": "0.2.0", "versionCodes": ["200"]}]}])
        pp.cmd_promote(self._promote_args(to_track="production", user_fraction=0.1), lambda: edit)
        track, rel = edit.puts[0]
        self.assertEqual((track, rel["status"], rel["userFraction"]), ("production", "inProgress", 0.1))
        self.assertTrue(edit.committed)

    def test_promote_recusa_substituir_rollout_em_andamento(self):
        tracks = [{"track": "internal", "releases": [{"name": "0.2.0", "versionCodes": ["200"]}]},
                  {"track": "production", "releases": [{"name": "0.1.0", "versionCodes": ["100"], "status": "inProgress"}]}]
        edit = FakeEdit(tracks=tracks)
        with self.assertRaisesRegex(pp.PlayError, "inProgress"):
            pp.cmd_promote(self._promote_args(to_track="production", user_fraction=1.0), lambda: edit)
        self.assertFalse(edit.committed)
        edit = FakeEdit(tracks=tracks)
        pp.cmd_promote(self._promote_args(to_track="production", user_fraction=1.0, replace_rollout=True), lambda: edit)
        self.assertTrue(edit.committed)

    def test_promote_closed_completo(self):
        edit = FakeEdit(tracks=[{"track": "internal", "releases": [{"name": "0.2.0", "versionCodes": ["200"]}]}])
        pp.cmd_promote(self._promote_args(), lambda: edit)
        self.assertEqual(edit.puts[0][1]["status"], "completed")


if __name__ == "__main__":
    unittest.main()
