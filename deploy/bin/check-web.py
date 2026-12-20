"""在 CI 和目标机对照本次构建文件检查 nginx，不经代理，不跟随重定向。"""
from http.client import HTTPConnection
from pathlib import Path
import re
import sys

port = int(sys.argv[1]) if len(sys.argv) > 1 else 80
web = Path(__file__).resolve().parents[1] / "web"
index = web / "index.html"


def check(path, file=None):
    conn = HTTPConnection("127.0.0.1", port, timeout=8)
    try:
        conn.request("GET", path)
        response = conn.getresponse()
        expected = 200 if file else 404
        if response.status != expected:
            sys.exit(f"{path} 返回 HTTP {response.status}，预期 {expected}")
        if file and (not file.stat().st_size or response.read() != file.read_bytes()):
            sys.exit(f"{path} 与发布包内容不一致")
    finally:
        conn.close()


html = index.read_text(encoding="utf-8")
entries = re.findall(r'(?:src|href)="(/assets/[^"]+)"', html)
for ext in (".js", ".css"):
    if not any(name.endswith(ext) for name in entries):
        sys.exit(f"首页缺少 {ext} 入口")
for path in ("/", "/bookings", "/applications", "/repairs", "/manage"):
    check(path, index)
check("/mark.svg", web / "mark.svg")
assets = {"/assets/" + file.name: file for file in (web / "assets").iterdir()}
if not set(entries).issubset(assets):
    sys.exit("首页引用了发布包中不存在的资源")
for path, file in assets.items():
    check(path, file)
check("/assets/not-found.js")
check("/api/not-found")
print(f"首页、前端路由、{len(assets)} 个构建资源和 404 检查通过")
