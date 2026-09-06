"""알람 평가 테스트."""

from __future__ import annotations

from datetime import timedelta

from app.repositories import alarms as alarm_repo
from app.services.alarms import AlarmService
from app.timeutil import to_iso, utcnow


def test_threshold_raises_alarm(db, reading):
    reading("H1_TEMP1", 26.0)
    raised = AlarmService(db).run_once()

    assert [item["sensor_name"] for item in raised] == ["온도1"]
    assert raised[0]["level"] == "warning"
    assert alarm_repo.count_unacknowledged(db) == 1


def test_alarm_cooldown_prevents_duplicates(db, reading):
    reading("H1_TEMP1", 26.0)
    service = AlarmService(db)
    service.run_once()
    service.run_once()

    assert len(alarm_repo.list_alarms(db, limit=10)) == 1


def test_normal_value_raises_nothing(db, reading):
    reading("H1_TEMP1", 22.0)
    assert AlarmService(db).run_once() == []


def test_acknowledge_all(db, reading):
    reading("H1_TEMP1", 40.0)
    AlarmService(db).run_once()
    assert alarm_repo.count_unacknowledged(db) >= 1

    alarm_repo.acknowledge_all(db, to_iso(utcnow()))
    assert alarm_repo.count_unacknowledged(db) == 0


def test_backfill_creates_history_from_past_readings(db, reading):
    start = utcnow() - timedelta(hours=3)
    for index in range(6):
        reading("H1_TEMP1", 30.0, measured_at=to_iso(start + timedelta(minutes=index * 30)))

    created = AlarmService(db).backfill()
    assert created == 6                                  # 30분 간격 > 쿨다운 60초
    assert len(alarm_repo.list_alarms(db, limit=50)) == 6
