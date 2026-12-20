"""Exercise the production policy with the real signature, bundle and install path."""
import json
from pathlib import Path
import tempfile
import unittest

from test_pull import Fixture
import pull


class ProductionTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.gh = Fixture(self.root, "prod")
        self.packages = {}
        self.manifest = {m: {"V1__initial.sql": "b" * 64} for m in ("m1", "m2", "m3")}

    def install(self, tag, ordinal, manifest=None, fail=False):
        run = 42 if tag == "v1.0.0" else 43
        sha = ("a" if run == 42 else "b") * 40
        self.gh.run.update(head_branch=tag, id=run, head_sha=sha, run_attempt=ordinal)
        self.gh.doc.update(ref="refs/tags/" + tag, run=str(run), sha=sha, attempt=str(ordinal),
                           artifact=str(run + 20))
        self.gh.data["actions/runs/" + str(run)] = self.gh.run
        self.gh.data["commits/" + tag] = dict(sha=sha)
        self.gh.data[f"compare/{sha}...main"] = dict(status="ahead")
        resources = {"deploy/revision.txt": sha.encode(), "deploy/migrations.json":
                     json.dumps(manifest or self.manifest).encode()}
        if fail:
            resources["deploy/bin/install.sh"] = b"exit 1"
        if tag not in self.packages or fail:
            self.gh.bundle(resources)
            self.packages[tag] = self.gh.doc["digest"]
        self.gh.doc["digest"] = self.packages[tag]
        if fail:
            # Rebuilding the same tag issues a new immutable artifact ID.
            self.gh.doc["artifact"] = "81"
            self.gh.data["actions/artifacts/81"] = dict(self.gh.data[f"actions/artifacts/{run+20}"], id=81)
            self.gh.files["actions/artifacts/81/zip"] = self.gh.files[f"actions/artifacts/{run+20}/zip"]
        self.gh.sign(number=100 + ordinal)
        self.gh.notice["created_at"] = f"2026-12-20T01:02:{ordinal:02d}Z"
        pull.pull(self.gh, "prod", self.gh.signers, self.root, False)

    def last(self):
        return json.loads((self.root / "last.json").read_text())

    def test_promote_rollback_restore(self):
        for index, tag in enumerate(("v1.0.0", "v1.0.1", "v1.0.0", "v1.0.1"), 1):
            self.install(tag, index)
            receipt = self.last()
            self.assertEqual(receipt["ref"], "refs/tags/" + tag)
            self.assertEqual((self.root / "installed").read_text().strip(), "prod " + receipt["sha"])
        self.assertEqual(len(list((self.root / "history").glob("*.json"))), 4)

    def test_schema_change_blocks_rollback_before_install(self):
        self.install("v1.0.0", 1)
        self.install("v1.0.1", 2, dict(self.manifest, m2={**self.manifest["m2"], "V2__change.sql": "f"*64}))
        with self.assertRaisesRegex(ValueError, "迁移不同"):
            self.install("v1.0.0", 3)
        self.assertEqual(self.last()["ref"], "refs/tags/v1.0.1")
        self.assertFalse((self.root / "installing.json").exists())
        self.assertEqual((self.root / "installed").read_text().strip(), "prod " + "b"*40)

    def test_new_tag_cannot_remove_old_versioned_migration(self):
        self.install("v1.0.0", 1)
        with self.assertRaisesRegex(ValueError, "历史版本化"):
            self.install("v1.0.1", 2, dict(self.manifest, m1={"V1__other.sql": "e"*64}))

    def test_rebuilt_old_tag_is_not_rollback(self):
        self.install("v1.0.0", 1)
        self.install("v1.0.1", 2)
        with self.assertRaisesRegex(ValueError, "原制品"):
            self.install("v1.0.0", 3, fail=True)
        self.assertEqual(self.last()["ref"], "refs/tags/v1.0.1")

    def test_damaged_cache_never_applied(self):
        self.install("v1.0.0", 1)
        (self.root / "62.zip").write_bytes(b"corrupt")
        with self.assertRaisesRegex(ValueError, "缓存 ZIP"):
            self.install("v1.0.0", 2)
        self.assertEqual(self.last()["attempt"], "1")

    def test_unknown_old_tag_fails(self):
        self.install("v1.0.1", 1)
        with self.assertRaisesRegex(ValueError, "较早版本"):
            self.install("v1.0.0", 2)
