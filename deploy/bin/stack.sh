#!/usr/bin/env bash
# 在 CI 空库和服务器上共用。CI 之外仅进行只读验收。
set -euo pipefail
cd "$(dirname "$0")/.."
stage=${1:?test 或 prod}
[[ $stage == test || $stage == prod ]] || exit 2
[[ ${RELEASE_SHA:-} =~ ^[0-9a-f]{40}$ && $(cat revision.txt) == "$RELEASE_SHA" ]] || exit 2
env_file=${2:?缺少环境文件路径}
port=80
prefix=campus
if [[ $stage == prod ]]; then
    port=18090
    prefix=campus/prod
fi
base=http://127.0.0.1:$port
compose() {
    docker compose --env-file "$env_file" -f "compose.$stage.yml" "$@"
}

compose config --format json | python3 bin/check-config.py "$stage"
case ${3:-} in
    check) exit 0 ;;
    apply) ;;
    *) echo '指定 check 或 apply' >&2; exit 2 ;;
esac

for app in m1 m2 m3; do
    image="$prefix/$app:$RELEASE_SHA"
    revision=$(docker image inspect -f '{{index .Config.Labels "org.opencontainers.image.revision"}}' "$image")
    [[ $revision == "$RELEASE_SHA" ]] || { echo "镜像版本不匹配 $app" >&2; exit 1; }
done

compose up -d --no-build --pull never --wait --wait-timeout 210
for app in m1 m2 m3; do
    running=$(docker inspect -f '{{.Image}}' "$(compose ps -q "$app")")
    [[ $running == "$(docker image inspect -f '{{.Id}}' "$prefix/$app:$RELEASE_SHA")" ]] ||
        { echo "$app 实际容器与制品不一致" >&2; exit 1; }
done
# 服务更新后强制刷新 nginx 的上游 DNS，包括重跑同一版本时。
compose exec -T nginx nginx -t
compose exec -T nginx nginx -s reload

# 401 只验证未授权访问，登录与业务行为由 CI 在隔离环境单独验证。
status() {
    curl -s -H 'Accept: application/json' -o /dev/null -w '%{http_code}' --max-time 4 "$base$1"
}
ready() {
    [[ $(curl -fsS --max-time 4 "$base/revision.txt") == "$RELEASE_SHA" ]] &&
    [[ $(status /api/m1/admin/rooms) == 401 ]] &&
    [[ $(status /api/m1/integration/rooms/block) == 403 ]] &&
    [[ $(status /api/m2/v3/api-docs) == 401 ]] &&
    [[ $(status /api/m3/v3/api-docs) == 401 ]] &&
    [[ $(status /api/auth/login) == 401 ]] &&
    curl -fsS --max-time 4 "$base/api/m1/rooms" |
        jq -e '.code == 0 and (.data | type == "array")' >/dev/null
}
deadline=$((SECONDS + 180))
until ready; do
    if ((SECONDS >= deadline)); then
        for path in /revision.txt /api/m1/rooms /api/m1/admin/rooms /api/m2/v3/api-docs /api/m3/v3/api-docs /api/auth/login; do
            echo "$path HTTP $(status "$path")" >&2
        done
        echo "网关或应用未就绪" >&2
        compose ps
        exit 1
    fi
    sleep 3
done

python3 bin/check-web.py "$port"

# 用每个应用自己的账号检查本库的 Flyway 成功记录和其他库的不可见性。
compose exec -T mysql bash -se <<'MYSQL'
set -euo pipefail
for module in m1 m2 m3; do
    var="${module^^}_DB_PASSWORD"
    export MYSQL_PWD="${!var}"
    query() { mysql --protocol=tcp -h127.0.0.1 -u "campus_$module" -D "campus_$module" -Nse "$1"; }
    version=$(query 'SELECT version FROM flyway_schema_history WHERE success=1 AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1')
    [[ -n $version && $(query 'SELECT COUNT(*) FROM flyway_schema_history WHERE success=0') == 0 ]]
    visible=$(query "SELECT schema_name FROM information_schema.schemata WHERE schema_name IN ('campus_m1','campus_m2','campus_m3')")
    [[ $visible == "campus_$module" ]] || { echo "$module 数据库隔离异常" >&2; exit 1; }
    echo "$module Flyway V$version"
done
MYSQL
echo "通过只读检查 $stage $RELEASE_SHA"
