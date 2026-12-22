"""일정 제어 엔진 테스트."""

from __future__ import annotations

from datetime import datetime, timedelta

from app.repositories import devices as device_repo
from app.repositories import schedules as schedule_repo
from app.services.scheduler import (
    ScheduleEngine,
    last_due_time,
    next_due_time,
    schedule_label,
)
from app.timeutil import site_tz


def _local(year, month, day, hour, minute):
    return datetime(year, month, day, hour, minute, tzinfo=site_tz("Asia/Seoul"))


def test_daily_last_due_uses_yesterday_before_run_time(db):
    schedule = schedule_repo.get_schedule(db, 1)          # 매일 10:55
    assert last_due_time(schedule, _local(2026, 9, 6, 11, 0)) == _local(2026, 9, 6, 10, 55)
    assert last_due_time(schedule, _local(2026, 9, 6, 9, 0)) == _local(2026, 9, 5, 10, 55)


def test_weekly_only_matches_configured_days(db):
    schedule = schedule_repo.get_schedule(db, 15)         # 월,수,금 14:00
    monday = _local(2026, 9, 7, 15, 0)
    assert monday.weekday() == 0
    assert last_due_time(schedule, monday) == _local(2026, 9, 7, 14, 0)

    tuesday = _local(2026, 9, 8, 15, 0)
    assert last_due_time(schedule, tuesday) == _local(2026, 9, 7, 14, 0)


def test_next_due_time_is_in_the_future(db):
    schedule = schedule_repo.get_schedule(db, 1)
    now = _local(2026, 9, 6, 11, 0)
    assert next_due_time(schedule, now) == _local(2026, 9, 7, 10, 55)


def test_schedule_label(db):
    assert schedule_label(schedule_repo.get_schedule(db, 1)) == "매일 10:55"
    assert schedule_label(schedule_repo.get_schedule(db, 15)) == "월,수,금 14:00"


def test_engine_runs_due_schedule_once(db):
    engine = ScheduleEngine(db)
    now = _local(2026, 9, 6, 10, 56)                       # 조명 닫힘(10:55) 직후

    device_repo.set_state(db, 1, "open", "2026-09-06T00:00:00Z")
    executed = engine.run_once(now_local=now)

    assert any(item["schedule_id"] == 1 for item in executed)
    assert device_repo.get_device(db, 1)["state"] == "closed"

    # 같은 시각에 다시 실행해도 중복 실행하지 않는다
    assert [item for item in engine.run_once(now_local=now) if item["schedule_id"] == 1] == []


def test_stale_schedule_is_not_caught_up(db):
    engine = ScheduleEngine(db)
    now = _local(2026, 9, 6, 10, 55) + timedelta(hours=3)   # 따라잡기 허용 범위 밖

    due_ids = [schedule["id"] for schedule, _ in engine.due_schedules(now_local=now)]
    assert 1 not in due_ids


def test_disabled_schedule_is_skipped(db):
    schedule_repo.set_enabled(db, 1, False, "2026-09-06T00:00:00Z")
    engine = ScheduleEngine(db)
    now = _local(2026, 9, 6, 10, 56)

    assert [item for item in engine.run_once(now_local=now) if item["schedule_id"] == 1] == []
