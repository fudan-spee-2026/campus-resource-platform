"""Signed release → Deployment → independent server receipt. No live GitHub writes."""
import shutil
import subprocess
from pathlib import Path
import tempfile
import unittest

import cd
import pull
import report
from test_pull import Fixture


class API(report.Deployments):
    """In-memory HTTP boundary. Exercise actual selectors, payloads and state handling."""
    def __init__(self):
        self.records = []
        self.states = {}
        self.down = False

    def request(self, path, data=None):
        if self.down:
            raise RuntimeError("offline")
        if path == "":
            assert not data["auto_merge"]
            item = dict(data, sha=data["ref"], id=len(self.records) + 100)
            self.records.append(item)
            self.states[item["id"]] = []
            return item
        if path.startswith("?"):
            return self.records
        states = self.states[int(path.split("/")[1])]
        if data:
            states.insert(0, data)
        return states[:1]


class FeedbackTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.sent = self.root / "sent"
        self.sent.mkdir()
        self.gh = Fixture(self.root, "test")
        self.gh.data["actions/runs/42/artifacts"] = dict(artifacts=[
            self.gh.notice, self.gh.data["actions/artifacts/51"]])
        self.gh.run["status"] = "completed"
        self.client = API()
        self.event = dict(stage="test", run="42", attempt="2", sha="a"*40, notice=52, state="queued")
        self.message = self.root / "outbox/52.json"
        self.did = cd.register(self.client, self.event)

    def flush(self):
        report.flush(self.client, "test", self.root, self.sent)

    def install(self, check=False):
        pull.pull(self.gh, "test", self.gh.signers, self.root, check)

    def test_success_and_repeat(self):
        self.assertEqual(self.client.latest(self.did)["state"], "queued")
        self.install()
        self.flush()
        cd.wait_for_host(self.client, self.did, timeout=0)
        self.assertEqual(self.client.latest(self.did)["state"], "success")
        self.assertEqual(cd.register(self.client, self.event), self.did)
        self.flush()
        self.assertEqual(len(self.client.states[self.did]), 2)
        self.assertEqual(self.client.records[0]["environment"], "test-runtime")

    def test_check_and_timeout_never_confirm(self):
        self.install(True)
        self.assertFalse(self.message.exists())
        with self.assertRaises(SystemExit):
            cd.wait_for_host(self.client, self.did, timeout=0)
        self.assertEqual(self.client.latest(self.did)["state"], "queued")

    def test_interrupted_download_retry_without_reinstall(self):
        pull.save_progress(self.root, self.event, "download")
        self.flush()
        self.assertEqual(self.client.latest(self.did)["state"], "in_progress")
        self.install()
        self.client.down = True
        with self.assertRaises(SystemExit):
            self.flush()
        (self.root / "installed").unlink()
        self.client.down = False
        self.flush()
        cd.wait_for_host(self.client, self.did, timeout=0)
        self.assertFalse((self.root / "installed").exists())

    def test_distinguish_approval_and_environment(self):
        for change in ({"notice": 53}, {"attempt": "3"}, {"stage": "prod"}, {"sha": "b"*40}):
            self.assertIsNone(self.client.find(dict(self.event, **change)))
        pull.save_progress(self.root, dict(self.event, stage="prod"), "success")
        with self.assertRaises(SystemExit):
            self.flush()
        self.assertEqual(self.client.latest(self.did)["state"], "queued")

    def test_install_failure_no_secret_in_status(self):
        self.gh.bundle({"deploy/bin/install.sh": b"exit 1"})
        self.gh.sign()
        with self.assertRaises(subprocess.CalledProcessError):
            self.install()
        self.flush()
        self.assertEqual(self.client.latest(self.did)["description"], report.STATES["failed-install"][1])
        with self.assertRaises(SystemExit):
            cd.wait_for_host(self.client, self.did, timeout=0)
        self.assertTrue((self.root / "installing.json").is_file())

    def test_digest_failure(self):
        self.gh.data["actions/artifacts/51"]["digest"] = "sha256:" + "0" * 64
        with self.assertRaises(ValueError):
            self.install()
        self.flush()
        self.assertEqual(self.client.latest(self.did)["description"], report.STATES["failed-download"][1])
        self.assertFalse((self.root / "installed").exists())

    def test_superseded_during_download(self):
        download = self.gh.download

        def move_head(*args):
            download(*args)
            self.gh.data["commits/main"]["sha"] = "b" * 40

        self.gh.download = move_head
        with self.assertRaises(ValueError):
            self.install()
        self.flush()
        self.assertEqual(self.client.latest(self.did)["state"], "inactive")

    def test_feedback_storage_failure_does_not_block_apply(self):
        (self.root / "outbox").write_text("unavailable")
        self.install()
        self.assertTrue((self.root / "last.json").is_file())
        self.assertFalse((self.root / "installing.json").exists())

    def test_authorize_only_signed_matching_bundle(self):
        shutil.copyfile(self.gh.signers, self.root / "test.signers")
        event = cd.authorized(self.gh, "42", "2", self.root)
        self.assertEqual(event, dict(self.event, artifact="51"))
        self.gh.data["actions/artifacts/51"]["expired"] = True
        with self.assertRaisesRegex(ValueError, "原制品"):
            cd.authorized(self.gh, "42", "2", self.root)

    def test_report_before_registration_is_retried(self):
        self.client = API()
        self.install()
        with self.assertRaises(SystemExit):
            self.flush()
        self.assertFalse(any(self.sent.iterdir()))
        deployment = cd.register(self.client, self.event)
        self.flush()
        cd.wait_for_host(self.client, deployment, timeout=0)

    def test_unsigned_sources_rejected(self):
        for field, value in (("event", "pull_request"), ("path", "other.yml"),
                             ("conclusion", "failure"), ("run_attempt", 3)):
            old = self.gh.run[field]
            self.gh.run[field] = value
            with self.assertRaises(ValueError):
                cd.authorized(self.gh, "42", "2")
            self.gh.run[field] = old
