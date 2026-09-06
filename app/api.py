"""REST API 라우터."""

from __future__ import annotations

from typing import Any

from fastapi import APIRouter, Depends, HTTPException, Query

from .db import Database, get_db
from .domain import SENSOR_TYPE_ICONS
from .models import (
    AutomationCreate,
    ControlRequest,
    EnabledRequest,
    LoginRequest,
    NoticeCreate,
    ScheduleCreate,
)
from .repositories import alarms as alarm_repo
from .repositories import automation as rule_repo
from .repositories import devices as device_repo
from .repositories import logs as log_repo
from .repositories import notices as notice_repo
from .repositories import schedules as schedule_repo
from .repositories import sensors as sensor_repo
from .repositories import sites as site_repo
from .security import verify_password
from .services.automation import condition_text
from .services.control import ControlError, ControlService
from .services.dashboard import DashboardService
from .services.scheduler import decorate as decorate_schedule
from .timeutil import range_start, to_iso, utcnow_iso

router = APIRouter(prefix="/api", tags=["smartfarm"])

BUCKET_MINUTES = {"6h": 5, "12h": 10, "24h": 15, "7d": 60}


def db_dep() -> Database:
    return get_db()


def engine_dep() -> Any:
    from .main import get_engine  # 지연 import (순환 방지)

    return get_engine()


# ---------------------------------------------------------------------
# 상태 / 대시보드
# ---------------------------------------------------------------------
@router.get("/health")
def health(db: Database = Depends(db_dep), site_id: int = 1) -> dict[str, Any]:
    status = DashboardService(db).health(site_id)
    return {"ok": status["state"] != "unknown", "server_time": utcnow_iso(), **status}


@router.get("/dashboard")
def dashboard(
    db: Database = Depends(db_dep),
    site_id: int = 1,
    username: str | None = None,
) -> dict[str, Any]:
    try:
        return DashboardService(db).snapshot(site_id, username=username)
    except LookupError as exc:
        raise HTTPException(status_code=404, detail=str(exc)) from exc


@router.get("/sites")
def sites(db: Database = Depends(db_dep)) -> dict[str, Any]:
    return {"items": site_repo.list_sites(db)}


@router.get("/houses")
def houses(db: Database = Depends(db_dep), site_id: int = 1) -> dict[str, Any]:
    return {"items": site_repo.list_houses(db, site_id)}


# ---------------------------------------------------------------------
# 센서
# ---------------------------------------------------------------------
@router.get("/sensors")
def sensors(db: Database = Depends(db_dep), site_id: int = 1) -> dict[str, Any]:
    return DashboardService(db).sensors(site_id)


@router.get("/sensors/{sensor_id}/readings")
def sensor_readings(
    sensor_id: int,
    db: Database = Depends(db_dep),
    range_key: str = Query("24h", alias="range", pattern="^(6h|12h|24h|7d)$"),
) -> dict[str, Any]:
    sensor = sensor_repo.get_sensor(db, sensor_id)
    if sensor is None:
        raise HTTPException(status_code=404, detail="센서를 찾을 수 없습니다.")

    start = to_iso(range_start(range_key))
    points = sensor_repo.downsampled_readings(db, sensor_id, start, BUCKET_MINUTES.get(range_key, 15))
    stats = sensor_repo.stats_since(db, sensor_id, start) or {}
    return {
        "sensor": {
            "id": sensor["id"],
            "code": sensor["code"],
            "name": sensor["name"],
            "sensor_type": sensor["sensor_type"],
            "scope": sensor["scope"],
            "unit": sensor["unit"],
            "value_kind": sensor["value_kind"],
            "house_name": sensor.get("house_name"),
            "icon": SENSOR_TYPE_ICONS.get(sensor["sensor_type"], "gauge"),
        },
        "range": range_key,
        "start": start,
        "stats": stats,
        "points": points,
    }


# ---------------------------------------------------------------------
# 장비 제어
# ---------------------------------------------------------------------
@router.get("/devices")
def devices(db: Database = Depends(db_dep), site_id: int = 1, quick_only: bool = False) -> dict[str, Any]:
    return {"items": device_repo.list_devices(db, site_id, quick_only=quick_only)}


@router.post("/devices/{device_id}/control")
def control_device(
    device_id: int,
    payload: ControlRequest,
    db: Database = Depends(db_dep),
) -> dict[str, Any]:
    try:
        result = ControlService(db).execute(
            device_id, payload.action, source="manual", actor=payload.actor, force=payload.force
        )
    except ControlError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    return result.to_dict()


@router.post("/devices/{device_id}/toggle")
def toggle_device(
    device_id: int,
    actor: str | None = None,
    db: Database = Depends(db_dep),
) -> dict[str, Any]:
    try:
        return ControlService(db).toggle(device_id, actor=actor).to_dict()
    except ControlError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc


# ---------------------------------------------------------------------
# 자동 제어
# ---------------------------------------------------------------------
@router.get("/automations")
def automations(db: Database = Depends(db_dep), site_id: int = 1) -> dict[str, Any]:
    items = []
    for rule in rule_repo.list_rules(db, site_id):
        rule["condition_text"] = condition_text(rule)
        rule["enabled"] = bool(rule["enabled"])
        items.append(rule)
    return {"items": items}


@router.post("/automations", status_code=201)
def create_automation(payload: AutomationCreate, db: Database = Depends(db_dep)) -> dict[str, Any]:
    if device_repo.get_device(db, payload.device_id) is None:
        raise HTTPException(status_code=400, detail="장비를 찾을 수 없습니다.")
    rule_id = rule_repo.create_rule(
        db,
        house_id=payload.house_id,
        device_id=payload.device_id,
        name=payload.name,
        action=payload.action,
        logic_op=payload.logic_op,
        cooldown_sec=payload.cooldown_sec,
        enabled=payload.enabled,
        sort_order=payload.sort_order,
    )
    for index, condition in enumerate(payload.conditions, start=1):
        if sensor_repo.get_sensor(db, condition.sensor_id) is None:
            raise HTTPException(status_code=400, detail=f"센서를 찾을 수 없습니다: {condition.sensor_id}")
        rule_repo.add_condition(
            db,
            rule_id,
            condition.sensor_id,
            condition.operator,
            condition.value_num,
            condition.value_text,
            condition.seq or index,
        )
    return rule_repo.get_rule(db, rule_id) or {"id": rule_id}


@router.patch("/automations/{rule_id}/enabled")
def set_automation_enabled(
    rule_id: int,
    payload: EnabledRequest,
    db: Database = Depends(db_dep),
) -> dict[str, Any]:
    if rule_repo.get_rule(db, rule_id) is None:
        raise HTTPException(status_code=404, detail="자동 제어 규칙을 찾을 수 없습니다.")
    rule_repo.set_enabled(db, rule_id, payload.enabled)
    return {"id": rule_id, "enabled": payload.enabled}


@router.delete("/automations/{rule_id}", status_code=204)
def delete_automation(rule_id: int, db: Database = Depends(db_dep)) -> None:
    if rule_repo.get_rule(db, rule_id) is None:
        raise HTTPException(status_code=404, detail="자동 제어 규칙을 찾을 수 없습니다.")
    rule_repo.delete_rule(db, rule_id)


# ---------------------------------------------------------------------
# 일정 제어
# ---------------------------------------------------------------------
@router.get("/schedules")
def schedules(db: Database = Depends(db_dep), site_id: int = 1) -> dict[str, Any]:
    site = site_repo.get_site(db, site_id)
    tz_name = site["timezone"] if site else None
    return {"items": [decorate_schedule(row, tz_name) for row in schedule_repo.list_schedules(db, site_id)]}


@router.post("/schedules", status_code=201)
def create_schedule(payload: ScheduleCreate, db: Database = Depends(db_dep)) -> dict[str, Any]:
    if device_repo.get_device(db, payload.device_id) is None:
        raise HTTPException(status_code=400, detail="장비를 찾을 수 없습니다.")
    if payload.schedule_type == "weekly" and not payload.days_of_week:
        raise HTTPException(status_code=400, detail="요일 일정은 days_of_week 가 필요합니다.")
    if payload.schedule_type == "once" and not payload.run_date:
        raise HTTPException(status_code=400, detail="1회 일정은 run_date 가 필요합니다.")

    schedule_id = schedule_repo.create_schedule(
        db,
        house_id=payload.house_id,
        device_id=payload.device_id,
        name=payload.name,
        action=payload.action,
        run_time=payload.run_time,
        schedule_type=payload.schedule_type,
        days_of_week=payload.days_of_week,
        run_date=payload.run_date,
        duration_min=payload.duration_min,
        enabled=payload.enabled,
        sort_order=payload.sort_order,
    )
    created = schedule_repo.get_schedule(db, schedule_id)
    return decorate_schedule(created) if created else {"id": schedule_id}


@router.patch("/schedules/{schedule_id}/enabled")
def set_schedule_enabled(
    schedule_id: int,
    payload: EnabledRequest,
    db: Database = Depends(db_dep),
) -> dict[str, Any]:
    if schedule_repo.get_schedule(db, schedule_id) is None:
        raise HTTPException(status_code=404, detail="일정 제어를 찾을 수 없습니다.")
    schedule_repo.set_enabled(db, schedule_id, payload.enabled)
    return {"id": schedule_id, "enabled": payload.enabled}


@router.delete("/schedules/{schedule_id}", status_code=204)
def delete_schedule(schedule_id: int, db: Database = Depends(db_dep)) -> None:
    if schedule_repo.get_schedule(db, schedule_id) is None:
        raise HTTPException(status_code=404, detail="일정 제어를 찾을 수 없습니다.")
    schedule_repo.delete_schedule(db, schedule_id)


# ---------------------------------------------------------------------
# 알람 / 로그 / 공지 / 기상
# ---------------------------------------------------------------------
@router.get("/alarms")
def alarms(
    db: Database = Depends(db_dep),
    site_id: int = 1,
    limit: int = Query(20, ge=1, le=200),
    unacknowledged_only: bool = False,
) -> dict[str, Any]:
    return {
        "items": alarm_repo.list_alarms(db, site_id, limit=limit, unacknowledged_only=unacknowledged_only),
        "unacknowledged": alarm_repo.count_unacknowledged(db, site_id),
    }


@router.post("/alarms/{alarm_id}/ack")
def acknowledge_alarm(alarm_id: int, db: Database = Depends(db_dep)) -> dict[str, Any]:
    alarm_repo.acknowledge(db, alarm_id, utcnow_iso())
    return {"id": alarm_id, "acknowledged": True}


@router.post("/alarms/ack-all")
def acknowledge_all(db: Database = Depends(db_dep), site_id: int = 1) -> dict[str, Any]:
    count = alarm_repo.acknowledge_all(db, utcnow_iso(), site_id)
    return {"acknowledged": count}


@router.get("/logs")
def logs(
    db: Database = Depends(db_dep),
    site_id: int = 1,
    limit: int = Query(50, ge=1, le=500),
    device_id: int | None = None,
) -> dict[str, Any]:
    return {"items": log_repo.list_logs(db, site_id, limit=limit, device_id=device_id)}


@router.get("/notices")
def notices(db: Database = Depends(db_dep), site_id: int = 1, limit: int = 10) -> dict[str, Any]:
    return {"items": notice_repo.list_notices(db, site_id, limit=limit)}


@router.post("/notices", status_code=201)
def create_notice(payload: NoticeCreate, db: Database = Depends(db_dep), site_id: int = 1) -> dict[str, Any]:
    notice_id = notice_repo.create_notice(
        db,
        site_id=site_id,
        category=payload.category,
        title=payload.title,
        published_at=utcnow_iso(),
        body=payload.body,
        is_pinned=payload.is_pinned,
    )
    return {"id": notice_id}


@router.get("/weather")
def weather(db: Database = Depends(db_dep), site_id: int = 1) -> dict[str, Any]:
    site = site_repo.get_site(db, site_id)
    return DashboardService(db).weather(site_id, site["timezone"] if site else None)


# ---------------------------------------------------------------------
# 엔진 / 인증
# ---------------------------------------------------------------------
@router.get("/engine/status")
def engine_status(engine: Any = Depends(engine_dep)) -> dict[str, Any]:
    if engine is None:
        return {"running": False, "last_tick_at": None}
    return {
        "running": engine.running,
        "last_tick_at": engine.last_tick_at,
        "tick_seconds": engine.tick_seconds,
        "simulator": engine.simulate,
    }


@router.post("/engine/tick")
def engine_tick(engine: Any = Depends(engine_dep)) -> dict[str, Any]:
    if engine is None:
        raise HTTPException(status_code=503, detail="제어 엔진이 비활성 상태입니다.")
    return engine.tick()


@router.post("/auth/login")
def login(payload: LoginRequest, db: Database = Depends(db_dep)) -> dict[str, Any]:
    user = site_repo.get_user(db, payload.username)
    if user is None or not verify_password(payload.password, user["password_hash"]):
        raise HTTPException(status_code=401, detail="아이디 또는 비밀번호가 올바르지 않습니다.")
    return {"username": user["username"], "display_name": user["display_name"], "role": user["role"]}
