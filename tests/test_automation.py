"""자동 제어 엔진 테스트."""

from __future__ import annotations

from datetime import timedelta

from app.repositories import automation as rule_repo
from app.repositories import devices as device_repo
from app.repositories import sensors as sensor_repo
from app.services.automation import AutomationEngine, condition_text, evaluate_rule
from app.timeutil import to_iso, utcnow


def _rule(db, rule_id: int):
    return rule_repo.get_rule(db, rule_id)


def test_condition_text_matches_display_format(db):
    assert condition_text(_rule(db, 1)) == "감우 = 비안옴 | 온도1 > 30"
    assert condition_text(_rule(db, 2)) == "온도1 < 10"


def test_or_rule_fires_when_one_condition_holds(db, reading):
    reading("EXT_RAIN", 0.0, "비안옴")
    reading("H1_TEMP1", 12.0)
    latest = sensor_repo.latest_value_map(db)

    assert evaluate_rule(_rule(db, 1), latest) is True    # 감우 = 비안옴 (OR)


def test_and_rule_requires_all_conditions(db, reading):
    reading("H1_TEMP1", 12.0)
    latest = sensor_repo.latest_value_map(db)

    assert evaluate_rule(_rule(db, 2), latest) is False   # 온도1 < 10 불충족
    reading("H1_TEMP1", 8.0)
    assert evaluate_rule(_rule(db, 2), sensor_repo.latest_value_map(db)) is True


def test_rule_without_reading_does_not_fire(db):
    latest = sensor_repo.latest_value_map(db)
    assert evaluate_rule(_rule(db, 2), latest) is False


def test_engine_executes_and_respects_cooldown(db, reading):
    reading("EXT_RAIN", 0.0, "비안옴")
    reading("H1_TEMP1", 33.0)

    engine = AutomationEngine(db)
    fired = engine.run_once()
    rule_ids = {item["rule_id"] for item in fired}

    assert 1 in rule_ids                                   # 조명 열림
    assert device_repo.get_device(db, 1)["state"] == "open"

    # 같은 상태에서 재실행하면 추가 제어가 없다
    assert engine.run_once() == []

    # 조건이 풀렸다가 다시 충족돼도 쿨다운 안에는 동작하지 않는다
    db.execute("UPDATE device SET state = 'closed' WHERE id = 1")
    rule_repo.set_condition(db, [1], None, handled=False)
    assert [item for item in engine.run_once() if item["rule_id"] == 1] == []

    # 쿨다운이 지나면 다시 동작한다
    rule_repo.mark_fired(db, 1, to_iso(utcnow() - timedelta(hours=1)))
    assert any(item["rule_id"] == 1 for item in engine.run_once())


def test_disabled_rule_is_ignored(db, reading):
    reading("EXT_RAIN", 0.0, "비안옴")
    reading("H1_TEMP1", 33.0)
    for rule in rule_repo.list_rules(db):
        rule_repo.set_enabled(db, rule["id"], False)

    assert AutomationEngine(db).run_once() == []


def test_state_condition_matches_rain(db, reading):
    reading("EXT_RAIN", 1.0, "비내림")
    reading("H1_TEMP1", 22.0)
    latest = sensor_repo.latest_value_map(db)

    assert evaluate_rule(_rule(db, 3), latest) is True     # 감우 = 비내림 -> 조명 닫힘
    assert evaluate_rule(_rule(db, 1), latest) is False    # 비안옴/30도 조건 모두 불충족
