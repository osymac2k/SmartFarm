"""로그인과 제어 권한, 잘못된 등록 요청."""

from __future__ import annotations

import sqlite3

import pytest

from app import auth
from app.config import Settings
from app.repositories import automation as rule_repo
from app.repositories import schedules as schedule_repo
from app.repositories import sessions as session_repo
from app.security import hash_password

LOGIN = {"username": "evk0402", "password": "smartfarm"}


def test_every_state_changing_route_requires_login(anonymous):
    """새 엔드포인트를 추가할 때 로그인 검사를 빠뜨리면 실패한다."""
    checked = 0
    for path, methods in anonymous.app.openapi()["paths"].items():
        for method in methods:
            if method == "get" or path.startswith("/api/auth/"):
                continue
            url = path
            for name in ("device_id", "rule_id", "schedule_id", "alarm_id"):
                url = url.replace("{%s}" % name, "1")
            assert anonymous.request(method, url, json={}).status_code == 401, f"{method} {path}"
            checked += 1
    assert checked >= 12


def test_form_post_from_another_site_cannot_control(anonymous, db):
    response = anonymous.post("/api/devices/4/toggle", data={"actor": "evk0402"}, headers={"Origin": "http://evil.example"})
    assert response.status_code == 401
    assert db.scalar("SELECT state FROM device WHERE id = 4") == "closed"


def test_actor_is_the_logged_in_user(client):
    client.post("/api/devices/4/toggle?actor=someone-else")
    assert client.get("/api/logs").json()["items"][0]["actor"] == "evk0402"
    assert client.get("/api/dashboard").json()["user"]["role"] == "admin"


def test_viewing_works_without_login(anonymous):
    body = anonymous.get("/api/dashboard").json()
    assert body["user"] is None and body["summary"]["sensors"] == 8


@pytest.mark.parametrize(("role", "status"), [("viewer", 403), ("operator", 200), ("admin", 200)])
def test_role_decides_who_can_control(client, db, role, status):
    db.execute("UPDATE app_user SET role = ?", (role,))
    assert client.post("/api/devices/4/toggle").status_code == status


def test_logout_and_expiry_and_password_change_end_the_session(client, db):
    assert client.get("/api/auth/me").json()["username"] == "evk0402"
    db.execute("UPDATE auth_session SET expires_at = '2020-01-01T00:00:00Z'")
    assert client.get("/api/auth/me").status_code == 401

    def login():
        client.headers["Authorization"] = "Bearer " + client.post("/api/auth/login", json=LOGIN).json()["token"]

    login()
    assert client.post("/api/auth/logout").status_code == 204
    assert client.post("/api/devices/4/toggle").status_code == 401

    login()
    session_repo.set_password(db, 1, hash_password("new-password"))
    assert client.post("/api/devices/4/toggle").status_code == 401
    assert client.post("/api/auth/login", json=LOGIN).status_code == 401
    assert auth.demo_password_users(db) == []


def test_login_with_the_old_password_does_not_outlive_a_password_change(anonymous, db, monkeypatch):
    """비밀번호를 확인하는 도중에 비밀번호가 바뀐 경우."""
    verify = auth.verify_password

    def change_meanwhile(password, stored):
        valid = verify(password, stored)
        session_repo.set_password(db, 1, hash_password("new-password"))
        return valid

    monkeypatch.setattr(auth, "verify_password", change_meanwhile)
    assert anonymous.post("/api/auth/login", json=LOGIN).status_code == 401
    assert db.query("SELECT * FROM auth_session") == []


def test_token_is_not_stored_in_plain_text(anonymous, db):
    token = anonymous.post("/api/auth/login", json=LOGIN).json()["token"]
    assert token not in str(db.query("SELECT * FROM auth_session"))


def test_repeated_failures_are_throttled(anonymous):
    wrong = {"username": "evk0402", "password": "wrong"}
    assert [anonymous.post("/api/auth/login", json=wrong).status_code for _ in range(6)] == [401] * 5 + [429]
    assert anonymous.post("/api/auth/login", json=LOGIN).status_code == 429
    # 보낸 쪽이 꾸밀 수 있는 헤더로는 제한을 피할 수 없다
    assert anonymous.post("/api/auth/login", json=wrong, headers={"X-Forwarded-For": "1.2.3.4"}).status_code == 429


def test_successful_login_clears_earlier_failures(anonymous):
    wrong = {"username": "evk0402", "password": "wrong"}
    for _ in range(2):
        assert [anonymous.post("/api/auth/login", json=wrong).status_code for _ in range(4)] == [401] * 4
        assert anonymous.post("/api/auth/login", json=LOGIN).status_code == 200


def test_throttle_counts_parallel_attempts_and_expires():
    throttle, key = auth.LoginThrottle(), ("host", "user")
    assert [throttle.try_acquire(key, 100.0) for _ in range(6)] == [True] * 5 + [False]
    assert throttle.try_acquire(key, 100.0 + auth.LOCK_SECONDS)
    throttle.reset(key)
    assert all(throttle.try_acquire(key, 200.0) for _ in range(5))


def test_server_listens_on_this_computer_only_by_default():
    assert Settings.host == "127.0.0.1"


# -- 거부된 등록 요청은 아무것도 남기지 않는다 ------------------------------------
RULE = {"house_id": 1, "device_id": 4, "name": "환기", "action": "open"}
HOT = {"sensor_id": 4, "operator": ">", "value_num": 28}


@pytest.mark.parametrize(
    "change",
    [
        {"conditions": [HOT, {"sensor_id": 99, "operator": ">", "value_num": 80}]},
        {"conditions": [HOT], "house_id": 9},
        {"conditions": [HOT], "device_id": 99},
        {"conditions": [HOT], "action": "on"},
        {"conditions": [HOT], "logic_op": "XOR"},
        {"conditions": []},
        {},
        {"conditions": [{"sensor_id": 4, "operator": ">"}]},
        {"conditions": [{"sensor_id": 4, "operator": "=", "value_text": "비안옴"}]},
        {"conditions": [{"sensor_id": 3, "operator": ">", "value_num": 0}]},
        {"conditions": [{"sensor_id": 3, "operator": "=", "value_text": "맑음"}]},
        {"conditions": [{"sensor_id": 3, "operator": "=", "value_num": 0.5}]},
    ],
)
def test_rejected_automation_is_not_saved(client, db, change):
    response = client.post("/api/automations", json={**RULE, **change})
    assert response.status_code == 400 and isinstance(response.json()["detail"], str)
    assert rule_repo.count_rules(db) == 7


SCHEDULE = {"house_id": 1, "device_id": 5, "name": "관수", "action": "on", "run_time": "09:00"}


@pytest.mark.parametrize(
    "change",
    [
        {"schedule_type": "once", "run_date": "2026-02-30"},
        {"schedule_type": "once", "run_date": "0001-01-01"},
        {"schedule_type": "once"},
        {"schedule_type": "weekly"},
        {"run_time": "24:00"},
        {"house_id": 9},
        {"action": "open"},
        {"action": "stop", "duration_min": 10},
        {"duration_min": 0},
    ],
)
def test_rejected_schedule_is_not_saved(client, db, change):
    response = client.post("/api/schedules", json={**SCHEDULE, **change})
    assert response.status_code == 400 and isinstance(response.json()["detail"], str)
    assert schedule_repo.count_schedules(db) == 19


def test_rule_and_conditions_are_saved_together(db):
    broken = {"sensor_id": 99, "operator": ">", "value_num": 1}
    with pytest.raises(sqlite3.IntegrityError):
        rule_repo.create_rule(db, 1, 4, "환기", "open", conditions=[HOT, broken])
    assert rule_repo.count_rules(db) == 7


def test_device_in_another_house_is_rejected(client, db):
    db.execute("INSERT INTO house (id, site_id, name) VALUES (2, 1, '2동')")
    assert client.post("/api/schedules", json={**SCHEDULE, "house_id": 2}).status_code == 400


def test_blank_value_text_means_not_given(client):
    condition = {"sensor_id": 4, "operator": ">", "value_num": 20, "value_text": ""}
    created = client.post("/api/automations", json={**RULE, "conditions": [condition]})
    assert created.status_code == 201 and created.json()["conditions"][0]["value_text"] is None


@pytest.mark.parametrize("run_date", ["2026-02-30", "9999-12-31"])
def test_dashboard_survives_broken_schedule_row(client, db, run_date):
    db.execute("UPDATE site SET timezone = 'America/New_York'")
    db.execute(
        "UPDATE schedule_rule SET schedule_type = 'once', run_time = '20:00', run_date = ? WHERE id = 1", (run_date,)
    )
    assert client.get("/api/dashboard").json()["schedules"][0]["next_run_at"] is None
    assert client.post("/api/engine/tick").status_code == 200
