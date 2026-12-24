"""Pull one signed campus release. Python 3.9+, OpenSSH and GitHub read access."""
import argparse
from contextlib import contextmanager
import fcntl
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
from urllib.error import HTTPError
from urllib.request import HTTPRedirectHandler, Request, build_opener
from zipfile import ZipFile

REPO = "fudan-spee-2026/campus-resource-platform"
WORKFLOW = ".github/workflows/ci.yml"
TAG = r"v(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)"


def require(ok, message):
    if not ok:
        raise ValueError(message)


class HTTPSOnly(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        require(newurl.startswith("https://"), "拒绝非 HTTPS 下载")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


class GitHub:
    def __init__(self, token):
        self.token = token
        self.opener = build_opener(HTTPSOnly())

    def get(self, path):
        req = Request(f"https://api.github.com/repos/{REPO}/{path}")
        # GitHub redirects ZIP downloads to temporary object storage URLs.
        req.add_unredirected_header("Authorization", "Bearer " + self.token)
        return self.opener.open(req, timeout=90)

    def api(self, path):
        with self.get(path) as response:
            return json.load(response)

    def download(self, item, path, limit):
        require(0 < item["size_in_bytes"] <= limit, "制品大小异常")
        with self.get(f"actions/artifacts/{int(item['id'])}/zip") as response, path.open("wb") as out:
            digest = hashlib.sha256()
            while chunk := response.read(1024 * 1024):
                require(out.tell() + len(chunk) <= limit, "下载超过限制")
                digest.update(chunk)
                out.write(chunk)
        require("sha256:" + digest.hexdigest() == item["digest"], "GitHub ZIP 摘要不符")


def candidate(gh, stage):
    channel = "campus-ready-" + stage
    items = gh.api(f"actions/artifacts?name={channel}&per_page=100")["artifacts"]
    items.sort(key=lambda a: (a["created_at"], a["id"]), reverse=True)
    for item in items:
        source = item.get("workflow_run")
        if not source:
            continue
        branch = source["head_branch"]
        if (item["name"] != channel or source["repository_id"] != source["head_repository_id"]
                or not (branch == "main" if stage == "test" else re.fullmatch(TAG, branch))):
            continue
        # Never fall back to an older release if the newest authorization is unavailable.
        if item["expired"]:
            return None
        run = gh.api(f"actions/runs/{int(source['id'])}")
        if (run["path"] != WORKFLOW or run["event"] not in ("push", "workflow_dispatch")
                or run["head_repository"]["full_name"] != REPO):
            continue
        if run["conclusion"] != "success" or run["status"] != "completed":
            return None
        require(run["head_sha"] == source["head_sha"] and run["head_branch"] == branch,
                "清单来源与 CI 不一致")
        if stage == "test" and gh.api("commits/main")["sha"] != run["head_sha"]:
            return None
        if stage == "prod":
            require(gh.api("commits/" + branch)["sha"] == run["head_sha"], "正式标签已变更")
            comparison = gh.api(f"compare/{run['head_sha']}...main")
            require(comparison["status"] in ("ahead", "identical"), "正式版本不在主干历史中")
        return item, run
    return None


def verify_notice(path, signers, stage, run):
    with ZipFile(path) as archive:
        require(sorted(archive.namelist()) == ["release.json", "release.json.sig"]
                and all(i.file_size <= 8192 for i in archive.infolist()), "清单格式异常")
        data = archive.read("release.json")
        signature = path.with_suffix(".sig")
        signature.write_bytes(archive.read("release.json.sig"))
    principal = "campus-" + stage
    subprocess.run(["ssh-keygen", "-Y", "verify", "-f", str(signers), "-I", principal,
                    "-n", principal, "-s", str(signature)], input=data, check=True)
    doc = json.loads(data)
    ref = "refs/heads/main" if stage == "test" else "refs/tags/" + run["head_branch"]
    expected = dict(repo=REPO, stage=stage, ref=ref, sha=run["head_sha"],
                    run=str(run["id"]), attempt=str(run["run_attempt"]))
    require(all(doc[k] == v for k, v in expected.items()), "签名内容与环境或运行不符")
    require(re.fullmatch("[0-9]+", doc["artifact"]) and re.fullmatch("[a-f0-9]{64}", doc["digest"])
            and re.fullmatch("[a-f0-9]{40}", doc["sha"]), "发布参数无效")
    return doc


def unpack(path, doc):
    bundle = path.with_name("campus.tgz")
    with ZipFile(path) as archive:
        require(archive.namelist() == ["campus.tgz"] and archive.infolist()[0].file_size <= 4 * 1024**3,
                "发布包格式异常")
        digest = hashlib.sha256()
        with archive.open("campus.tgz") as source, bundle.open("wb") as out:
            while chunk := source.read(1024 * 1024):
                digest.update(chunk)
                out.write(chunk)
    require(digest.hexdigest() == doc["digest"], "签名清单与发布包摘要不符")
    path.unlink()
    with tarfile.open(bundle, "r:gz") as archive:
        total = 0
        for entry in archive:
            name = Path(entry.name)
            require((entry.name == "images.tar" or name.parts[:1] == ("deploy",))
                    and ".." not in name.parts and (entry.isfile() or entry.isdir()), "非法发布包条目")
            if entry.isdir():
                continue
            total += entry.size
            require(total <= 10 * 1024**3, "解包超过限制")
            target = path.parent / name
            target.parent.mkdir(parents=True, exist_ok=True)
            with archive.extractfile(entry) as src, target.open("xb") as dest:
                shutil.copyfileobj(src, dest)
    require((path.parent / "deploy/revision.txt").read_text().strip() == doc["sha"], "提交号不符")


def prod_guard(root, doc, manifest):
    """Only promote newer tags or return to a known, schema-identical artifact."""
    require(set(manifest) == {"m1", "m2", "m3"} and all(
        isinstance(files, dict) and files and all(
            re.fullmatch(r"[a-f0-9]{64}", digest) for digest in files.values())
        for files in manifest.values()), "生产制品迁移清单缺失或无效")
    doc["migrations"] = manifest
    receipt = root / "last.json"
    history = root / "history"
    if not receipt.exists():
        require(not any(history.glob("*.json")), "生产历史存在但成功记录缺失")
        return
    last = json.loads(receipt.read_text())
    require(last.get("migrations") and last.get("stage") == "prod", "缺少上次生产迁移基线")
    latest_record = history / f"{last['stamp'][1]}.json"
    require(latest_record.is_file() and json.loads(latest_record.read_text()) == last,
            "生产发布历史与当前记录不一致")
    prior = [json.loads(p.read_text()) for p in history.glob("*.json")]
    known = [r for r in prior if r["ref"] == doc["ref"]]
    if known:
        require(all(r[key] == doc[key] for r in known
                    for key in ("run", "sha", "artifact", "digest", "migrations")), "必须重新审批原制品")
        require(last["migrations"] == manifest, "迁移不同，阻止自动回退或恢复")
    else:
        def version(ref):
            return tuple(map(int, ref.split("/")[-1][1:].split(".")))
        require(version(doc["ref"]) > max(version(r["ref"]) for r in prior),
                "较早版本未成功安装，不能用作回退目标")
        for module, files in last["migrations"].items():
            require(all(manifest[module].get(name) == digest for name, digest in files.items()
                        if name.startswith("V")), "历史版本化迁移缺失或已改变")


def save_progress(root, event, state, strict=False):
    """Do not let telemetry failures cause a second install."""
    try:
        folder = root / "outbox"
        folder.mkdir(mode=0o700, exist_ok=True)
        target = folder / (str(event["notice"]) + ".json")
        temp = target.with_suffix(".tmp")
        temp.write_text(json.dumps(dict(event, state=state)) + "\n")
        temp.replace(target)
    except OSError as error:
        if strict:
            raise
        print("写入回执失败", type(error).__name__, file=sys.stderr)


@contextmanager
def progress(root, stage, run, item, check):
    phase = "verify"

    def update(name):
        nonlocal phase
        phase = name
        if not check and name != "superseded":
            save_progress(root, event, name)

    event = dict(stage=stage, sha=run["head_sha"], run=str(run["id"]),
                 attempt=str(run["run_attempt"]), notice=item["id"])
    update(phase)
    try:
        yield update
    except Exception:
        update("failed-" + phase)
        raise
    else:
        update("success")


def pull(gh, stage, signers, root, check):
    receipt = root / "last.json"
    pending = root / "installing.json"
    require(check or not pending.exists(), "上次安装未确认，请运维检查 installing.json")
    selected = candidate(gh, stage)
    if not selected:
        print("未发现可发布的成功运行")
        return
    item, run = selected
    stamp = [item["created_at"], item["id"]]
    if not check and receipt.exists():
        last = json.loads(receipt.read_text())
        if stamp == last["stamp"]:
            require((Path("/opt/campus") / stage / "current/revision.txt").read_text().strip()
                    == last["sha"], "运行目录与发布记录不一致")
            print("已部署", last["sha"])
            return
        require(stamp > last["stamp"], "拒绝重放旧清单")
    with progress(root, stage, run, item, check) as update, tempfile.TemporaryDirectory(dir=root) as tmp:
        work = Path(tmp)
        notice = work / "notice.zip"
        gh.download(item, notice, 64 * 1024)
        doc = verify_notice(notice, signers, stage, run)
        bundle = gh.api("actions/artifacts/" + doc["artifact"])
        require(not bundle["expired"] and str(bundle["id"]) == doc["artifact"]
                and bundle["workflow_run"]["id"] == run["id"]
                and bundle["workflow_run"]["head_sha"] == doc["sha"]
                and re.fullmatch(f"campus-{run['id']}-[0-9]+", bundle["name"]), "制品来源不符")
        update("download")
        print("拉取", stage, doc["sha"], "制品", doc["artifact"], flush=True)
        archive = work / "bundle.zip"
        # Re-approvals still require current GitHub provenance, signature and both digests.
        cache = root / (doc["artifact"] + ".zip")
        keep = stage == "prod" and not check
        if keep and cache.is_file():
            digest = hashlib.sha256()
            with cache.open("rb") as source:
                while chunk := source.read(1024 * 1024):
                    digest.update(chunk)
            require("sha256:" + digest.hexdigest() == bundle["digest"], "缓存 ZIP 摘要不符")
            os.link(cache, archive)
        else:
            gh.download(bundle, archive, 4 * 1024**3)
            if keep:
                os.link(archive, cache)
        update("validate")
        unpack(archive, doc)
        latest = candidate(gh, stage)
        if not latest or latest[0]["id"] != item["id"] or latest[1]["run_attempt"] != run["run_attempt"]:
            update("superseded")
            raise ValueError("下载期间发布状态已变更")
        if stage == "prod":
            metadata = work / "deploy/migrations.json"
            require(metadata.is_file(), "缺少迁移清单，禁止安装旧格式生产包")
            prod_guard(root, doc, json.loads(metadata.read_text()))
        if check:
            print("签名、来源、摘要和版本验证通过，未安装")
            return
        update("install")
        pending.write_text(json.dumps(dict(stamp=stamp, **doc)) + "\n")
        subprocess.run(["bash", "deploy/bin/install.sh", stage], cwd=work, check=True,
                       env={"PATH": "/usr/bin:/bin", "HOME": str(work), "GITHUB_SHA": doc["sha"]})
        if stage == "prod":
            history = root / "history"
            history.mkdir(mode=0o700, exist_ok=True)
            with (history / f"{stamp[1]}.json").open("x") as record:
                record.write(pending.read_text())
        pending.replace(receipt)
        print("已验收", stage, doc["sha"])


def backfill(root, stage):
    """Recover only a verified, installed release. Never run the installer here."""
    last = json.loads((root / "last.json").read_text())
    expected = last["sha"] if stage == "test" else last["ref"].split("/")[-1]
    script = Path("/opt/campus") / stage / "current/bin/verify-release.py"
    result = subprocess.check_output([sys.executable, "-I", str(script), stage, expected])
    verified = json.loads(result)
    fields = ("stage", "ref", "sha", "run", "attempt", "artifact", "digest", "stamp")
    require(all(verified[k] == last[k] for k in fields) and last["stage"] == stage, "当前验收记录不匹配")
    event = {k: last[k] for k in ("stage", "sha", "run", "attempt")}
    event["notice"] = last["stamp"][1]
    save_progress(root, event, "success", strict=True)
    print("已核对当前安装，等待补发", stage, last["sha"])


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("stage", choices=("test", "prod"))
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument("--backfill", action="store_true", help="核验当前安装并补发本机回执")
    modes.add_argument("--check", action="store_true", help="下载并完整验证，不执行安装")
    args = parser.parse_args()
    os.umask(0o077)
    if args.check:
        token = sys.stdin.readline().strip()
        require(token, "只读检查从标准输入读取 GitHub 令牌")
        with tempfile.TemporaryDirectory() as tmp:
            pull(GitHub(token), args.stage, Path(__file__).with_name(args.stage + ".signers"), Path(tmp), True)
    else:
        root = Path("/var/lib/campus-pull-" + args.stage)
        with (root / "pull.lock").open("w") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            if args.backfill:
                return backfill(root, args.stage)
            token = (Path(os.environ["CREDENTIALS_DIRECTORY"]) / "github-token").read_text().strip()
            require(token, "只读 GitHub 令牌为空")
            pull(GitHub(token), args.stage, Path("/etc/campus") / (args.stage + ".signers"), root, False)


if __name__ == "__main__":
    try:
        main()
    except HTTPError as error:
        sys.exit(f"GitHub HTTP {error.code}，请核对凭据、限流和制品有效期")
    except (ValueError, subprocess.CalledProcessError) as error:
        sys.exit(str(error))
    except Exception as error:
        # Do not log signed redirect URLs or credentials.
        sys.exit(f"拉取中止 {type(error).__name__}")
