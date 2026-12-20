"""Use the private CI mailbox and API fixtures from backend_flow, never a shared mailbox."""
import datetime
import ipaddress
import json
import os
import time
import urllib.parse
import urllib.request

from backend_flow import call, login


def run():
    base = os.environ["TEST_MAILPIT"]
    uri = urllib.parse.urlsplit(base)
    if uri.scheme != "http" or not ipaddress.ip_address(uri.hostname).is_private:
        raise ValueError("Mailpit must be private")

    def mailbox(path):
        with urllib.request.urlopen(base + "/api/v1/" + path, timeout=5) as response:
            return json.load(response)

    admin, student = login("admin"), login("ci-b")
    room = call("m1/rooms", admin, dict(name="CI-Notice", building="CI", department="",
                openTime="08:00", closeTime="00:00"), expected=201)["id"]
    updated = call(f"m1/admin/rooms/{room}", admin, {"building": "CI updated", "openTime": "00:00"}, method="PATCH")
    assert updated["building"] == "CI updated" and updated["openTime"].startswith("00:00")
    seat = call(f"m1/admin/rooms/{room}/seats", admin, {"seats": [{"seatNo": "M1", "hasPower": True}]})[0]
    for key in ["remind.before-start-minutes", "checkin.pre-window-minutes"]:
        call("m1/admin/configs/" + key, admin, {"value": "180"}, method="PUT")
    start = datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=8))) + datetime.timedelta(hours=2)
    booking = call("m1/reservations", student, dict(seatId=seat["id"], date=start.date().isoformat(),
                   startHour=start.hour, endHour=start.hour + 1), expected=201)
    expected = [
        ("预约即将开始", "ci-b", "CI-Notice 座位 M1"),
        ("教室申请状态更新", "ci-a", "APPROVED"),
        ("教室申请状态更新", "ci-a", "REJECTED"),
        ("维修派单", "ci-worker", "派单信息已变更"),
    ]
    deadline = time.monotonic() + 100
    bodies = {}
    while True:
        messages = mailbox("messages")["messages"]
        for message in messages:
            mid = message["ID"]
            if mid not in bodies:
                bodies[mid] = mailbox("message/" + mid)["Text"]
        missing = []
        for subject, user, content in expected:
            hits = [m for m in messages if m["Subject"] == subject and content in bodies[m["ID"]]]
            if not hits:
                missing.append((subject, content))
                continue
            assert len(hits) == 1, ("duplicate", subject)
            assert [x["Address"] for x in hits[0]["To"]] == [user + "@example.invalid"], subject
        if not missing:
            break
        if time.monotonic() > deadline:
            raise AssertionError(("missing mail", missing))
        time.sleep(2)
    code = call(f"m1/rooms/{room}/checkin-code", admin)["code"]
    signed = call("m1/checkins", student, {"code": code})
    assert signed["status"] == 1 and signed["id"] == booking["id"]
    print("三模块邮件收件人、正文、去重及动态码签到通过")


if __name__ == "__main__":
    if not (os.getenv("COMPOSE_PROJECT_NAME", "").startswith("campus-ci-") or os.getenv("TEST_M1")):
        raise RuntimeError("Requires an isolated test stack")
    run()
