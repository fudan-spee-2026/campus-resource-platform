#!/usr/bin/env bash
# 仅供 GitHub 托管 runner 使用。调用前根目录 ./mvnw verify 必须成功。
set -euo pipefail
[[ ${RUNNER_ENVIRONMENT:-} == github-hosted && ${GITHUB_SHA:-} =~ ^[0-9a-f]{40}$ ]] || exit 2
export RELEASE_SHA=$GITHUB_SHA
export COMPOSE_PROJECT_NAME="campus-ci-${GITHUB_RUN_ID:?}-${GITHUB_RUN_ATTEMPT:?}"
work=$(mktemp -d "${RUNNER_TEMP:?}/campus.XXXXXXXX")
mkdir -p "$work/deploy/"{bin,mysql,nginx} "$work/context"
# 白名单打包，排除环境文件、Git 数据、工作目录和本地开发凭据。
cp deploy/compose.{services,test,prod}.yml "$work/deploy/"
cp deploy/bin/{stack.sh,check-config.py,install.sh,deliver.sh} "$work/deploy/bin/"
cp deploy/mysql/init-server.sh "$work/deploy/mysql/"
cp deploy/nginx/nginx.conf "$work/deploy/nginx/"
echo "$RELEASE_SHA" > "$work/deploy/revision.txt"
for key in MYSQL_ROOT_PASSWORD M1_DB_PASSWORD M2_DB_PASSWORD M3_DB_PASSWORD JWT_SHARED_SECRET; do
    value=$(openssl rand -hex 32)
    echo "::add-mask::$value"
    export "$key=$value"
done
stack="$work/deploy/bin/stack.sh"
MAIL_HOST=unused.invalid MAIL_USERNAME=unused MAIL_PASSWORD="$(openssl rand -hex 32)" bash "$stack" prod /dev/null check
bash "$stack" test /dev/null check
if JWT_SHARED_SECRET=short bash "$stack" test /dev/null check 2>/dev/null; then exit 1; fi
if M2_DB_PASSWORD=$M1_DB_PASSWORD bash "$stack" test /dev/null check 2>/dev/null; then exit 1; fi

images=()
for module in m1-reservation m2-classroom m3-maintenance; do
    image="campus/${module%%-*}:$RELEASE_SHA"
    cp "services/$module"/target/*.jar "$work/context/app.jar"
    docker build --label "org.opencontainers.image.revision=$RELEASE_SHA" \
        -t "$image" -f deploy/Dockerfile.runtime "$work/context"
    images+=("$image")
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
bash "$stack" test /dev/null apply
bash deploy/bin/smoke.sh
# 全量重建应用，验证数据库复用及历史持久化。
compose up -d --no-build --force-recreate --no-deps m1 m2 m3 nginx
bash "$stack" test /dev/null apply
curl -fsS --max-time 10 -H 'X-User-Id: ci-a' http://127.0.0.1/api/m1/reservations |
    jq -e '.code == 0 and (.data | length == 1) and .data[0].status == 3' >/dev/null
if [[ ${PACKAGE_RELEASE:-false} == true ]]; then
    docker save -o "$work/images.tar" "${images[@]}"
    tar -C "$work" -czf "$RUNNER_TEMP/campus.tgz" deploy images.tar
    digest=$(sha256sum "$RUNNER_TEMP/campus.tgz" | cut -d' ' -f1)
    echo "digest=$digest" >> "$GITHUB_OUTPUT"
    echo "发布包 SHA-256 \`$digest\`" >> "$GITHUB_STEP_SUMMARY"
fi
