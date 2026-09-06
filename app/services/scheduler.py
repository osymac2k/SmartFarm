"""일정 제어 엔진 (시간 기반)."""

from __future__ import annotations

from datetime import datetime, time, timedelta
from typing import Any

from ..db import Database
from ..domain import SCHEDULE_TYPE_LABELS, action_label, days_label
from ..repositories import schedules as schedule_repo
from ..timeutil import local_now, parse_iso, site_tz, to_iso, utcnow_iso
from .control import ControlError, ControlService

# 서버 재기동 등으로 놓친 일정을 따라잡는 허용 범위(초)
CATCHUP_WINDOW_SEC = 3600


def _parse_hhmm(value: str) -> time:
    hour, _, minute = value.partition(":")
    return time(int(hour), int(minute))


def _weekdays(schedule: dict[str, Any]) -> set[int]:
    raw = schedule.get("days_of_week") or ""
    return {int(part) for part in raw.split(",") if part.strip() != ""}


def last_due_time(schedule: dict[str, Any], now_local: datetime) -> datetime | None:
    """now 기준으로 가장 최근에 도래한 실행 시각(사업장 표준시). 없으면 None."""
    run_time = _parse_hhmm(schedule["run_time"])
    schedule_type = schedule["schedule_type"]

    if schedule_type == "once":
        if not schedule.get("run_date"):
            return None
        run_date = datetime.strptime(schedule["run_date"], "%Y-%m-%d").date()
        due = datetime.combine(run_date, run_time, tzinfo=now_local.tzinfo)
        return due if due <= now_local else None

    if schedule_type == "weekly":
        allowed = _weekdays(schedule)
        if not allowed:
            return None
        for offset in range(0, 8):
            candidate_date = (now_local - timedelta(days=offset)).date()
            due = datetime.combine(candidate_date, run_time, tzinfo=now_local.tzinfo)
            if due <= now_local and due.weekday() in allowed:
                return due
        return None

    # daily
    due = datetime.combine(now_local.date(), run_time, tzinfo=now_local.tzinfo)
    if due > now_local:
        due -= timedelta(days=1)
    return due


def next_due_time(schedule: dict[str, Any], now_local: datetime) -> datetime | None:
    """다음 실행 예정 시각(사업장 표준시)."""
    run_time = _parse_hhmm(schedule["run_time"])
    schedule_type = schedule["schedule_type"]

    if schedule_type == "once":
        if not schedule.get("run_date"):
            return None
        run_date = datetime.strptime(schedule["run_date"], "%Y-%m-%d").date()
        due = datetime.combine(run_date, run_time, tzinfo=now_local.tzinfo)
        return due if due > now_local else None

    if schedule_type == "weekly":
        allowed = _weekdays(schedule)
        if not allowed:
            return None
        for offset in range(0, 8):
            candidate_date = (now_local + timedelta(days=offset)).date()
            due = datetime.combine(candidate_date, run_time, tzinfo=now_local.tzinfo)
            if due > now_local and due.weekday() in allowed:
                return due
        return None

    due = datetime.combine(now_local.date(), run_time, tzinfo=now_local.tzinfo)
    if due <= now_local:
        due += timedelta(days=1)
    return due


def schedule_label(schedule: dict[str, Any]) -> str:
    """화면 표시용 일정 문자열. 예) 매일 10:55 / 월,수,금 14:00"""
    schedule_type = schedule["schedule_type"]
    if schedule_type == "weekly":
        return f"{days_label(schedule.get('days_of_week'))} {schedule['run_time']}".strip()
    if schedule_type == "once":
        return f"{schedule.get('run_date', '')} {schedule['run_time']}".strip()
    return f"{SCHEDULE_TYPE_LABELS.get(schedule_type, schedule_type)} {schedule['run_time']}"


class ScheduleEngine:
    def __init__(self, db: Database, control: ControlService | None = None) -> None:
        self.db = db
        self.control = control or ControlService(db)

    def due_schedules(
        self,
        site_id: int = 1,
        now_local: datetime | None = None,
        tz_name: str | None = None,
    ) -> list[tuple[dict[str, Any], datetime]]:
        now_local = now_local or local_now(tz_name)
        due_list: list[tuple[dict[str, Any], datetime]] = []
        for schedule in schedule_repo.list_schedules(self.db, site_id, enabled_only=True):
            due = last_due_time(schedule, now_local)
            if due is None:
                continue
            if (now_local - due).total_seconds() > CATCHUP_WINDOW_SEC:
                continue
            last_run = parse_iso(schedule.get("last_run_at"))
            if last_run and last_run >= due.astimezone(last_run.tzinfo):
                continue
            due_list.append((schedule, due))
        return due_list

    def run_once(
        self,
        site_id: int = 1,
        now_local: datetime | None = None,
        tz_name: str | None = None,
    ) -> list[dict[str, Any]]:
        now_local = now_local or local_now(tz_name)
        now_iso = to_iso(now_local)
        executed: list[dict[str, Any]] = []

        for schedule, due in self.due_schedules(site_id, now_local, tz_name):
            try:
                result = self.control.execute(
                    schedule["device_id"],
                    schedule["action"],
                    source="schedule",
                    rule_id=schedule["id"],
                    now_iso=now_iso,
                )
            except ControlError as exc:
                executed.append({"schedule_id": schedule["id"], "error": str(exc)})
                continue

            schedule_repo.mark_run(self.db, schedule["id"], now_iso)
            executed.append(
                {
                    "schedule_id": schedule["id"],
                    "schedule_name": schedule["name"],
                    "device_id": schedule["device_id"],
                    "device_name": schedule["device_name"],
                    "action": schedule["action"],
                    "action_label": action_label(schedule["action"]),
                    "due_at": due.isoformat(),
                    "changed": result.changed,
                }
            )
        return executed


def decorate(schedule: dict[str, Any], tz_name: str | None = None) -> dict[str, Any]:
    """API 응답용 표시 항목을 덧붙인다."""
    now_local = local_now(tz_name)
    nxt = next_due_time(schedule, now_local)
    enriched = dict(schedule)
    enriched["schedule_label"] = schedule_label(schedule)
    enriched["action_label"] = action_label(schedule["action"])
    enriched["next_run_at"] = to_iso(nxt.astimezone(site_tz(tz_name))) if nxt else None
    enriched["enabled"] = bool(schedule["enabled"])
    return enriched
