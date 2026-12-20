#!/usr/bin/env bash
# 在已核验摘要的解包目录执行。持久化挂载文件，避免传输目录清理后容器无法重启。
set -euo pipefail
stage=${1:?}
[[ $stage == test || $stage == prod ]] || exit 2
[[ ${GITHUB_SHA:-} =~ ^[0-9a-f]{40}$ && $(cat deploy/revision.txt) == "$GITHUB_SHA" ]] || exit 2
export RELEASE_SHA=$GITHUB_SHA
export COMPOSE_PROJECT_NAME=campus-$stage
env_file=/etc/campus/$stage.env
root=/opt/campus/$stage
[[ -r $env_file && -w $root ]] || { echo "缺少环境文件或发布目录 $stage" >&2; exit 1; }
[[ $(stat -c %a "$env_file") =~ ^[46]00$ ]] || { echo '环境文件需设置 400 或 600 权限' >&2; exit 1; }
exec 9>"$root/deploy.lock"
flock -n 9 || { echo "部署进行中" >&2; exit 1; }
bash deploy/bin/stack.sh "$stage" "$env_file" check
docker load -i images.tar
release=$(mktemp -d "$root/$GITHUB_SHA.XXXXXXXX")
cp -R deploy/. "$release/"
# Docker 以非 root 用户执行初始化和读取版本文件。
chmod 755 "$release/mysql/init-server.sh"
chmod 644 "$release/nginx/nginx.conf" "$release/revision.txt"
# SSH 传输进程使用严格 umask，确保 nginx 的工作进程仍能读取公开资源。
chmod 755 "$release/web" "$release/web/assets"
chmod 644 "$release/web/"{index.html,mark.svg} "$release/web/assets/"*
bash "$release/bin/stack.sh" "$stage" "$env_file" apply
ln -s "$release" "$release.next"
mv -Tf "$release.next" "$root/current"
echo "已部署 $stage · $GITHUB_SHA"
