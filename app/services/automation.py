"""자동 제어 엔진 (조건 기반)."""

from __future__ import annotations

import logging
from datetime import datetime, timedelta
from typing import Any

from ..config import settings
from ..db import Database
from ..domain import action_label, is_active_state, resolve_state, supports_action
from ..repositories import automation as rule_repo
from ..repositories import sensors as sensor_repo
from ..timeutil import parse_iso, utcnow, utcnow_iso
from .control import ControlError, ControlService, DeviceError

log = logging.getLogger("smartfarm.automation")

OPERATORS = {
    ">": lambda a, b: a > b,
    ">=": lambda a, b: a >= b,
    "<": lambda a, b: a < b,
    "<=": lambda a, b: a <= b,
    "=": lambda a, b: a == b,
    "!=": lambda a, b: a != b,
}


def evaluate_condition(condition: dict[str, Any], latest: dict[int, dict[str, Any]]) -> bool | None:
    """조건 1건 평가. 쓸 수 있는 계측값이 없으면 None(판정 불가)."""
    reading = latest.get(condition["sensor_id"])
    if reading is None or reading.get("value") is None:
        return None

    op = OPERATORS.get(condition["operator"])
    if op is None:
        return None

    if condition.get("value_text"):
        current = reading.get("state_text")
        if current is None or condition["operator"] not in {"=", "!="}:
            return None
        return op(current, condition["value_text"])

    if condition.get("value_num") is None:
        return None
    return op(float(reading["value"]), float(condition["value_num"]))


def rule_state(rule: dict[str, Any], latest: dict[int, dict[str, Any]]) -> bool | None:
    """규칙의 조건들을 logic_op 로 결합한다. 값이 없어 참/거짓을 정할 수 없으면 None."""
    conditions = rule.get("conditions") or []
    if not conditions:
        return False
    results = [evaluate_condition(cond, latest) for cond in conditions]
    decisive = rule["logic_op"] == "OR"  # OR 은 참 하나, AND 는 거짓 하나로 결정된다
    if decisive in results:
        return decisive
    return None if None in results else not decisive


def evaluate_rule(rule: dict[str, Any], latest: dict[int, dict[str, Any]]) -> bool:
    """규칙이 확실히 충족됐는지."""
    return rule_state(rule, latest) is True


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
    """조건이 새로 충족될 때 장비를 제어한다.

    - 조건이 충족돼 있는 동안 사람이나 일정이 장비를 제어했다면, 그 명령을 되돌리지 않는다.
    - 같은 장비에 반대되는 규칙이 동시에 충족되면 닫힘·꺼짐·정지가 우선한다.
      밀려난 규칙은 상황이 끝나면 다시 동작한다.
    - 오래된 계측값으로는 판단하지 않는다. 다만 닫힘 조건이 충족된 채로 센서가 끊기면,
      풀렸다는 확인이 있을 때까지 장비를 열지 않는다.
    """

    def __init__(self, db: Database, control: ControlService | None = None) -> None:
        self.db = db
        self.control = control or ControlService(db)
        self._reported: set[int] = set()

    def run_once(self, site_id: int = 1, now_iso: str | None = None) -> list[dict[str, Any]]:
        """규칙을 평가하고 필요한 제어를 실행한다."""
        now_iso = now_iso or utcnow_iso()
        self.observe(site_id, now_iso)
        return self.act(site_id, now_iso)

    def observe(self, site_id: int, now_iso: str) -> None:
        """조건을 평가해 충족 상태를 기록한다.

        같은 주기의 일정 제어가 이 결과를 보고 판단하므로, 장비가 한 주기에 두 번 움직이지 않는다.
        """
        now = parse_iso(now_iso) or utcnow()
        latest = sensor_repo.fresh_value_map(self.db, now, site_id)
        unmet: list[int] = []
        met: dict[bool, list[int]] = {True: [], False: []}
        with self.db.transaction():  # 읽고 쓰는 사이에 들어온 수동 제어의 표시를 지우지 않게 한다
            for rule in self._rules(site_id):
                state = rule_state(rule, latest)
                if state is True:
                    # 서버나 센서가 오래 멈췄다면 새로 충족된 것으로 본다
                    met[bool(rule["condition_handled"]) and _seen_recently(rule, now)].append(rule["id"])
                elif state is False and rule["condition_true_at"]:
                    unmet.append(rule["id"])
            rule_repo.set_condition(self.db, unmet, None, handled=False)
            for handled, rule_ids in met.items():
                rule_repo.set_condition(self.db, rule_ids, now_iso, handled)

    def act(self, site_id: int, now_iso: str) -> list[dict[str, Any]]:
        """이번 주기에 충족이 확인된 규칙을 실행한다."""
        now = parse_iso(now_iso) or utcnow()
        closing = self.closing_rules(site_id)
        fired: list[dict[str, Any]] = []
        unresponsive: set[int] = set()
        for listed in self._rules(site_id):
            device_id = listed["device_id"]
            if device_id in unresponsive or not _is_ready(listed, now, now_iso, closing):
                continue
            with self.control.exclusive(device_id):
                # 앞선 장비의 응답을 기다리는 동안 사람이 장비나 규칙을 바꿨을 수 있다
                rule = rule_repo.get_rule(self.db, listed["id"])
                if rule is None or not _is_ready(rule, now, now_iso, closing):
                    continue
                entry = {"rule_id": rule["id"], "rule_name": rule["name"]}
                try:
                    result = self.control.execute(
                        device_id, rule["action"], source="auto", rule_id=rule["id"], now_iso=now_iso
                    )
                    rule_repo.mark_fired(self.db, rule["id"], now_iso)
                except DeviceError as exc:  # 다음 주기에 다시 시도한다
                    unresponsive.add(device_id)
                    fired.append({**entry, "error": str(exc)})
                    continue
                except ControlError as exc:  # 설정 오류는 다시 시도해도 같다
                    rule_repo.set_condition(self.db, [rule["id"]], now_iso, handled=True)
                    fired.append({**entry, "error": str(exc)})
                    continue
                except Exception:  # 한 규칙의 오류가 다른 장비의 제어를 막지 않게 한다
                    log.exception("자동 제어 %s 처리 실패", rule["id"])
                    fired.append({**entry, "error": "처리 중 오류가 발생했습니다."})
                    continue

            fired.append(
                {
                    **entry,
                    "device_id": device_id,
                    "device_name": rule["device_name"],
                    "action": rule["action"],
                    "action_label": action_label(rule["action"]),
                    "changed": result.changed,
                }
            )
        return fired

    def closing_rules(self, site_id: int) -> dict[int, dict[str, Any]]:
        """닫힘·꺼짐·정지 조건 때문에 지금 열거나 켜면 안 되는 장비와 그 규칙.

        조건이 충족됐거나, 충족된 채로 센서가 끊겨 풀렸는지 알 수 없는 규칙이다.
        """
        return {
            rule["device_id"]: rule
            for rule in self._rules(site_id)
            if rule["condition_true_at"] and not _activates(rule)
        }

    def _rules(self, site_id: int) -> list[dict[str, Any]]:
        rules = []
        for rule in rule_repo.list_rules(self.db, site_id, enabled_only=True):
            if supports_action(rule["action"], rule["control_kind"]):
                rules.append(rule)
            elif rule["id"] not in self._reported:  # 이전 버전이 검증 없이 저장한 규칙
                self._reported.add(rule["id"])
                log.warning("자동 제어 %s: 장비가 지원하지 않는 동작이라 무시합니다.", rule["id"])
        return rules


def _activates(rule: dict[str, Any]) -> bool:
    return is_active_state(resolve_state(rule["action"], rule["control_kind"]))


def _is_ready(rule: dict[str, Any], now: datetime, now_iso: str, closing: dict[int, dict[str, Any]]) -> bool:
    """이번 주기에 조건이 충족됐고, 장비를 움직여야 하는 규칙인지."""
    if rule["condition_true_at"] != now_iso or rule["condition_handled"] or _is_waiting(rule, now):
        return False
    if _activates(rule) == is_active_state(rule["device_state"]):
        return False
    # 여는 규칙은 닫힘 조건에 밀린다. 풀리면 그때 동작한다
    return not (_activates(rule) and rule["device_id"] in closing)


def _seen_recently(rule: dict[str, Any], now: datetime) -> bool:
    seen = parse_iso(rule["condition_true_at"])
    return seen is not None and abs((now - seen).total_seconds()) <= settings.stale_limit_seconds


def _is_waiting(rule: dict[str, Any], now: datetime) -> bool:
    """쿨다운이나 수동 제어 유지 시간이 남았는지. 시계가 틀렸던 동안 기록된 먼 미래 시각은 무시한다."""
    last_fired = parse_iso(rule["last_fired_at"])
    if last_fired and abs((now - last_fired).total_seconds()) < rule["cooldown_sec"]:
        return True
    hold_until = parse_iso(rule["hold_until"])
    return hold_until is not None and now < hold_until <= now + timedelta(minutes=settings.manual_hold_minutes)
