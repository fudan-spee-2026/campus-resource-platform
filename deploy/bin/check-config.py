"""从标准输入检查 Compose 的最终配置，绝不输出含口令的配置内容。"""
import json
import re
import sys

stage = sys.argv[1]
try:
    services = json.load(sys.stdin)["services"]
except json.JSONDecodeError:
    sys.exit("无法解析 Compose 配置")
expected = {"mysql", "m1", "m2", "m3", "nginx"}
if stage == "test":
    expected.add("mailpit")
if set(services) != expected:
    sys.exit("服务列表不匹配")

web = [v for v in services["nginx"]["volumes"] if v["target"] == "/srv/campus"]
if len(web) != 1 or web[0]["type"] != "bind" or not web[0].get("read_only"):
    sys.exit("nginx 需要只读挂载前端发布目录")

db = services["mysql"]["environment"]
secrets = [db["MYSQL_ROOT_PASSWORD"], services["m1"]["environment"]["JWT_SHARED_SECRET"]]
for module in ("m1", "m2", "m3"):
    env = services[module]["environment"]
    password = db[module.upper() + "_DB_PASSWORD"]
    if env["MYSQL_USER"] != "campus_" + module or env["MYSQL_PASSWORD"] != password:
        sys.exit(module + " 数据库账号不匹配")
    if env["JWT_SHARED_SECRET"] != secrets[1]:
        sys.exit("JWT 配置不一致")
    secrets.append(password)
if len(set(secrets)) != 5 or not all(re.fullmatch("[a-fA-F0-9]{64}", s) for s in secrets):
    sys.exit("数据库及 JWT 需要五个独立的 32 字节随机值，使用 openssl rand -hex 32")

ports = [(name, p.get("host_ip"), str(p.get("published")), p["target"])
         for name, service in services.items() for p in service.get("ports", [])]
if ports != [("nginx", "127.0.0.1", "80", 80)]:
    sys.exit("只允许通过服务器回环地址访问 nginx")
