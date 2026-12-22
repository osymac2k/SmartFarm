"""장비 제어 서비스.

모든 제어(수동/자동/일정)는 이 서비스를 통해 실행되고 control_log 에 기록된다.
"""

from __future__ import annotations

import logging
import threading
from dataclasses import dataclass
from datetime import datetime, timedelta
from typing import Any

from ..config import settings
from ..db import Database
from ..domain import (
    ACTIONS,
    OPPOSITE_ACTIONS,
    action_label,
    is_active_state,
    resolve_state,
    run_minutes,
    state_label,
    supports_action,
)
from ..repositories import automation as rule_repo
from ..repositories import devices as device_repo
from ..repositories import logs as log_repo
from ..repositories import timers as timer_repo
from ..timeutil import parse_iso, to_iso, utcnow


log = logging.getLogger("smartfarm.control")


# 장비별 자물쇠. ControlService 는 요청마다 새로 만들기 때문에 프로세스 전체에서 함께 쓴다.
_device_locks: dict[int, threading.RLock] = {}


class ControlError(Exception):
    """제어 요청이 유효하지 않을 때."""


class DeviceError(ControlError):
    """장비에 명령을 전달하지 못했을 때. 상태는 그대로이고, 엔진은 다음 주기에 다시 시도한다."""


@dataclass
class ControlResult:
    device_id: int
    device_name: str
    action: str
    prev_state: str
    next_state: str
    changed: bool
    result: str
    message: str
    log_id: int | None = None

    def to_dict(self) -> dict[str, Any]:
        return {
            "device_id": self.device_id,
            "device_name": self.device_name,
            "action": self.action,
            "action_label": action_label(self.action),
            "prev_state": self.prev_state,
            "prev_state_label": state_label(self.prev_state),
            "next_state": self.next_state,
            "next_state_label": state_label(self.next_state),
            "changed": self.changed,
            "result": self.result,
            "message": self.message,
            "log_id": self.log_id,
        }


def ensure_supported(device: dict[str, Any], action: str) -> None:
    if not supports_action(action, device["control_kind"]):
        kind = "켜짐/꺼짐" if device["control_kind"] == "onoff" else "열림/닫힘"
        raise ControlError(f"{device['name']} 은(는) {kind} 제어만 지원합니다.")


class ControlService:
    def __init__(self, db: Database) -> None:
        self.db = db

    @staticmethod
    def exclusive(device_id: int) -> threading.RLock:
        """한 장비의 명령을 차례로 처리하기 위한 자물쇠.

        응답이 느린 장비에 명령이 겹치면, 먼저 보낸 명령이 끝나기 전의 상태를 보고 잘못 판단하게 된다.
        """
        return _device_locks.setdefault(device_id, threading.RLock())

    def send(self, device: dict[str, Any], action: str) -> None:
        """실제 장비에 명령을 보낸다. 설비를 연동할 때 드라이버 호출을 넣는 곳이다.

        전달하지 못하면 예외를 던진다. 그러면 상태를 바꾸지 않고 실패로 기록한다.
        """

    def execute(
        self,
        device_id: int,
        action: str,
        source: str = "manual",
        actor: str | None = None,
        rule_id: int | None = None,
        force: bool = False,
        now_iso: str | None = None,
        schedule: dict[str, Any] | None = None,
    ) -> ControlResult:
        """장비를 제어한다. schedule 은 일정의 시작 동작일 때만 넘긴다(지속 시간의 종료를 예약한다)."""
        if action not in ACTIONS:
            raise ControlError(f"지원하지 않는 제어 동작입니다: {action}")
        with self.exclusive(device_id):
            device = device_repo.get_device(self.db, device_id)
            if device is None:
                raise ControlError(f"장비를 찾을 수 없습니다: id={device_id}")
            if not device["is_active"]:
                raise ControlError(f"비활성 장비입니다: {device['name']}")

            control_kind = device["control_kind"]
            ensure_supported(device, action)

            now = parse_iso(now_iso) or utcnow()
            now_iso = to_iso(now)
            prev_state = device["state"]
            next_state = resolve_state(action, control_kind)
            met_rules = rule_repo.met_rule_ids(self.db, device_id)
            changed = prev_state != next_state or force
            if changed:
                result, message = "success", f"{device['name']} {action_label(action)}"
                self._deliver(device, action, source, actor, rule_id, now)
            else:
                result, message = "skipped", f"이미 {state_label(next_state)} 상태입니다."

            with self.db.transaction():
                self._yield_automation(device, source, next_state, now, met_rules)
                self._update_timers(device, is_active_state(next_state), now, schedule)
                if changed:
                    device_repo.set_state(self.db, device_id, next_state, now_iso)
                log_id = log_repo.insert_log(
                    self.db, device_id, action, source, now_iso,
                    rule_id=rule_id, actor=actor, prev_state=prev_state,
                    next_state=next_state, result=result, message=message,
                )
            return ControlResult(
                device_id, device["name"], action, prev_state, next_state,
                changed=changed, result=result, message=message, log_id=log_id,
            )

    def _deliver(
        self, device: dict[str, Any], action: str, source: str, actor: str | None, rule_id: int | None, now: datetime
    ) -> None:
        try:
            self.send(device, action)
        except Exception as exc:
            message = f"{device['name']} 장비가 응답하지 않아 제어하지 못했습니다."
            now_iso, hour_ago = to_iso(now), to_iso(now - timedelta(hours=1))
            if not log_repo.is_repeated_failure(self.db, device["id"], action, source, message, hour_ago, now_iso):
                log.exception("%s (%s)", message, action)
                log_repo.insert_log(
                    self.db, device["id"], action, source, now_iso,
                    rule_id=rule_id, actor=actor, prev_state=device["state"], result="failed", message=message,
                )
            raise DeviceError(message) from exc

    def _yield_automation(
        self, device: dict[str, Any], source: str, next_state: str, now: datetime, met_rules: list[int]
    ) -> None:
        """사람이나 일정이 내린 명령을, 그때 이미 충족돼 있던 조건(met_rules)이 되돌리지 않게 한다."""
        if is_active_state(device["state"]) != is_active_state(next_state):
            rule_repo.end_command(self.db, device["id"])
        if source in {"manual", "schedule"}:
            hold_until = to_iso(now + timedelta(minutes=settings.manual_hold_minutes))
            rule_repo.yield_to_command(self.db, met_rules, hold_until)

    def _update_timers(
        self, device: dict[str, Any], activates: bool, now: datetime, schedule: dict[str, Any] | None
    ) -> None:
        """이 제어에 맞춰 종료 예약을 정리한다.

        - 켜면 '다시 켜기'가 필요 없어진다. '끄기'는 남기되, 종료 시각이 없는 일정이 켰다면 지운다.
        - 끄면 진행 중이던 실행도 끝난 것이다. 일정이 잠시 끈 것이라면 원래의 '끄기'도 남겨 둔다.
          그 시각이 먼저 오면 '다시 켜기'까지 지워져, 끝났어야 할 실행이 되살아나지 않는다.
        - 이미 꺼져 있던 장비는 일정이 끈 것이 아니므로 다시 켜지 않는다.
        """
        device_id = device["id"]
        minutes = run_minutes(schedule) if schedule else None
        pending = timer_repo.get_timer(self.db, device_id, activates=not activates)
        if activates:
            timer_repo.clear_timer(self.db, device_id, activates=True)
            if schedule and not minutes:
                timer_repo.clear_timer(self.db, device_id, activates=False)
        elif not minutes or not (is_active_state(device["state"]) or pending):
            timer_repo.clear_timers(self.db, device_id)
            return
        if not minutes:
            return

        # 겹치는 실행은 가장 늦은 종료 시각 하나만 남긴다
        due_at = to_iso(now + timedelta(minutes=minutes))
        if pending is None or pending["due_at"] < due_at:
            timer_repo.set_timer(
                self.db, device_id, not activates, OPPOSITE_ACTIONS[schedule["action"]], due_at, minutes, schedule["id"]
            )

    def toggle(self, device_id: int, actor: str | None = None) -> ControlResult:
        with self.exclusive(device_id):
            device = device_repo.get_device(self.db, device_id)
            if device is None:
                raise ControlError(f"장비를 찾을 수 없습니다: id={device_id}")
            if device["control_kind"] == "openclose":
                action = "close" if device["state"] == "open" else "open"
            else:
                action = "off" if device["state"] == "on" else "on"
            return self.execute(device_id, action, source="manual", actor=actor)
