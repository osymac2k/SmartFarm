"""제어 엔진 루프, 표준시, 명령행 도구."""

from __future__ import annotations

import json
import threading
import time
from dataclasses import replace
from datetime import datetime, timedelta, timezone

import pytest

from app import cli
from app.config import settings
from app.db import Database
from app.repositories import devices as device_repo
from app.repositories import timers as timer_repo
from app.services import automation
from app.services import engine as engine_module
from app.services.control import ControlService
from app.services.engine import ControlEngine
from app.timeutil import to_iso, utcnow, utcnow_iso


def test_failure_in_one_step_does_not_stop_the_others(db, monkeypatch):
    engine = ControlEngine(db, simulate=True)
    device_repo.set_state(db, 5, "on", "2026-01-01T00:00:00Z")
    timer_repo.set_timer(db, 5, False, "off", "2026-01-01T00:10:00Z", 10, None)

    def fail(*args, **kwargs):
        raise RuntimeError("고장")

    monkeypatch.setattr(engine.sensor_sim, "tick", fail)
    monkeypatch.setattr(engine.alarms, "run_once", fail)
    monkeypatch.setattr(engine.automation, "observe", fail)
    monkeypatch.setattr(engine.automation, "act", fail)
    engine.tick()
    assert device_repo.get_device(db, 5)["state"] == "off"


def test_ticks_do_not_overlap(db, monkeypatch):
    engine = ControlEngine(db, simulate=False)
    active, overlaps = [], []

    def slow(*args, **kwargs):
        active.append(1)
        overlaps.append(len(active) > 1)
        time.sleep(0.02)
        active.pop()
        return []

    monkeypatch.setattr(engine.alarms, "run_once", slow)
    threads = [threading.Thread(target=engine.tick) for _ in range(5)]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()
    assert overlaps == [False] * 5


@pytest.mark.parametrize("command", [lambda control: control.execute(5, "off"), lambda control: control.toggle(5)])
def test_command_waits_for_the_one_before_it(db, monkeypatch, command):
    """응답이 느린 장비에 명령이 겹치면, 나중 명령은 앞 명령의 결과를 보고 판단한다."""
    started, sent = threading.Event(), []

    def slow(self, device, action):
        started.set()
        time.sleep(0.2)
        sent.append(action)

    monkeypatch.setattr(ControlService, "send", slow)
    first = threading.Thread(target=lambda: ControlService(db).execute(5, "on"))
    first.start()
    started.wait()
    command(ControlService(db))
    first.join()
    assert sent == ["on", "off"]
    assert device_repo.get_device(db, 5)["state"] == "off"


def test_waiting_commands_run_in_the_order_given(db, monkeypatch):
    sent = []

    def slow(self, device, action):
        time.sleep(0.3)
        sent.append(action)

    monkeypatch.setattr(ControlService, "send", slow)
    threads = [threading.Thread(target=ControlService(db).execute, args=(5, action)) for action in ("on", "on", "off")]
    for thread in threads:
        thread.start()
        time.sleep(0.05)
    for thread in threads:
        thread.join()
    assert sent == ["on", "off"]
    assert device_repo.get_device(db, 5)["state"] == "off"


def test_command_during_evaluation_is_not_forgotten(db, reading, monkeypatch):
    """조건을 평가하는 동안 들어온 수동 제어도, 이미 충족돼 있던 조건이 되돌리지 않는다."""
    engine = ControlEngine(db, simulate=False)
    reading("EXT_RAIN", 0.0)
    engine.automation.observe(1, utcnow_iso())
    manual = threading.Thread(target=lambda: ControlService(db).execute(1, "close"))
    rule_state = automation.rule_state

    def evaluate(rule, latest):
        if manual.ident is None:
            manual.start()
            manual.join(0.3)
        return rule_state(rule, latest)

    monkeypatch.setattr(automation, "rule_state", evaluate)
    engine.automation.observe(1, utcnow_iso())
    manual.join()
    assert db.scalar("SELECT condition_handled FROM automation_rule WHERE device_id = 1") == 1


def test_error_in_first_tick_does_not_stop_the_server(db, monkeypatch):
    from fastapi.testclient import TestClient

    from app.main import create_app

    def fail(self, now):
        raise RuntimeError("고장")

    monkeypatch.setattr(ControlEngine, "_tick", fail)
    with TestClient(create_app(db, simulate=False)) as client:
        assert client.get("/api/health").status_code == 200


def test_schedules_follow_the_site_timezone(client, db):
    """시각은 서버 설정이 아니라 사업장 표준시로 판단하고, 화면에도 같은 시각이 나온다."""
    db.execute("UPDATE site SET timezone = 'America/New_York'")
    from zoneinfo import ZoneInfo

    run_at = datetime.now(ZoneInfo("America/New_York")) - timedelta(minutes=1)
    created = client.post(
        "/api/schedules",
        json={"house_id": 1, "device_id": 5, "name": "관수", "action": "on", "run_time": f"{run_at:%H:%M}"},
    ).json()
    next_run = datetime.fromisoformat(created["next_run_at"].replace("Z", "+00:00"))
    assert timedelta(hours=22) < next_run - datetime.now(timezone.utc) < timedelta(hours=26)

    db.execute("UPDATE schedule_rule SET created_at = '2020-01-01T00:00:00Z'")
    client.post("/api/engine/tick")
    assert device_repo.get_device(db, 5)["state"] == "on"


@pytest.mark.parametrize(
    ("answers", "code"),
    [(["smartfarm"], 1), (["short"], 1), (["farm-2026", "other-2026"], 1), (["farm-2026", "farm-2026"], 0)],
)
def test_set_password_command(tmp_path, monkeypatch, answers, code):
    replies = iter(answers)
    monkeypatch.setattr(cli.getpass, "getpass", lambda prompt: next(replies))
    assert cli.main(["--db", str(tmp_path / "cli.db"), "set-password"]) == code


@pytest.mark.parametrize("command", [["tick", "--no-simulate"], ["status"], ["seed", "--hours", "1"]])
def test_every_command_upgrades_an_older_database(tmp_path, command):
    path = tmp_path / "old.db"
    assert cli.main(["--db", str(path), "initdb"]) == 0
    old = Database(path)
    old.execute("DROP TABLE device_timer")
    old.execute("ALTER TABLE automation_rule DROP COLUMN condition_true_at")
    old.execute("INSERT INTO sensor_reading (sensor_id, measured_at, value) VALUES (4, ?, 'ERR')", (utcnow_iso(),))
    assert cli.main(["--db", str(path), *command]) == 0
    assert old.query("SELECT condition_true_at FROM automation_rule") and old.query("SELECT * FROM device_timer") == []


@pytest.mark.parametrize(
    ("option", "setting", "simulated"), [([], True, True), ([], False, False), (["--no-simulate"], True, False)]
)
def test_commands_follow_the_simulator_setting(tmp_path, monkeypatch, capsys, option, setting, simulated):
    """실제 설비를 쓰는 곳에서 가짜 계측값으로 장비를 움직이면 안 된다."""
    monkeypatch.setattr(engine_module, "settings", replace(settings, simulator_enabled=setting))
    path = str(tmp_path / "cli.db")
    assert cli.main(["--db", path, "tick", *option]) == 0
    assert (json.loads(capsys.readouterr().out)["readings"] > 0) == simulated

    started = []

    def start(self):
        started.append(self.simulate)
        raise SystemExit

    monkeypatch.setattr(ControlEngine, "start", start)
    with pytest.raises(SystemExit):
        cli.main(["--db", path, "run", *option])
    assert started == [simulated]


def test_old_readings_are_removed_little_by_little(db, reading):
    """매일 다시 켜는 서버에서도 정리하되, 많이 밀려 있어도 제어를 막지 않게 나누어 지운다."""
    engine = ControlEngine(db, simulate=False, tick_seconds=600)
    old = to_iso(utcnow() - timedelta(days=40))
    db.execute_many(
        "INSERT INTO sensor_reading (sensor_id, measured_at, value) VALUES (?, ?, 1)",
        [(1 + count % 5, old) for count in range(engine_module.PURGE_BATCH + 3)],
    )
    kept = reading("EXT_RAIN", 0.0)
    removed = [engine.tick()["purged_readings"] for _ in range(7)]
    # 날짜가 틀린 채 켜졌을 때 바로잡을 수 있게, 켜고 1시간(6주기)이 지나야 시작한다
    assert removed == [0] * 5 + [engine_module.PURGE_BATCH, 3]
    assert [row["id"] for row in db.query("SELECT id FROM sensor_reading")] == [kept]

    reading("EXT_RAIN", 0.0, measured_at=old)
    assert [engine.tick()["purged_readings"] for _ in range(6)] == [0] * 5 + [1]


def test_long_interval_must_be_set_for_the_whole_program(tmp_path):
    assert cli.main(["--db", str(tmp_path / "cli.db"), "run", "--interval", "600"]) == 1


def test_web_assets_are_the_same_in_both_servers():
    from pathlib import Path

    root = Path(__file__).resolve().parent.parent
    java = root / "java" / "src" / "main" / "resources"
    for ours, theirs in [
        ("sql/schema.sql", "sql/schema.sql"),
        ("sql/seed.sql", "sql/seed.sql"),
        ("web/static/css/dashboard.css", "static/css/dashboard.css"),
        ("web/static/js/dashboard.js", "static/js/dashboard.js"),
        ("web/static/js/chart.js", "static/js/chart.js"),
        ("web/static/js/icons.js", "static/js/icons.js"),
    ]:
        assert (root / ours).read_bytes() == (java / theirs).read_bytes(), ours
    index = (root / "web/index.html").read_text(encoding="utf-8").replace("/static/", "/")
    assert index == (java / "static/index.html").read_text(encoding="utf-8")
