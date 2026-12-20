"""Render the deployable Compose definitions and exercise isolation failures."""
from copy import deepcopy
import json
import os
from pathlib import Path
import secrets
import subprocess
import unittest


ROOT = Path(__file__).resolve().parents[1]


class LayoutTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.env = {"PATH": os.environ["PATH"], "HOME": os.environ["HOME"], "RELEASE_SHA": "a" * 40,
                   "COMPOSE_PROFILES": "sandbox", "MAIL_HOST": "smtp-sandbox", "MAIL_PORT": "1025"}
        for key in ("MYSQL_ROOT_PASSWORD", "M1_DB_PASSWORD", "M2_DB_PASSWORD", "M3_DB_PASSWORD", "JWT_SHARED_SECRET"):
            cls.env[key] = secrets.token_hex(32)
        cls.cfg = json.loads(subprocess.check_output(
            ["docker", "compose", "--env-file", "/dev/null", "-f", "compose.prod.yml", "config", "--format", "json"],
            cwd=ROOT, env=cls.env))

    def check(self, config):
        return subprocess.run(["python3", "bin/check-config.py", "prod"], input=json.dumps(config),
                              cwd=ROOT, capture_output=True, text=True)

    def test_private_sandbox(self):
        result = self.check(self.cfg)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(self.cfg["name"], "campus-prod")

    def test_mixed_resources_are_refused(self):
        for path, key, value in [
            (["services", "nginx", "ports", 0], "host_ip", "0.0.0.0"),
            (["services", "nginx", "ports", 0], "published", "80"),
            (["services", "m2"], "image", "campus/m2:" + self.env["RELEASE_SHA"]),
            (["services", "m3", "environment"], "MAIL_HOST", "mailpit"),
            (["networks", "default"], "name", "campus-test_default"),
            (["volumes", "campus-prod-mysql-data"], "name", "campus-test_campus-test-mysql-data"),
        ]:
            with self.subTest(key=key, path=path):
                cfg = deepcopy(self.cfg)
                obj = cfg
                for part in path:
                    obj = obj[part]
                obj[key] = value
                result = self.check(cfg)
                self.assertNotEqual(result.returncode, 0)
                self.assertNotIn("Traceback", result.stderr)
