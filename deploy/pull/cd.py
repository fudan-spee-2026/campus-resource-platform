"""Register a verified CI release, then wait for the independent host reporter."""
import os
from pathlib import Path
import re
import sys
import tempfile
import time
from urllib.error import HTTPError

from pull import GitHub, REPO, TAG, WORKFLOW, require, verify_notice
from report import Deployments, STATES, TASK, URL, identity


def authorized(gh, run_id, attempt, key_dir=Path(__file__).parent):
    require(re.fullmatch("[1-9][0-9]*", run_id), "CI 运行号无效")
    run = gh.api(f"actions/runs/{run_id}")
    require(run["id"] == int(run_id) and run["path"] == WORKFLOW
            and run["head_repository"]["full_name"] == REPO
            and run["event"] in ("push", "workflow_dispatch")
            and run["status"] == "completed" and run["conclusion"] == "success"
            and (not attempt or str(run["run_attempt"]) == attempt), "CI 来源、状态或尝试次数不符")
    stage = "test" if run["head_branch"] == "main" else "prod"
    if stage == "prod":
        require(re.fullmatch(TAG, run["head_branch"]), "非正式标签")
    items = gh.api(f"actions/runs/{run_id}/artifacts")["artifacts"]
    ready = [a for a in items if a["name"] == "campus-ready-" + stage and not a["expired"]]
    require(len(ready) == 1, "无唯一有效签发清单")
    with tempfile.TemporaryDirectory() as tmp:
        notice = Path(tmp) / "notice.zip"
        gh.download(ready[0], notice, 64 * 1024)
        doc = verify_notice(notice, key_dir / (stage + ".signers"), stage, run)
    require(any(str(a["id"]) == doc["artifact"] and not a["expired"]
                and re.fullmatch(f"campus-{run_id}-[0-9]+", a["name"]) for a in items),
            "原制品已过期或不属于本次 CI")
    return dict(stage=stage, sha=doc["sha"], run=run_id, attempt=doc["attempt"],
                notice=ready[0]["id"], artifact=doc["artifact"], state="queued")


def register(client, event):
    env, description = identity(event)
    deployment = client.find(event)
    if not deployment:
        # Authorization is the signed manifest. This record cannot merge or run any release.
        result = client.request("", dict(ref=event["sha"], environment=env, task=TASK,
                                         description=description, production_environment=event["stage"] == "prod",
                                         auto_merge=False, required_contexts=[]))
        deployment = int(result["id"])
    if not client.latest(deployment):
        client.post(deployment, event)
    return deployment


def log(message):
    print(message, flush=True)
    if "GITHUB_STEP_SUMMARY" in os.environ:
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
            print(message + "\n", file=summary)


def wait_for_host(client, deployment, timeout=50 * 60, pause=30):
    end = time.monotonic() + timeout
    previous = None
    while True:
        try:
            row = client.latest(deployment)
        except (OSError, RuntimeError):
            row = {}
        state = row.get("state")
        if state and (state, row.get("description")) != previous:
            previous = (state, row.get("description"))
            # Never reproduce arbitrary API text in workflow commands or Markdown.
            log(previous[1] if previous in STATES.values() else "收到状态 " + str(state))
        if state == "success" and previous == STATES["success"]:
            return
        if state in ("failure", "error", "inactive"):
            raise SystemExit("服务器未完成本次验收，请查看部署记录")
        if time.monotonic() >= end:
            log("等待服务器回执超时，未确认部署结果。回执补交后可重跑 CD 查询。")
            raise SystemExit(1)
        time.sleep(pause)


def main():
    token = os.environ["GH_TOKEN"]
    event = authorized(GitHub(token), os.environ["CI_RUN"], os.environ.get("CI_ATTEMPT"))
    client = Deployments(token)
    deployment = register(client, event)
    env = identity(event)[0]
    log(f"### [{env} · 部署 {deployment}]({URL}/deployments/activity_log?environments_filter={env})")
    log(f"[CI {event['run']} 第 {event['attempt']} 次]({URL}/actions/runs/{event['run']}) "
        f"· 提交 `{event['sha']}` · 制品 {event['artifact']} · 清单 {event['notice']}")
    wait_for_host(client, deployment)


if __name__ == "__main__":
    try:
        main()
    except HTTPError as error:
        sys.exit(f"GitHub HTTP {error.code}")
