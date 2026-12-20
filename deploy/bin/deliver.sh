#!/usr/bin/env bash
# 仅从受保护的 GitHub Environment 读取 SSH 凭据。目标机复核摘要后再解包。
set -euo pipefail
stage=${1:?}
[[ $stage == test || $stage == prod ]] || exit 2
[[ $GITHUB_SHA =~ ^[a-f0-9]{40}$ && $DIGEST =~ ^[a-f0-9]{64}$ ]] || exit 2
[[ $DEPLOY_HOST =~ ^[a-zA-Z0-9][a-zA-Z0-9.-]*$ && $DEPLOY_USER =~ ^[a-z_][a-z0-9_-]*$ ]] ||
    { echo "缺少有效的部署主机或账号" >&2; exit 1; }
port=${DEPLOY_PORT:-22}
[[ $port =~ ^[1-9][0-9]{0,4}$ && $port -le 65535 ]] || exit 2
umask 077
keys=$(mktemp -d)
trap 'rm -f "$keys/key" "$keys/known_hosts"; rmdir "$keys"' EXIT
printf '%s\n' "${DEPLOY_SSH_KEY:?缺少专用 SSH 密钥}" >"$keys/key"
printf '%s\n' "${DEPLOY_KNOWN_HOSTS:?缺少已核验的主机公钥}" >"$keys/known_hosts"
unset DEPLOY_SSH_KEY DEPLOY_KNOWN_HOSTS
remote=$(cat <<'REMOTE'
set -eu
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
cd "$work"
cat >campus.tgz
echo "$3  campus.tgz" | sha256sum -c -
umask 022
tar -xzf campus.tgz
GITHUB_SHA="$2" bash deploy/bin/install.sh "$1"
REMOTE
)
# 用远端 shell 的位置参数传入已校验的环境名、提交号及摘要，标准输入只传发布包。
ssh -T -i "$keys/key" -p "$port" -o BatchMode=yes -o IdentitiesOnly=yes \
    -o ConnectTimeout=15 -o StrictHostKeyChecking=yes -o UserKnownHostsFile="$keys/known_hosts" \
    "$DEPLOY_USER@$DEPLOY_HOST" "set -- $stage $GITHUB_SHA $DIGEST; $remote" <campus.tgz
echo "已部署 $stage · $GITHUB_REF_NAME · $GITHUB_SHA" >> "$GITHUB_STEP_SUMMARY"
