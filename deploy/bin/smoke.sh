#!/usr/bin/env bash
# 仅在 GitHub 托管执行器的临时空库中执行写入，绝不在组员共享环境占座。
set -euo pipefail
[[ ${RUNNER_ENVIRONMENT:-} == github-hosted && ${COMPOSE_PROJECT_NAME:-} == campus-ci-* ]] || exit 2
base=http://127.0.0.1/api/m1
a=$(python3 -c 'from services.tests.backend_flow import login; print(login("ci-a"))')
b=$(python3 -c 'from services.tests.backend_flow import login; print(login("ci-b"))')
response=$(mktemp)
trap 'rm -f "$response"' EXIT
request() {
    local expected=$1 method=$2 route=$3 user=$4 actual
    local token=$a
    if [[ $user == ci-b ]]; then token=$b; fi
    shift 4
    actual=$(curl -sS --max-time 10 -o "$response" -w '%{http_code}' -X "$method" \
        -H "Authorization: Bearer $token" -H 'Content-Type: application/json' "$@" "$base$route")
    [[ $actual == "$expected" ]] || { echo "$method $route HTTP $actual (expected $expected)" >&2; exit 1; }
    if [[ $actual == 2* ]]; then jq -e '.code == 0' "$response" >/dev/null; fi
}
request 200 GET /rooms ci-a
room=$(jq -er '[.data[] | select(.name=="HGX204")] | select(length==1) | .[0].id' "$response")
request 200 GET "/rooms/$room/seats?hasPower=true" ci-a
seat=$(jq -er '.data[] | select(.seatNo=="001" and .hasPower==true) | .id' "$response")
day=$(TZ=Asia/Shanghai date -d tomorrow +%F)
body=$(jq -nc --argjson seat "$seat" --arg date "$day" '{seatId:$seat,date:$date,startHour:10,endHour:11}')
request 201 POST /reservations ci-a -d "$body"
id=$(jq -er '.data | select(.status==0) | .id' "$response")
request 409 POST /reservations ci-b -d "$body"
jq -e '.code == 40901' "$response" >/dev/null
request 404 GET "/reservations/$id" ci-b
request 200 DELETE "/reservations/$id" ci-a
jq -e '.data.status == 3 and .data.cancelReason == "USER"' "$response" >/dev/null
request 201 POST /reservations ci-b -d "$body"
request 200 GET /reservations ci-a
jq -e --argjson id "$id" 'any(.data[]; .id==$id and .status==3)' "$response" >/dev/null
echo "预约、冲突、归属、取消、释放再约和历史查询通过"
