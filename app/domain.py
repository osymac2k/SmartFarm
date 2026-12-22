"""도메인 상수 및 표시용 라벨."""

from __future__ import annotations

from typing import Any

ACTIONS = ("on", "off", "open", "close", "stop")

ACTION_LABELS = {
    "on": "켜짐",
    "off": "꺼짐",
    "open": "열림",
    "close": "닫힘",
    "stop": "정지",
}

STATE_LABELS = {
    "on": "켜짐",
    "off": "꺼짐",
    "open": "열림",
    "closed": "닫힘",
    "unknown": "알수없음",
}

SOURCE_LABELS = {
    "manual": "수동",
    "auto": "자동",
    "schedule": "일정",
    "system": "시스템",
}

LEVEL_LABELS = {"info": "안내", "warning": "알림", "critical": "경고"}

SCHEDULE_TYPE_LABELS = {"daily": "매일", "weekly": "요일", "once": "1회"}

WEEKDAY_LABELS = ("월", "화", "수", "목", "금", "토", "일")

RAIN_STATES = {0: "비안옴", 1: "비내림"}

SENSOR_TYPE_ICONS = {
    "temperature": "thermometer",
    "humidity": "droplet",
    "soil_temperature": "thermometer",
    "soil_moisture": "droplet",
    "ec": "flask",
    "ph": "flask",
    "co2": "wind",
    "rain": "rain",
    "wind_speed": "wind",
    "wind_direction": "compass",
    "solar": "sun",
}

ON_STATES = {"on", "open"}

# 지속 시간(duration_min)이 끝났을 때 실행할 반대 동작. 정지는 반대 동작이 없다.
OPPOSITE_ACTIONS = {"open": "close", "close": "open", "on": "off", "off": "on"}


def run_minutes(schedule: dict[str, Any]) -> int | None:
    """일정이 장비 상태를 유지할 시간(분). 되돌릴 동작이 없는 정지에는 쓰지 않는다(이전 버전은 저장을 막지 않았다)."""
    return schedule["duration_min"] if schedule["action"] in OPPOSITE_ACTIONS else None


def resolve_state(action: str, control_kind: str) -> str:
    """제어 동작을 장비 상태 값으로 변환한다."""
    if action == "open":
        return "open"
    if action == "close":
        return "closed"
    if action == "on":
        return "on"
    if action == "off":
        return "off"
    if action == "stop":
        return "closed" if control_kind == "openclose" else "off"
    raise ValueError(f"알 수 없는 제어 동작: {action}")


def supports_action(action: str, control_kind: str) -> bool:
    """장비 제어 방식에 맞는 동작인지 확인한다."""
    if control_kind == "onoff":
        return action not in {"open", "close"}
    if control_kind == "openclose":
        return action not in {"on", "off"}
    return True


def action_label(action: str) -> str:
    return ACTION_LABELS.get(action, action)


def state_label(state: str) -> str:
    return STATE_LABELS.get(state, state)


def is_active_state(state: str) -> bool:
    return state in ON_STATES


def rain_state_text(value: float) -> str:
    return RAIN_STATES[1] if value >= 0.5 else RAIN_STATES[0]


def days_label(days_of_week: str | None) -> str:
    if not days_of_week:
        return ""
    try:
        indexes = [int(part) for part in days_of_week.split(",") if part.strip() != ""]
    except ValueError:
        return days_of_week
    return ",".join(WEEKDAY_LABELS[i] for i in indexes if 0 <= i < 7)
