"""자동·일정 제어 등록 검증.

잘못된 규칙은 저장하기 전에 거부한다. 저장된 뒤에 발견되면 이미 장비를 움직였을 수 있다.
"""

from __future__ import annotations

from ..db import Database
from ..domain import OPPOSITE_ACTIONS, RAIN_STATES
from ..models import AutomationCreate, ConditionInput, ScheduleCreate
from ..repositories import devices as device_repo
from ..repositories import sensors as sensor_repo
from ..repositories import sites as site_repo
from .control import ControlError, ensure_supported


def _check_target(db: Database, house_id: int, device_id: int, action: str) -> None:
    if site_repo.get_house(db, house_id) is None:
        raise ControlError(f"동을 찾을 수 없습니다: {house_id}")
    device = device_repo.get_device(db, device_id)
    if device is None:
        raise ControlError("장비를 찾을 수 없습니다.")
    if device["house_id"] != house_id:
        raise ControlError(f"{device['name']} 은(는) 다른 동의 장비입니다.")
    ensure_supported(device, action)


def _check_condition(db: Database, condition: ConditionInput) -> None:
    sensor = sensor_repo.get_sensor(db, condition.sensor_id)
    if sensor is None:
        raise ControlError(f"센서를 찾을 수 없습니다: {condition.sensor_id}")
    if sensor["value_kind"] == "state":
        if condition.operator not in {"=", "!="}:
            raise ControlError(f"{sensor['name']} 조건은 = 또는 != 만 사용할 수 있습니다.")
        allowed = " / ".join(RAIN_STATES.values())
        if condition.value_text is not None and condition.value_text not in RAIN_STATES.values():
            raise ControlError(f"{sensor['name']} 조건 값은 {allowed} 중 하나여야 합니다.")
        if condition.value_text is None and condition.value_num not in RAIN_STATES:
            raise ControlError(f"{sensor['name']} 조건에는 value_text({allowed}) 또는 value_num(0/1)이 필요합니다.")
    else:
        if condition.value_text is not None:
            raise ControlError(f"{sensor['name']} 조건에는 value_text 를 쓸 수 없습니다. value_num 을 사용하세요.")
        if condition.value_num is None:
            raise ControlError(f"{sensor['name']} 조건에는 value_num 이 필요합니다.")


def check_automation(db: Database, payload: AutomationCreate) -> None:
    _check_target(db, payload.house_id, payload.device_id, payload.action)
    for condition in payload.conditions:
        _check_condition(db, condition)


def check_schedule(db: Database, payload: ScheduleCreate) -> None:
    _check_target(db, payload.house_id, payload.device_id, payload.action)
    if payload.schedule_type == "weekly" and not payload.days_of_week:
        raise ControlError("요일 일정은 days_of_week 가 필요합니다.")
    if payload.schedule_type == "once" and not payload.run_date:
        raise ControlError("1회 일정은 run_date 가 필요합니다.")
    if payload.duration_min and payload.action not in OPPOSITE_ACTIONS:
        raise ControlError("정지 동작에는 지속 시간(duration_min)을 지정할 수 없습니다.")
