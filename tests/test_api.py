"""REST API 테스트."""

from __future__ import annotations

from app.repositories import devices as device_repo


def test_health(client):
    body = client.get("/api/health").json()
    assert body["ok"] in (True, False)
    assert "server_time" in body


def test_dashboard_snapshot_shape(client):
    body = client.get("/api/dashboard").json()

    assert body["site"]["name"] == "다온정보기술 사무실"
    assert body["user"]["username"] == "evk0402"
    assert body["summary"] == {
        "houses": 1, "sensors": 8, "automations": 7, "schedules": 19, "devices": 5
    }
    assert len(body["quick_controls"]) == 4
    assert [item["name"] for item in body["sensors"]["external"]] == ["외부온도", "외부습도", "감우"]
    assert body["sensors"]["internal"][0]["house_name"] == "1동"
    assert body["automations"][0]["condition_text"] == "감우 = 비안옴 | 온도1 > 30"
    assert body["schedules"][0]["schedule_label"] == "매일 10:55"
    assert set(body["today"]) >= {"avg_temperature", "avg_humidity", "precipitation_label"}


def test_manual_control_and_log(client, db):
    response = client.post("/api/devices/1/control", json={"action": "open"})
    assert response.status_code == 200
    assert response.json()["next_state_label"] == "열림"
    assert device_repo.get_device(db, 1)["state"] == "open"

    logs = client.get("/api/logs?limit=5").json()["items"]
    assert logs[0]["actor"] == "evk0402"


def test_control_rejects_wrong_kind(client):
    response = client.post("/api/devices/1/control", json={"action": "on"})
    assert response.status_code == 400
    assert "열림/닫힘" in response.json()["detail"]


def test_toggle_device(client):
    first = client.post("/api/devices/4/toggle").json()
    second = client.post("/api/devices/4/toggle").json()
    assert (first["next_state"], second["next_state"]) == ("open", "closed")


def test_enable_disable_automation(client):
    response = client.patch("/api/automations/1/enabled", json={"enabled": False})
    assert response.status_code == 200

    rules = client.get("/api/automations").json()["items"]
    assert rules[0]["enabled"] is False
    assert client.patch("/api/automations/999/enabled", json={"enabled": True}).status_code == 404


def test_create_automation_with_conditions(client):
    payload = {
        "house_id": 1,
        "device_id": 4,
        "name": "선풍기 야간정지",
        "action": "close",
        "logic_op": "AND",
        "conditions": [{"sensor_id": 4, "operator": "<", "value_num": 15}],
    }
    created = client.post("/api/automations", json=payload).json()
    assert created["name"] == "선풍기 야간정지"
    assert len(created["conditions"]) == 1
    assert client.get("/api/dashboard").json()["summary"]["automations"] == 8


def test_create_schedule_validation(client):
    bad = client.post("/api/schedules", json={
        "house_id": 1, "device_id": 1, "name": "잘못된 일정", "action": "open",
        "run_time": "09:00", "schedule_type": "weekly",
    })
    assert bad.status_code == 400

    good = client.post("/api/schedules", json={
        "house_id": 1, "device_id": 1, "name": "주말 조명", "action": "open",
        "run_time": "09:00", "schedule_type": "weekly", "days_of_week": "5,6",
    })
    assert good.status_code == 201
    assert good.json()["schedule_label"] == "토,일 09:00"


def test_delete_schedule(client):
    assert client.delete("/api/schedules/19").status_code == 204
    assert client.delete("/api/schedules/19").status_code == 404


def test_sensor_readings_endpoint(client, reading):
    reading("EXT_TEMP", 21.5)
    reading("EXT_TEMP", 22.5)
    body = client.get("/api/sensors/1/readings?range=6h").json()

    assert body["sensor"]["name"] == "외부온도"
    assert body["stats"]["samples"] == 2
    assert body["points"]
    assert client.get("/api/sensors/999/readings").status_code == 404


def test_alarm_ack_flow(client, reading):
    reading("H1_TEMP1", 40.0)
    client.post("/api/engine/tick")

    alarms = client.get("/api/alarms").json()
    assert alarms["unacknowledged"] >= 1

    client.post("/api/alarms/ack-all")
    assert client.get("/api/alarms").json()["unacknowledged"] == 0


def test_login(client):
    ok = client.post("/api/auth/login", json={"username": "evk0402", "password": "smartfarm"})
    assert ok.status_code == 200
    assert ok.json()["role"] == "admin"

    bad = client.post("/api/auth/login", json={"username": "evk0402", "password": "wrong"})
    assert bad.status_code == 401


def test_index_page_served(client):
    response = client.get("/")
    assert response.status_code == 200
    assert "팜톡 관제 시스템" in response.text


def test_browser_checks_for_a_new_version_of_the_page(client):
    """업그레이드한 뒤에도 브라우저가 저장해 둔 이전 화면을 쓰면 로그인과 제어를 할 수 없다."""
    for path in ("/", "/static/js/dashboard.js"):
        response = client.get(path)
        assert response.headers["cache-control"] == "no-cache", path
        again = client.get(path, headers={"If-None-Match": response.headers["etag"]})
        assert again.headers["cache-control"] == "no-cache", path
