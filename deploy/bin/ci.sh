#!/usr/bin/env bash
# 仅供 GitHub 托管 runner 使用。调用前前端构建与测试、根目录 ./mvnw verify 必须成功。
set -euo pipefail
[[ ${RUNNER_ENVIRONMENT:-} == github-hosted && ${GITHUB_SHA:-} =~ ^[0-9a-f]{40}$ ]] || exit 2
export RELEASE_SHA=$GITHUB_SHA
export COMPOSE_PROJECT_NAME="campus-ci-${GITHUB_RUN_ID:?}-${GITHUB_RUN_ATTEMPT:?}"
work=$(mktemp -d "${RUNNER_TEMP:?}/campus.XXXXXXXX")
mkdir -p "$work/deploy/"{bin,mysql,nginx,web/assets} "$work/context"
# 白名单打包，排除环境文件、Git 数据、工作目录和本地开发凭据。
cp deploy/compose.{services,test,prod}.yml "$work/deploy/"
cp deploy/bin/{stack.sh,check-config.py,check-web.py,verify-release.py,install.sh} "$work/deploy/bin/"
cp deploy/mysql/init-server.sh "$work/deploy/mysql/"
cp deploy/nginx/nginx.conf "$work/deploy/nginx/"
cp frontend/dist/{index.html,mark.svg} "$work/deploy/web/"
cp frontend/dist/assets/*.{js,css} "$work/deploy/web/assets/"
echo "$RELEASE_SHA" > "$work/deploy/revision.txt"
python3 deploy/bin/migration-manifest.py > "$work/deploy/migrations.json"
for key in MYSQL_ROOT_PASSWORD M1_DB_PASSWORD M2_DB_PASSWORD M3_DB_PASSWORD JWT_SHARED_SECRET; do
    value=$(openssl rand -hex 32)
    echo "::add-mask::$value"
    export "$key=$value"
done
stack="$work/deploy/bin/stack.sh"
MAIL_HOST=unused.invalid MAIL_USERNAME=unused MAIL_PASSWORD="$(openssl rand -hex 32)" bash "$stack" prod /dev/null check
bash "$stack" test /dev/null check
COMPOSE_PROFILES=sandbox MAIL_HOST=smtp-sandbox MAIL_PORT=1025 bash "$stack" prod /dev/null check
if MAIL_HOST=unused.invalid bash "$stack" prod /dev/null check 2>/dev/null; then exit 1; fi
if JWT_SHARED_SECRET=short bash "$stack" test /dev/null check 2>/dev/null; then exit 1; fi
if M2_DB_PASSWORD=$M1_DB_PASSWORD bash "$stack" test /dev/null check 2>/dev/null; then exit 1; fi

for module in m1-reservation m2-classroom m3-maintenance; do
    image="campus/${module%%-*}:$RELEASE_SHA"
    cp "services/$module"/target/*.jar "$work/context/app.jar"
    docker build --label "org.opencontainers.image.revision=$RELEASE_SHA" \
        -t "$image" -f deploy/Dockerfile.runtime "$work/context"
done

compose() { docker compose --env-file /dev/null -f "$work/deploy/compose.test.yml" "$@"; }
cleanup() {
    if [[ $? != 0 ]]; then
        compose ps -a || true
        compose logs --tail=80 m1 m2 m3 nginx | sed '/generated security password/d' || true
    fi
    # 固定的临时项目名及托管执行器双重限制，不能对服务器卷执行清理。
    compose down --volumes --remove-orphans
}
trap cleanup EXIT
# 基础镜像也在 CI 获取。服务器禁止重新拉取，包括带 latest 标签的 MailPit。
compose pull mysql nginx mailpit
bash "$stack" test /dev/null apply
node frontend/tests/nginx.mjs
# 仅临时库使用随机管理员，走 M2 本身的初始化和登录逻辑。环境变量不写入交付包。
CAMPUS_ADMIN_PASSWORD=$(openssl rand -hex 20)
echo "::add-mask::$CAMPUS_ADMIN_PASSWORD"
export CAMPUS_ADMIN_PASSWORD
compose run --rm --no-deps -e CAMPUS_ADMIN_PASSWORD m2 --spring.main.web-application-type=none --campus.jobs=false
TEST_DAY=$(TZ=Asia/Shanghai date -d '+2 days' +%F)
export TEST_DAY
python3 services/tests/backend_flow.py
# 在 Linux 临时网络读取 Mailpit，不向公网或共享测试机发布邮件端口。
mail_ip=$(docker inspect --format '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$(compose ps -q mailpit)")
TEST_MAILPIT="http://$mail_ip:8025" python3 -B services/tests/mail_flow.py
node frontend/tests/live.mjs
bash deploy/bin/smoke.sh
# 全量重建应用，验证数据库复用及历史持久化。
compose up -d --no-build --force-recreate --no-deps m1 m2 m3 nginx
bash "$stack" test /dev/null apply
token=$(python3 -c 'from services.tests.backend_flow import login; print(login("ci-a"))')
curl -fsS --max-time 10 -H "Authorization: Bearer $token" http://127.0.0.1/api/m1/reservations |
    jq -e '.code == 0 and (.data | length == 1) and .data[0].status == 3' >/dev/null
# 课程生产使用独立的 Mailpit 实例，随同一镜像制品离线交付。
services=(m1 m2 m3 mysql nginx mailpit)
compose config --images "${services[@]}" > "$work/images.txt"
mapfile -t images < "$work/images.txt"
(( ${#images[@]} == ${#services[@]} ))
docker image inspect "${images[@]}" >/dev/null
if [[ ${PACKAGE_RELEASE:-false} == true ]]; then
    if [[ $GITHUB_REF == refs/tags/* ]]; then
        # 导出验收过的相同镜像 ID，用独立名称防止回退覆盖同机测试标签。
        images=()
        for service in "${services[@]}"; do
            source_image=$(compose config --format json | jq -er --arg name "$service" '.services[$name].image')
            target="campus/prod/$service:$RELEASE_SHA"
            docker tag "$source_image" "$target"
            images+=("$target")
        done
    fi
    docker save -o "$work/images.tar" "${images[@]}"
    tar -C "$work" -czf "$RUNNER_TEMP/campus.tgz" deploy images.tar
    digest=$(sha256sum "$RUNNER_TEMP/campus.tgz" | cut -d' ' -f1)
    echo "digest=$digest" >> "$GITHUB_OUTPUT"
    echo "发布包 SHA-256 \`$digest\`" >> "$GITHUB_STEP_SUMMARY"
fi
