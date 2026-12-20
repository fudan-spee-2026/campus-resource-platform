#!/usr/bin/env bash
# 白名单 Mac 专用。只接受固定仓库当前 main 的 CI 发布包。
set -euo pipefail
case ${1:-} in
    --check|--apply) ;;
    *) echo '用法: bash deploy/bin/deploy-test-mac.sh --check|--apply' >&2; exit 2 ;;
esac

repo=fudan-spee-2026/campus-resource-platform
api() { gh api --hostname github.com "repos/$repo/$1"; }
sha=$(api commits/main | jq -er .sha)
[[ $sha =~ ^[0-9a-f]{40}$ ]] || exit 1
run=$(api "actions/workflows/ci.yml/runs?branch=main&head_sha=$sha&per_page=10" |
    jq -er --arg repo "$repo" --arg sha "$sha" '
      [.workflow_runs[] | select(.head_repository.full_name==$repo and .head_branch=="main"
        and .head_sha==$sha and (.event=="push" or .event=="workflow_dispatch"))][0].id // empty')
api "actions/runs/$run/jobs" | jq -e '
    any(.jobs[]; .name=="构建与测试" and .conclusion=="success") and
    any(.jobs[]; .name=="测试环境" and (.conclusion=="skipped" or .conclusion=="failure"))
' >/dev/null || { echo "请确认运行 $run 已通过整栈检查且无需等待自动部署" >&2; exit 1; }
artifact=$(api "actions/runs/$run/artifacts" | jq -er --arg sha "$sha" --arg run "$run" '
    [.artifacts[] | select(.expired==false and .workflow_run.head_sha==$sha
       and (.name | test("^campus-"+$run+"-[0-9]+$")))] | max_by(.id) // empty') ||
    { echo '缺少有效发布包，请在 main 重新运行 CI' >&2; exit 1; }
id=$(jq -er .id <<<"$artifact")
digest=$(jq -er '.digest | ltrimstr("sha256:")' <<<"$artifact")
[[ $id =~ ^[0-9]+$ && $digest =~ ^[0-9a-f]{64}$ ]] || exit 1
connect() { ssh -T -o BatchMode=yes -o StrictHostKeyChecking=yes -o ConnectTimeout=15 campus "$@"; }
echo "main $sha · 运行 $run · 制品 $id"
connect 'runuser -u campus-deploy -- bash -ec "test -r /etc/campus/test.env && test -w /opt/campus/test && docker info >/dev/null && command -v unzip >/dev/null"'
if [[ $1 == --check ]]; then echo '只读检查通过，尚未部署'; exit 0; fi

# 只传输归档。以普通部署用户解包，重新核对 main，避免传输过程中版本过期。
remote=$(cat <<'REMOTE'
set -euo pipefail
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
cd "$work"
cat >release.zip
echo "$1  release.zip" | sha256sum -c -
umask 022
unzip -p release.zip campus.tgz | tar -xzf -
latest=$(curl -fsS --max-time 20 https://api.github.com/repos/fudan-spee-2026/campus-resource-platform/commits/main | jq -er .sha)
[[ $latest == "$2" ]] || { echo 'main 已更新，取消发布' >&2; exit 1; }
GITHUB_SHA="$2" bash deploy/bin/install.sh test
REMOTE
)
# 将脚本作为命令参数，标准输入留给二进制制品。
printf -v command 'runuser -u campus-deploy -- bash -c %q -- %s %s' "$remote" "$digest" "$sha"
api "actions/artifacts/$id/zip" | connect "$command"
[[ $(connect 'curl -fsS --max-time 10 http://127.0.0.1/revision.txt') == "$sha" ]]
echo "测试网关版本已验证 $sha"
