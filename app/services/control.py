"""장비 제어 서비스.

모든 제어(수동/자동/일정)는 이 서비스를 통해 실행되고 control_log 에 기록된다.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import Any

from ..db import Database
from ..domain import ACTIONS, action_label, resolve_state, state_label
from ..repositories import devices as device_repo
from ..repositories import logs as log_repo
from ..timeutil import utcnow_iso


class ControlError(Exception):
    """제어 요청이 유효하지 않을 때."""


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


class ControlService:
    def __init__(self, db: Database) -> None:
        self.db = db

    def execute(
        self,
        device_id: int,
        action: str,
        source: str = "manual",
        actor: str | None = None,
        rule_id: int | None = None,
        force: bool = False,
        now_iso: str | None = None,
    ) -> ControlResult:
        if action not in ACTIONS:
            raise ControlError(f"지원하지 않는 제어 동작입니다: {action}")

        device = device_repo.get_device(self.db, device_id)
        if device is None:
            raise ControlError(f"장비를 찾을 수 없습니다: id={device_id}")
        if not device["is_active"]:
            raise ControlError(f"비활성 장비입니다: {device['name']}")

        control_kind = device["control_kind"]
        if control_kind == "onoff" and action in {"open", "close"}:
            raise ControlError(f"{device['name']} 은(는) 켜짐/꺼짐 제어만 지원합니다.")
        if control_kind == "openclose" and action in {"on", "off"}:
            raise ControlError(f"{device['name']} 은(는) 열림/닫힘 제어만 지원합니다.")

        now = now_iso or utcnow_iso()
        prev_state = device["state"]
        next_state = resolve_state(action, control_kind)

        if prev_state == next_state and not force:
            message = f"이미 {state_label(next_state)} 상태입니다."
            log_id = log_repo.insert_log(
                self.db, device_id, action, source, now,
                rule_id=rule_id, actor=actor, prev_state=prev_state,
                next_state=next_state, result="skipped", message=message,
            )
            return ControlResult(
                device_id, device["name"], action, prev_state, next_state,
                changed=False, result="skipped", message=message, log_id=log_id,
            )

        device_repo.set_state(self.db, device_id, next_state, now)
        message = f"{device['name']} {action_label(action)}"
        log_id = log_repo.insert_log(
            self.db, device_id, action, source, now,
            rule_id=rule_id, actor=actor, prev_state=prev_state,
            next_state=next_state, result="success", message=message,
        )
        return ControlResult(
            device_id, device["name"], action, prev_state, next_state,
            changed=True, result="success", message=message, log_id=log_id,
        )

    def toggle(self, device_id: int, actor: str | None = None) -> ControlResult:
        device = device_repo.get_device(self.db, device_id)
        if device is None:
            raise ControlError(f"장비를 찾을 수 없습니다: id={device_id}")
        if device["control_kind"] == "openclose":
            action = "close" if device["state"] == "open" else "open"
        else:
            action = "off" if device["state"] == "on" else "on"
        return self.execute(device_id, action, source="manual", actor=actor)
