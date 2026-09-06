"""자동 제어 엔진 (조건 기반)."""

from __future__ import annotations

from typing import Any

from ..db import Database
from ..domain import action_label, resolve_state
from ..repositories import automation as rule_repo
from ..repositories import sensors as sensor_repo
from ..timeutil import parse_iso, utcnow, utcnow_iso
from .control import ControlError, ControlService

OPERATORS = {
    ">": lambda a, b: a > b,
    ">=": lambda a, b: a >= b,
    "<": lambda a, b: a < b,
    "<=": lambda a, b: a <= b,
    "=": lambda a, b: a == b,
    "!=": lambda a, b: a != b,
}


def evaluate_condition(condition: dict[str, Any], latest: dict[int, dict[str, Any]]) -> bool | None:
    """조건 1건 평가. 계측값이 없으면 None(판정 불가)."""
    reading = latest.get(condition["sensor_id"])
    if reading is None or reading.get("value") is None:
        return None

    op = OPERATORS.get(condition["operator"])
    if op is None:
        return None

    if condition["value_kind"] == "state" or condition.get("value_text"):
        current = reading.get("state_text")
        expected = condition.get("value_text")
        if expected is None:
            expected = str(condition.get("value_num"))
        if current is None:
            return None
        if condition["operator"] not in {"=", "!="}:
            return None
        return op(current, expected)

    if condition.get("value_num") is None:
        return None
    return op(float(reading["value"]), float(condition["value_num"]))


def evaluate_rule(rule: dict[str, Any], latest: dict[int, dict[str, Any]]) -> bool:
    """규칙의 조건들을 logic_op 로 결합해 평가한다."""
    conditions = rule.get("conditions") or []
    if not conditions:
        return False
    results = [evaluate_condition(cond, latest) for cond in conditions]
    if rule["logic_op"] == "OR":
        if any(result is True for result in results):
            return True
        return False
    if any(result is None for result in results):
        return False
    return all(results)


def condition_text(rule: dict[str, Any]) -> str:
    """조건을 화면 표시용 문자열로 만든다. 예) 감우 = 비안옴 | 온도1 > 30"""
    joiner = " | " if rule.get("logic_op") == "OR" else " & "
    parts = []
    for cond in rule.get("conditions") or []:
        if cond.get("value_text"):
            value = cond["value_text"]
        elif cond.get("value_num") is not None:
            number = float(cond["value_num"])
            value = f"{number:g}"
        else:
            value = ""
        parts.append(f"{cond['sensor_name']} {cond['operator']} {value}".strip())
    return joiner.join(parts)


class AutomationEngine:
    def __init__(self, db: Database, control: ControlService | None = None) -> None:
        self.db = db
        self.control = control or ControlService(db)

    def run_once(self, site_id: int = 1, now_iso: str | None = None) -> list[dict[str, Any]]:
        """활성 규칙을 모두 평가하고 필요한 제어를 실행한다."""
        now_iso = now_iso or utcnow_iso()
        now = parse_iso(now_iso) or utcnow()
        latest = sensor_repo.latest_value_map(self.db, site_id)
        fired: list[dict[str, Any]] = []

        for rule in rule_repo.list_rules(self.db, site_id, enabled_only=True):
            if not evaluate_rule(rule, latest):
                continue

            last_fired = parse_iso(rule.get("last_fired_at"))
            if last_fired and (now - last_fired).total_seconds() < rule["cooldown_sec"]:
                continue

            target_state = resolve_state(rule["action"], rule["control_kind"])
            if rule["device_state"] == target_state:
                continue

            try:
                result = self.control.execute(
                    rule["device_id"],
                    rule["action"],
                    source="auto",
                    rule_id=rule["id"],
                    now_iso=now_iso,
                )
            except ControlError as exc:  # 설정 오류는 건너뛰고 계속 진행
                fired.append({"rule_id": rule["id"], "error": str(exc)})
                continue

            rule_repo.mark_fired(self.db, rule["id"], now_iso)
            fired.append(
                {
                    "rule_id": rule["id"],
                    "rule_name": rule["name"],
                    "device_id": rule["device_id"],
                    "device_name": rule["device_name"],
                    "action": rule["action"],
                    "action_label": action_label(rule["action"]),
                    "changed": result.changed,
                }
            )
        return fired
