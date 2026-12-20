"""从标准输入检查 Compose 的最终配置，绝不输出含口令的配置内容。"""
import json
import re
import sys

stage = sys.argv[1]
try:
    config = json.load(sys.stdin)
    services = config["services"]
except json.JSONDecodeError:
    sys.exit("无法解析 Compose 配置")
expected = {"mysql", "m1", "m2", "m3", "nginx"}
if stage == "test":
    expected.add("mailpit")
elif stage == "prod":
    mail = services["m3"]["environment"]
    if mail["MAIL_HOST"] == "smtp-sandbox":
        expected.add("smtp-sandbox")
        if str(mail["MAIL_PORT"]) != "1025" or mail["MAIL_USERNAME"] or mail["MAIL_PASSWORD"]:
            sys.exit("邮件沙箱须使用 1025 且不传真实凭据")
    elif not mail["MAIL_USERNAME"] or not mail["MAIL_PASSWORD"]:
        sys.exit("外部 SMTP 缺少凭据")
else:
    sys.exit("未知环境")
if set(services) != expected:
    sys.exit("服务列表不匹配")

if stage == "prod":
    revision = services["m1"]["image"].split(":")[-1]
    for name, service in services.items():
        image = "mailpit" if name == "smtp-sandbox" else name
        if service["image"] != f"campus/prod/{image}:{revision}" or not re.fullmatch("[0-9a-f]{40}", revision):
            sys.exit("生产镜像必须使用独立名称和相同提交号")
project = config["name"]
if project != "campus-" + stage and not re.fullmatch(r"campus-ci-[a-z0-9-]+", project):
    sys.exit("Compose 项目名与环境不符")
name = f"campus-{stage}-mysql-data"
database_mounts = [v for v in services["mysql"]["volumes"] if v["target"] == "/var/lib/mysql"]
if (len(database_mounts) != 1 or database_mounts[0].get("source") != name or
        config["volumes"][name].get("name") != f"{project}_{name}" or
        config["volumes"][name].get("external")):
    sys.exit("数据库卷必须归当前环境独占")
networks = config["networks"]
if (set(networks) != {"default"} or networks["default"].get("name") != project + "_default"
        or networks["default"].get("external")
        or any(s.get("network_mode") or set(s.get("networks", {})) != {"default"} for s in services.values())):
    sys.exit("容器必须使用当前项目独立网络")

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
if ports != [("nginx", "127.0.0.1", "80" if stage == "test" else "18090", 80)]:
    sys.exit("只允许通过服务器回环地址访问 nginx")
