"""일정 제어 엔진 (시간 기반)."""

from __future__ import annotations

import logging
import math
from dataclasses import dataclass
from datetime import datetime, time, timedelta
from itertools import takewhile
from typing import Any, Callable

from ..db import Database
from ..domain import (
    SCHEDULE_TYPE_LABELS,
    action_label,
    days_label,
    is_active_state,
    resolve_state,
    run_minutes,
)
from ..repositories import logs as log_repo
from ..repositories import schedules as schedule_repo
from ..repositories import timers as timer_repo
from ..timeutil import UTC, local_now, parse_iso, to_iso
from .automation import AutomationEngine, condition_text
from .control import ControlError, ControlResult, ControlService, DeviceError

log = logging.getLogger("smartfarm.scheduler")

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
    def __init__(
        self,
        db: Database,
        control: ControlService | None = None,
        automation: AutomationEngine | None = None,
    ) -> None:
        self.db = db
        self.control = control or ControlService(db)
        self.automation = automation or AutomationEngine(db, self.control)
        self._reported: set[int] = set()

    def due_schedules(
        self,
        site_id: int = 1,
        now_local: datetime | None = None,
        tz_name: str | None = None,
    ) -> list[tuple[dict[str, Any], datetime]]:
        """실행할 일정과 그 실행 시각(UTC)."""
        now_local = now_local or local_now(tz_name)
        now = now_local.astimezone(UTC)  # 서머타임이 바뀌는 날에도 시간 차이를 바르게 계산한다
        due_list: list[tuple[dict[str, Any], datetime]] = []
        for schedule in schedule_repo.list_schedules(self.db, site_id, enabled_only=True):
            try:
                due = last_due_time(schedule, now_local)
                due = due and due.astimezone(UTC)
            except Exception as exc:  # 잘못 저장된 일정 하나가 다른 일정을 막지 않게 한다
                if schedule["id"] not in self._reported:
                    self._reported.add(schedule["id"])
                    log.warning("일정 %s 의 시각을 해석할 수 없어 건너뜁니다: %s", schedule["id"], exc)
                continue
            if due is None or not 0 <= (now - due).total_seconds() <= CATCHUP_WINDOW_SEC:
                continue
            last_run = parse_iso(schedule.get("last_run_at"))
            # 시계가 틀렸던 동안 기록된 먼 미래 시각은 실행한 것으로 치지 않는다
            if last_run and due <= last_run <= now + timedelta(seconds=CATCHUP_WINDOW_SEC):
                continue
            if due < _active_since(schedule, now):  # 등록하거나 다시 켜기 전에 지난 시각이다
                continue
            due_list.append((schedule, due))
        return due_list

    def run_once(
        self,
        site_id: int = 1,
        now_local: datetime | None = None,
        tz_name: str | None = None,
    ) -> list[dict[str, Any]]:
        """도래한 시작 동작을 먼저, 그다음 지속 시간이 끝난 종료 동작을 장비별로 처리한다."""
        now_local = now_local or local_now(tz_name)
        now = now_local.astimezone(UTC)
        executed: list[dict[str, Any]] = []

        def due_starts() -> dict[int, list[_Job]]:
            starts: dict[int, list[_Job]] = {}
            for schedule, due in self.due_schedules(site_id, now_local):
                starts.setdefault(schedule["device_id"], []).append(_Job.start(schedule, due))
            return starts

        def closing_rule(device_id: int) -> dict[str, Any] | None:
            return self.automation.closing_rules(site_id).get(device_id)

        # 앞선 장비의 응답을 기다리는 동안 사람이 장비나 일정을 바꿨을 수 있으므로, 장비 차례가 되면 다시 읽는다
        self._fix_far_timers(site_id, now)
        for device_id, jobs in due_starts().items():
            self._isolated(
                jobs[-1], executed,
                lambda: self._start(due_starts().get(device_id, []), closing_rule(device_id), now, executed),
            )
        for device_id, job in self._due_timers(site_id, now).items():
            self._isolated(
                job, executed,
                lambda: self._finish(self._due_timers(site_id, now).get(device_id), closing_rule(device_id), now, executed),
            )
        return executed

    def _start(
        self, jobs: list[_Job], rule: dict[str, Any] | None, now: datetime, executed: list[dict[str, Any]]
    ) -> None:
        """한 장비에 도래한 시작 동작을 처리한다. 여러 일정이 밀려 있어도 장비는 한 번만 움직인다."""
        allowed = []
        for job in sorted(jobs, key=lambda job: (job.at, job.schedule_id)):
            if rule and job.activates:
                schedule_repo.mark_run(self.db, job.schedule_id, to_iso(now))
                executed.append(self._reject(job, _closed_by(rule), now))
            else:
                allowed.append(job)
        if not allowed:
            return

        # 마지막 동작과 같은 방향으로 이어진 일정 중 가장 오래 유지하는 것을 실행한다
        together = takewhile(lambda job: job.activates == allowed[-1].activates, reversed(allowed))
        chosen = max(together, key=lambda job: run_minutes(job.schedule) or math.inf)
        try:
            result = self._execute(chosen, now)
        except DeviceError as exc:  # 실행한 것으로 치지 않고 다음 주기에 다시 시도한다
            executed.append({**chosen.describe(changed=False), "error": str(exc)})
            return
        except ControlError as exc:
            executed.append(self._reject(chosen, str(exc), now))
        else:
            executed.append(chosen.describe(changed=result.changed))
        with self.db.transaction():
            for job in allowed:
                schedule_repo.mark_run(self.db, job.schedule_id, to_iso(now))
                if job is not chosen:
                    self._log(job, "skipped", f"같은 때 실행된 '{chosen.schedule_name}' 일정을 따릅니다.", now)

    def _finish(
        self, job: _Job | None, rule: dict[str, Any] | None, now: datetime, executed: list[dict[str, Any]]
    ) -> None:
        """지속 시간이 끝난 장비를 되돌린다. 끄고 닫는 종료는 아무리 늦어도 실행한다."""
        if job is None:
            return
        reason = None
        if job.activates and rule:
            reason = _closed_by(rule)
        elif job.activates and (now - job.at).total_seconds() > CATCHUP_WINDOW_SEC:
            reason = "정해진 시각이 1시간 넘게 지나 실행하지 않았습니다."
        if reason is None:
            try:
                executed.append(job.describe(changed=self._execute(job, now).changed))
                return
            except DeviceError as exc:  # 예약이 남아 있으므로 다음 주기에 다시 시도한다
                executed.append({**job.describe(changed=False), "error": str(exc)})
                return
            except ControlError as exc:
                reason = str(exc)
        timer_repo.clear_timers(self.db, job.device_id)
        executed.append(self._reject(job, reason, now))

    def _due_timers(self, site_id: int, now: datetime) -> dict[int, _Job]:
        """시각이 된 종료 예약. 끄기와 다시 켜기가 함께 밀려 있으면 끄기만 한다."""
        due: dict[int, _Job] = {}
        for timer in timer_repo.list_timers(self.db, site_id):  # 장비별로 끄기가 먼저 나온다
            job = _Job.end(timer)
            if job.at <= now:
                due.setdefault(job.device_id, job)
        return due

    def _fix_far_timers(self, site_id: int, now: datetime) -> None:
        """시계가 틀렸던 동안 잡힌 예약이 정한 지속 시간보다 오래 남아 있지 않게 한다."""
        for timer in timer_repo.list_timers(self.db, site_id):
            latest = to_iso(now + timedelta(minutes=timer["duration_min"]))
            if parse_iso(timer["due_at"]) is None or timer["due_at"] > latest:
                timer_repo.move_timer(self.db, timer["device_id"], timer["activates"], latest)

    def _execute(self, job: _Job, now: datetime) -> ControlResult:
        return self.control.execute(
            job.device_id,
            job.action,
            source="schedule",
            rule_id=job.schedule_id,
            now_iso=to_iso(now),
            schedule=job.schedule,
        )

    def _isolated(self, job: _Job, executed: list[dict[str, Any]], run: Callable[[], None]) -> None:
        """장비 하나를 처리한다. 오류가 나도 다른 장비의 제어를 막지 않는다."""
        try:
            with self.control.exclusive(job.device_id):
                run()
        except Exception:
            log.exception("장비 %s 의 일정 처리 실패", job.device_id)
            executed.append({**job.describe(changed=False), "error": "처리 중 오류가 발생했습니다."})

    def _reject(self, job: _Job, reason: str, now: datetime) -> dict[str, Any]:
        self._log(job, "failed", reason, now)
        return {**job.describe(changed=False), "error": reason}

    def _log(self, job: _Job, result: str, message: str, now: datetime) -> None:
        log_repo.insert_log(
            self.db, job.device_id, job.action, "schedule", to_iso(now),
            rule_id=job.schedule_id, result=result, message=message,
        )


@dataclass(frozen=True)
class _Job:
    """도래한 일정의 시작 동작 또는 지속 시간이 끝난 뒤의 종료 동작."""

    device_id: int
    device_name: str
    schedule_id: int | None
    schedule_name: str
    action: str
    activates: bool
    at: datetime
    schedule: dict[str, Any] | None = None  # 시작 동작일 때만 있다

    @classmethod
    def start(cls, schedule: dict[str, Any], due: datetime) -> _Job:
        activates = is_active_state(resolve_state(schedule["action"], schedule["control_kind"]))
        return cls(
            schedule["device_id"], schedule["device_name"], schedule["id"], schedule["name"],
            schedule["action"], activates, due, schedule,
        )

    @classmethod
    def end(cls, timer: dict[str, Any]) -> _Job:
        return cls(
            timer["device_id"], timer["device_name"], timer["schedule_id"], timer["schedule_name"] or "삭제된 일정",
            timer["action"], bool(timer["activates"]), parse_iso(timer["due_at"]),
        )

    def describe(self, changed: bool) -> dict[str, Any]:
        return {
            "schedule_id": self.schedule_id,
            "schedule_name": self.schedule_name,
            "device_id": self.device_id,
            "device_name": self.device_name,
            "action": self.action,
            "action_label": action_label(self.action),
            "due_at": to_iso(self.at),
            "is_end": self.schedule is None,
            "changed": changed,
        }


def _closed_by(rule: dict[str, Any]) -> str:
    return f"자동 제어 조건({condition_text(rule)})이 충족되어 실행하지 않았습니다."


def _active_since(schedule: dict[str, Any], now: datetime) -> datetime:
    """마지막으로 등록하거나 다시 켠 시각. 시계가 틀렸던 동안 기록된 먼 미래 시각은 무시한다.

    now 는 주기가 시작된 시각이라, 느린 장비를 기다리는 동안 다시 켠 일정의 시각은 now 보다 조금 늦다.
    """
    latest = now + timedelta(seconds=CATCHUP_WINDOW_SEC)
    moments = [parse_iso(schedule["created_at"]), parse_iso(schedule["armed_at"])]
    return max((moment for moment in moments if moment and moment <= latest), default=datetime.min.replace(tzinfo=UTC))


def decorate(schedule: dict[str, Any], tz_name: str | None = None) -> dict[str, Any]:
    """API 응답용 표시 항목을 덧붙인다."""
    try:
        nxt = next_due_time(schedule, local_now(tz_name))
        nxt = nxt and to_iso(nxt)
    except (ValueError, OverflowError):  # 잘못 저장된 일정이 있어도 목록은 보여야 지울 수 있다
        nxt = None
    enriched = {key: value for key, value in schedule.items() if key not in {"armed_at", "created_at"}}
    enriched["schedule_label"] = schedule_label(schedule)
    enriched["action_label"] = action_label(schedule["action"])
    enriched["next_run_at"] = nxt
    enriched["enabled"] = bool(schedule["enabled"])
    return enriched
