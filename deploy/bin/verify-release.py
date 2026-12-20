"""Read-only verification on the deployment host. Never print Docker environments."""
import argparse
from http.client import HTTPConnection
import json
from pathlib import Path
import subprocess


def require(value, message):
    if not value:
        raise SystemExit(message)


def inspect(kind, name, field):
    output = subprocess.check_output(
        ["docker", kind, "inspect", "--format", "{{json ." + field + "}}", name], text=True)
    return json.loads(output)


def get(port, path):
    conn = HTTPConnection("127.0.0.1", port, timeout=8)
    try:
        conn.request("GET", path)
        response = conn.getresponse()
        require(response.status == 200, f"{path} HTTP {response.status}")
        return response.read()
    finally:
        conn.close()


def verify(stage, expected):
    project = "campus-" + stage
    root = Path("/var/lib/campus-pull-" + stage)
    release = Path("/opt/campus") / stage / "current"
    prod = stage == "prod"
    port = 18090 if prod else 80
    require(not (root / "installing.json").exists(), "安装未确认，请核对现场")
    receipt = json.loads((root / "last.json").read_text())
    sha = receipt["sha"]
    require(receipt["stage"] == stage and receipt["ref"] == (
        "refs/tags/" + expected if prod else "refs/heads/main"), "环境或引用不符")
    if prod:
        record = root / "history" / f"{receipt['stamp'][1]}.json"
        require(json.loads(record.read_text()) == receipt, "生产历史记录不一致")
        require(json.loads((release / "migrations.json").read_text()) == receipt["migrations"],
                "发布包的迁移清单与记录不一致")
    else:
        require(sha == expected, "测试提交与预期不符")
    require((release / "revision.txt").read_text().strip() == sha ==
            get(port, "/revision.txt").decode().strip(), "目录、记录和网关版本不一致")
    rooms = json.loads(get(port, "/api/m1/rooms"))
    require(rooms["code"] == 0 and isinstance(rooms["data"], list), "教室目录查询失败")

    for service in ("m1", "m2", "m3", "mysql", "nginx", "smtp-sandbox" if prod else "mailpit"):
        name = f"{project}-{service}-1"
        state = inspect("container", name, "State")
        require(state["Running"] and state.get("Health", {}).get("Status", "healthy") == "healthy",
                name + " 未就绪")
        networks = inspect("container", name, "NetworkSettings.Networks")
        require(list(networks) == [project + "_default"], name + " 网络不符")
        ports = inspect("container", name, "HostConfig.PortBindings") or {}
        wanted = {"80/tcp": [{"HostIp": "127.0.0.1", "HostPort": str(port)}]}
        require(ports == (wanted if service == "nginx" else {}), name + " 端口映射不符")
        if service == "mysql":
            volumes = [m.get("Name") for m in inspect("container", name, "Mounts")
                       if m["Destination"] == "/var/lib/mysql"]
            require(volumes == [f"{project}_{project}-mysql-data"], "数据库卷不符")
        if prod or service in ("m1", "m2", "m3"):
            image = "mailpit" if service == "smtp-sandbox" else service
            ref = ("campus/prod/" if prod else "campus/") + image + ":" + sha
            require(inspect("container", name, "Image") == inspect("image", ref, "Id"),
                    name + " 与发布镜像不符")
    require(not (root / "installing.json").exists() and
            receipt == json.loads((root / "last.json").read_text()), "发布状态已变，请重新核对")
    print(json.dumps({key: receipt[key] for key in
                      ("stage", "ref", "sha", "run", "attempt", "artifact", "digest", "stamp")}))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("stage", choices=("test", "prod"))
    parser.add_argument("expected", help="full main SHA (test) or version tag (prod)")
    args = parser.parse_args()
    verify(args.stage, args.expected)
