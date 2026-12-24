"""GitHub deployment statuses. No signing keys, installation steps or access to Actions."""
import argparse
from http.client import HTTPSConnection
import json
import os
from pathlib import Path
import re
import sys

REPO = "fudan-spee-2026/campus-resource-platform"
URL = "https://github.com/" + REPO
TARGETS = {"test": "test-runtime", "prod": "production-runtime"}
TASK = "campus-pull"
STATES = {
    "queued": ("queued", "已核验签名清单，等待服务器拉取"),
    "verify": ("in_progress", "服务器正在验证签名与制品来源"),
    "download": ("in_progress", "服务器正在获取发布包"),
    "validate": ("in_progress", "正在复核摘要、版本和迁移"),
    "install": ("in_progress", "正在安装并验收服务"),
    "success": ("success", "服务器已完成安装并通过验收"),
    "failed-verify": ("failure", "服务器验证清单或制品来源失败"),
    "failed-download": ("failure", "服务器下载或校验 ZIP 失败"),
    "failed-validate": ("failure", "制品、版本或迁移校验失败"),
    "failed-superseded": ("inactive", "发布已被更新版本替代"),
    "failed-install": ("failure", "安装或服务验收失败，请检查现场"),
}


class Deployments:
    def __init__(self, token):
        if not token:
            raise ValueError("缺少回传凭据")
        self.token = token

    def request(self, path, data=None):
        # Do not follow redirects or include raw responses in logs.
        conn = HTTPSConnection("api.github.com", timeout=15)
        try:
            conn.request("POST" if data else "GET", f"/repos/{REPO}/deployments{path}",
                         json.dumps(data) if data else None,
                         {"Authorization": "Bearer " + self.token, "User-Agent": "campus-cd",
                          "Accept": "application/vnd.github+json", "Content-Type": "application/json"})
            r = conn.getresponse()
            if r.status not in (200, 201):
                raise RuntimeError(f"GitHub Deployments HTTP {r.status}")
            return json.load(r)
        finally:
            conn.close()

    def find(self, event):
        env, desc = identity(event)
        items = self.request(f"?sha={event['sha']}&task={TASK}&environment={env}&per_page=100")
        for d in items:
            if (d["environment"], d["description"], d["sha"], d["task"]) == (env, desc, event["sha"], TASK):
                return int(d["id"])
        return None

    def latest(self, deployment):
        rows = self.request(f"/{deployment}/statuses?per_page=1")
        return rows[0] if rows else {}

    def post(self, deployment, event):
        state, message = STATES[event["state"]]
        self.request(f"/{deployment}/statuses", dict(state=state, description=message,
                     auto_inactive=False, log_url=f"{URL}/actions/runs/{event['run']}/attempts/{event['attempt']}"))


def identity(e):
    if not (re.fullmatch("[a-f0-9]{40}", e["sha"]) and all(
            re.fullmatch("[1-9][0-9]*", str(e[k])) for k in ("run", "attempt", "notice"))):
        raise ValueError("回执格式异常")
    return TARGETS[e["stage"]], f"CI {e['run']}/{e['attempt']} · notice {e['notice']}"


def send(client, event):
    deployment = client.find(event)
    if not deployment:
        raise RuntimeError("未找到匹配的 CD 登记，稍后重试")
    previous = client.latest(deployment)
    state = event["state"]
    # A retry after network loss must not overwrite a confirmed success.
    if previous.get("state") != "success" and (
            previous.get("state"), previous.get("description")) != STATES[state]:
        client.post(deployment, event)
    print("GitHub Deployment", deployment, state)


def flush(client, stage, root, sent):
    errors = 0
    for path in sorted((root / "outbox").glob("*.json")):
        try:
            data = path.read_bytes()
            mark = sent / path.name
            if mark.exists() and mark.read_bytes() == data:
                continue
            event = json.loads(data)
            if (event["stage"] != stage or path.stem != str(event["notice"])
                    or event["state"] == "queued"):
                raise ValueError("回执环境或标识不匹配")
            send(client, event)
            mark.write_bytes(data)
        except Exception as error:
            print(str(error) if isinstance(error, RuntimeError) else type(error).__name__, file=sys.stderr)
            errors += 1
    if errors:
        raise SystemExit("回执未全部送达，下次自动重试")


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("stage", choices=TARGETS)
    stage = p.parse_args().stage
    token = (Path(os.environ["CREDENTIALS_DIRECTORY"]) / "deployments-token").read_text().strip()
    flush(Deployments(token), stage, Path("/var/lib/campus-pull-" + stage),
          Path("/var/lib/campus-report-" + stage))
