import hashlib
import io
import json
from pathlib import Path
import subprocess
import tarfile
import tempfile
import unittest
from zipfile import ZipFile

import pull


class Fixture(pull.GitHub):
    """Exercise the real puller with a local API response set and actual signed ZIPs."""
    def get(self, path):
        if path.endswith("/zip"):
            return self.files[path].open("rb")
        return io.BytesIO(json.dumps(self.data[path]).encode())

    def __init__(self, base, stage):
        self.base = base
        self.files = {}
        branch = "main" if stage == "test" else "v1.0.0"
        self.run = dict(id=42, run_attempt=2, head_sha="a" * 40, head_branch=branch,
                        head_repository=dict(full_name=pull.REPO), path=pull.WORKFLOW, event="push",
                        conclusion="success", status="completed")
        self.data = {"actions/runs/42": self.run,
                     "commits/" + branch: dict(sha="a" * 40),
                     "compare/" + "a" * 40 + "...main": dict(status="ahead")}
        self.stage = stage
        self.doc = dict(stage=stage, sha="a" * 40, repo=pull.REPO, run="42", attempt="2",
                        ref="refs/heads/main" if stage == "test" else "refs/tags/v1.0.0", artifact="51")
        self.bundle()
        self.signers = base / "allowed"
        self.key = base / "key"
        subprocess.run(["ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", self.key], check=True)
        self.signers.write_text("campus-" + stage + " " + (base / "key.pub").read_text())
        self.sign()

    def artifact(self, name, number, files):
        zip_path = self.base / name
        with ZipFile(zip_path, "w") as z:
            for file, contents in files.items():
                z.writestr(file, contents)
        self.files[f"actions/artifacts/{number}/zip"] = zip_path
        return dict(id=number, name=name, created_at="2026-12-20T01:02:03Z", expired=False,
                    digest="sha256:" + hashlib.sha256(zip_path.read_bytes()).hexdigest(),
                    size_in_bytes=zip_path.stat().st_size,
                    workflow_run=dict(id=self.run["id"], head_sha=self.run["head_sha"], head_branch=self.run["head_branch"],
                                      repository_id=7, head_repository_id=7))

    def bundle(self, extra=None):
        files = {"deploy/revision.txt": b"a" * 40, "deploy/bin/install.sh": b'echo "$1 $GITHUB_SHA" > ../installed'}
        if self.stage == "prod":
            files["deploy/migrations.json"] = json.dumps({
                module: {"V1__initial.sql": "b" * 64} for module in ("m1", "m2", "m3")
            }).encode()
        files.update(extra or {})
        out = io.BytesIO()
        with tarfile.open(fileobj=out, mode="w:gz") as tar:
            for name, data in files.items():
                info = tarfile.TarInfo(name)
                info.size = len(data)
                tar.addfile(info, io.BytesIO(data))
        self.doc["digest"] = hashlib.sha256(out.getvalue()).hexdigest()
        artifact = self.doc["artifact"]
        self.data[f"actions/artifacts/{artifact}"] = self.artifact(
            f"campus-{self.run['id']}-1", int(artifact), {"campus.tgz": out.getvalue()})

    def sign(self, tamper=False, number=52):
        body = json.dumps(self.doc).encode()
        signature = subprocess.run(["ssh-keygen", "-q", "-Y", "sign", "-f", self.key,
                                    "-n", "campus-" + self.stage], input=body, stdout=subprocess.PIPE,
                                   check=True).stdout
        name = "campus-ready-" + self.stage
        self.notice = self.artifact(name, number, {"release.json": body + b" " * int(tamper),
                                                "release.json.sig": signature})
        self.data[f"actions/artifacts?name={name}&per_page=100"] = dict(artifacts=[self.notice])


class PullTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.gh = Fixture(self.root, "test")

    def apply(self, check=False):
        pull.pull(self.gh, self.gh.stage, self.gh.signers, self.root, check)

    def test_verified_install_and_check_only(self):
        self.apply(True)
        self.assertFalse((self.root / "installed").exists())
        self.apply()
        self.assertEqual((self.root / "installed").read_text().strip(), "test " + self.gh.doc["sha"])
        self.assertTrue((self.root / "last.json").is_file())

    def test_disallow_wrong_source(self):
        for field, value in [("event", "pull_request"), ("path", "other.yml"), ("conclusion", "failure")]:
            original = self.gh.run[field]
            self.gh.run[field] = value
            self.assertIsNone(pull.candidate(self.gh, "test"))
            self.gh.run[field] = original
        self.gh.data["commits/main"]["sha"] = "b" * 40
        self.assertIsNone(pull.candidate(self.gh, "test"))

    def test_main_changes_during_download(self):
        download = self.gh.download

        def move_head(*args):
            download(*args)
            self.gh.data["commits/main"]["sha"] = "b" * 40

        self.gh.download = move_head
        with self.assertRaisesRegex(ValueError, "下载期间"):
            self.apply()
        self.assertFalse((self.root / "installed").exists())

    def test_cross_environment(self):
        with self.assertRaises(subprocess.CalledProcessError):
            pull.verify_notice(self.gh.files["actions/artifacts/52/zip"], self.gh.signers, "prod", self.gh.run)

    def test_tampered_signature(self):
        self.gh.sign(tamper=True)
        with self.assertRaises(subprocess.CalledProcessError):
            self.apply()

    def test_wrong_attempt(self):
        self.gh.run["run_attempt"] += 1
        with self.assertRaisesRegex(ValueError, "运行不符"):
            self.apply()

    def test_reject_archive_replacement(self):
        self.gh.data["actions/artifacts/51"]["digest"] = "sha256:" + "f" * 64
        with self.assertRaisesRegex(ValueError, "ZIP"):
            self.apply()

    def test_signed_digest_required(self):
        self.gh.doc["digest"] = "f" * 64
        self.gh.sign()
        with self.assertRaisesRegex(ValueError, "发布包摘要"):
            self.apply()

    def test_unsafe_path(self):
        self.gh.bundle({"deploy/../../escaped": b"unsafe"})
        self.gh.sign()
        with self.assertRaisesRegex(ValueError, "非法"):
            self.apply()
        self.assertFalse((self.root / "escaped").exists())

    def test_stop_on_failed_install(self):
        self.gh.bundle({"deploy/bin/install.sh": b"exit 1"})
        self.gh.sign()
        with self.assertRaises(subprocess.CalledProcessError):
            self.apply()
        with self.assertRaisesRegex(ValueError, "上次安装"):
            self.apply()

    def test_prod_reapproval_of_prior_bundle(self):
        with tempfile.TemporaryDirectory() as temp:
            self.gh = Fixture(Path(temp), "prod")
            self.apply()
            self.assertEqual((self.root / "installed").read_text().strip(), "prod " + self.gh.doc["sha"])
            self.gh.notice["created_at"] = "2026-11-01T02:03:04Z"
            with self.assertRaisesRegex(ValueError, "重放"):
                self.apply()
