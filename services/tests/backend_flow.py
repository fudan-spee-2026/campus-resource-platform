"""Exercise the three services in an isolated CI database. No third-party Python packages."""
import datetime
import json
import os
import time
import urllib.error
import urllib.request

password = os.environ["CAMPUS_ADMIN_PASSWORD"]
day = os.environ.get("TEST_DAY") or (datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=8))) +
       datetime.timedelta(days=2)).date().isoformat()


def call(path, token="", body=None, method=None, expected=200, key=None):
    service, route = path.split("/", 1)
    url = os.getenv("TEST_" + service.upper(), "http://127.0.0.1/api/" + service)
    if not url.startswith("http://127.0.0.1"):
        raise ValueError("Only an isolated loopback test stack is supported")
    headers = {"Content-Type": "application/json", "X-User-Id": "forged"}
    if token:
        headers["Authorization"] = "Bearer " + token
    if key:
        headers["Idempotency-Key"] = key
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url + "/" + route, data, headers, method=method)
    try:
        result = urllib.request.urlopen(req, timeout=15)
    except urllib.error.HTTPError as error:
        result = error
    if result.status != expected:
        raise AssertionError(f"{path} returned {result.status}, expected {expected}")
    if expected >= 400:
        return None
    envelope = json.load(result)
    assert envelope["code"] == 0, path
    return envelope.get("data")


def login(name):
    response = call("m2/auth/login", body={"username": name, "password": password})
    assert response["identity"]["user"]["username"] == name
    return response["accessToken"]


def run():
    call("m1/reservations", expected=401)
    call("m2/auth/login", body={"username": "admin", "password": "wrong"}, expected=401)
    admin = login("admin")
    roles = {r["code"]: r["id"] for r in call("m2/roles", admin)}

    def create(name, *grants):
        user = call("m2/users", admin, {"username": name, "password": password, "displayName": name,
                                      "email": name+"@example.invalid", "departmentCode": "SPEE"})
        assert "password" not in str(user).lower()
        call(f"m2/users/{user['id']}/roles", admin, {"roleIds": [roles[g] for g in grants]}, "PUT")
        return login(name), user["id"]

    student, _ = create("ci-a", "APPLICANT", "STUDENT")
    create("ci-b", "STUDENT")
    create("ci-web", "STUDENT")
    first, _ = create("ci-first", "DEPT_APPROVER")
    second, _ = create("ci-second", "CAMPUS_APPROVER")
    worker, worker_id = create("ci-worker", "MAINTAINER")
    call("m2/users", student, expected=403)
    call("m2/internal/spaces", admin, expected=403)
    rooms = {r["name"]: r["id"] for r in call("m1/rooms", student)}
    assert "文科图书馆302" not in rooms
    call("m1/admin/rooms", expected=401)
    for path in ["m1/admin/rooms", "m1/admin/configs", "m1/stats/rooms", "m1/admin/rooms/1/seats"]:
        call(path, student, expected=403)
    call("m1/integration/rooms/block", admin, {}, expected=403)
    room = rooms["HGX206"]
    seats = f"m1/rooms/{room}/seats"
    seat_map = seats + f"?date={day}&startHour=10&endHour=11&includeUnavailable=true"
    baseline = call(seats, student)
    assert len(baseline) == 2

    def check_map(reason):
        rows = call(seat_map, student)
        assert [r["id"] for r in rows] == [r["id"] for r in baseline]
        assert all(r.get("unavailableReason") == reason for r in rows)

    assert any(w["id"] == worker_id for w in call("m3/maintenance/assignees", admin))
    report = {"roomId": room, "description": "照明故障", "clientRequestId": "flow-1"}
    order = call("m3/work-orders", student, report)
    assert call("m3/work-orders", student, report)["id"] == order["id"]
    path = "m3/work-orders/" + order["id"]
    call(path + "/assignment", admin, {"assigneeId": worker_id, "expectedVersion": 0})
    call(path + "/start", worker, {"expectedVersion": 1})
    assert not call(seats, student)
    check_map("MAINTENANCE")
    call(path + "/completion", worker, {"expectedVersion": 2, "completionSummary": "已更换灯具"})
    call(path + "/acceptance", student, {"expectedVersion": 3, "decision": "REJECT", "reason": "仍不亮"})
    assert not call(seats, student)
    check_map("MAINTENANCE")
    call(path + "/completion", worker, {"expectedVersion": 4, "completionSummary": "已复修"})
    call(path + "/acceptance", worker, {"expectedVersion": 5, "decision": "ACCEPT"}, expected=403)
    call(path + "/acceptance", admin, {"expectedVersion": 5, "decision": "ACCEPT"})
    assert len(call(seats, student)) == 2
    check_map(None)
    call(path + "/evaluation", student, {"expectedVersion": 6, "rating": 5})
    call(path + "/evaluation", student, {"expectedVersion": 7, "rating": 1}, expected=409)
    assert call(path, student)["order"]["rating"] == 5
    print("登录、角色、维修下架、驳回返工、恢复与一次评价通过")

    slot = {"roomId": room, "date": day, "startHour": 10, "endHour": 12, "purpose": "研讨课"}
    call("m2/applications", student, dict(slot, startHour=10.5), key="fractional", expected=400)
    rejected = call("m2/applications", student, dict(slot, startHour=9, endHour=10), key="flow-reject")
    review = "m2/applications/" + rejected["id"]
    assert call(review + "/reject", first, {"expectedVersion": 0, "comment": "调整时间"})["status"] == "REJECTED"
    call(review + "/approve", first, {"expectedVersion": 1}, expected=409)
    assert len(call(seats + f"?date={day}&startHour=9&endHour=10", student)) == 2
    app = call("m2/applications", student, slot, key="flow-apply")
    assert call("m2/applications", student, slot, key="flow-apply")["id"] == app["id"]
    call("m2/applications", student, dict(slot, purpose="其他"), key="flow-apply", expected=409)
    approve = "m2/applications/" + app["id"] + "/approve"
    call(approve, second, {"expectedVersion": 0}, expected=403)
    assert call(approve, first, {"expectedVersion": 0})["status"] == "PENDING_L2"
    call(approve, first, {"expectedVersion": 0}, expected=409)
    assert call(approve, second, {"expectedVersion": 1})["status"] == "CONFIRMING"
    for _ in range(30):
        if call("m2/applications/mine", student)["records"][0]["status"] == "APPROVED":
            break
        time.sleep(1)
    else:
        raise AssertionError("未收到整室占用回执")
    assert not call(seats + f"?date={day}&startHour=10&endHour=11", student)
    check_map("ROOM_BLOCKED")
    assert len(call(seats + f"?date={day}&startHour=12&endHour=13", student)) == 2
    assert len(call("m2/applications/" + app["id"] + "/history", student)) == 4
    cancel = "m2/applications/" + app["id"] + "/cancel"
    call(cancel, second, {"expectedVersion": 3}, expected=404)
    call(cancel, student, {"expectedVersion": 2}, expected=409)
    check_map("ROOM_BLOCKED")
    print("幂等申请、越权拒绝、两级审批、整室占用与相邻时段通过")


if __name__ == "__main__":
    if not (os.getenv("COMPOSE_PROJECT_NAME", "").startswith("campus-ci-") or os.getenv("TEST_M1")):
        raise RuntimeError("Requires an isolated test stack")
    run()
