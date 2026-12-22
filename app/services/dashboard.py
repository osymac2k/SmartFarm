"""대시보드 조회 서비스 - 화면 1장을 구성하는 데이터를 모아준다."""

from __future__ import annotations

from datetime import datetime, timedelta
from typing import Any

from ..db import Database
from ..domain import (
    LEVEL_LABELS,
    SENSOR_TYPE_ICONS,
    SOURCE_LABELS,
    action_label,
    is_active_state,
    state_label,
)
from ..repositories import alarms as alarm_repo
from ..repositories import automation as rule_repo
from ..repositories import devices as device_repo
from ..repositories import logs as log_repo
from ..repositories import notices as notice_repo
from ..repositories import schedules as schedule_repo
from ..repositories import sensors as sensor_repo
from ..repositories import sites as site_repo
from ..repositories import weather as weather_repo
from ..timeutil import local_now, to_iso, utcnow, utcnow_iso
from .automation import condition_text
from .scheduler import decorate as decorate_schedule

FORECAST_DAY_LABELS = ("오늘", "내일", "모레")


def _decorate_sensor(row: dict[str, Any]) -> dict[str, Any]:
    value = row.get("value")
    if row.get("value_kind") == "state":
        display = row.get("state_text") or "-"
    elif value is None:
        display = "-"
    else:
        decimals = 2 if row.get("sensor_type") == "ec" else 1
        display = f"{float(value):.{decimals}f}{row.get('unit') or ''}"
    return {
        "sensor_id": row["sensor_id"] if "sensor_id" in row else row["id"],
        "code": row["code"],
        "name": row["name"],
        "sensor_type": row["sensor_type"],
        "scope": row["scope"],
        "unit": row.get("unit") or "",
        "value": value,
        "state_text": row.get("state_text"),
        "display": display,
        "icon": SENSOR_TYPE_ICONS.get(row["sensor_type"], "gauge"),
        "house_id": row.get("house_id"),
        "house_name": row.get("house_name"),
        "measured_at": row.get("measured_at"),
    }


def _decorate_device(row: dict[str, Any]) -> dict[str, Any]:
    return {
        "id": row["id"],
        "code": row["code"],
        "name": row["name"],
        "device_type": row["device_type"],
        "control_kind": row["control_kind"],
        "state": row["state"],
        "state_label": state_label(row["state"]),
        "active": is_active_state(row["state"]),
        "house_id": row["house_id"],
        "house_name": row["house_name"],
        "is_quick": bool(row["is_quick"]),
        "updated_at": row["updated_at"],
    }


def _decorate_rule(row: dict[str, Any]) -> dict[str, Any]:
    return {
        "id": row["id"],
        "name": row["name"],
        "house_id": row["house_id"],
        "house_name": row["house_name"],
        "device_id": row["device_id"],
        "device_name": row["device_name"],
        "condition_text": condition_text(row),
        "action": row["action"],
        "action_label": action_label(row["action"]),
        "enabled": bool(row["enabled"]),
        "last_fired_at": row["last_fired_at"],
        "conditions": row.get("conditions", []),
    }


def _decorate_alarm(row: dict[str, Any]) -> dict[str, Any]:
    return {
        "id": row["id"],
        "sensor_id": row["sensor_id"],
        "sensor_name": row["sensor_name"],
        "level": row["level"],
        "level_label": LEVEL_LABELS.get(row["level"], row["level"]),
        "value": row["value"],
        "unit": row.get("unit") or "",
        "message": row["message"],
        "occurred_at": row["occurred_at"],
        "acknowledged": row["acknowledged_at"] is not None,
    }


def _decorate_log(row: dict[str, Any]) -> dict[str, Any]:
    return {
        "id": row["id"],
        "device_id": row["device_id"],
        "device_name": row["device_name"],
        "house_name": row["house_name"],
        "action": row["action"],
        "action_label": action_label(row["action"]),
        "source": row["source"],
        "source_label": SOURCE_LABELS.get(row["source"], row["source"]),
        "result": row["result"],
        "actor": row["actor"],
        "message": row["message"],
        "created_at": row["created_at"],
    }


class DashboardService:
    def __init__(self, db: Database) -> None:
        self.db = db

    # -- 개별 섹션 ----------------------------------------------------
    def sensors(self, site_id: int = 1) -> dict[str, Any]:
        rows = [_decorate_sensor(row) for row in sensor_repo.latest_values(self.db, site_id)]
        external = [row for row in rows if row["scope"] == "external"]
        houses = site_repo.list_houses(self.db, site_id)
        internal = [
            {
                "house_id": house["id"],
                "house_name": house["name"],
                "crop": house["crop"],
                "sensors": [row for row in rows if row["house_id"] == house["id"]],
            }
            for house in houses
        ]
        return {"external": external, "internal": internal, "all": rows}

    def weather(self, site_id: int = 1, tz_name: str | None = None) -> dict[str, Any]:
        current = weather_repo.get_current(self.db, site_id)
        today = local_now(tz_name).date().isoformat()
        forecast = weather_repo.list_forecast(self.db, site_id, from_date=today, limit=3)
        for index, row in enumerate(forecast):
            row["day_label"] = FORECAST_DAY_LABELS[index] if index < len(FORECAST_DAY_LABELS) else row["forecast_date"]
        return {"current": current, "forecast": forecast}

    def today_summary(self, site_id: int = 1, tz_name: str | None = None) -> dict[str, Any]:
        """금일 요약 - 외부 기온/습도 평균, 강수, 일사량 (전일 대비 추세 포함)."""
        now_local = local_now(tz_name)
        today_start = to_iso(now_local.replace(hour=0, minute=0, second=0, microsecond=0))
        yesterday_start = to_iso(
            (now_local - timedelta(days=1)).replace(hour=0, minute=0, second=0, microsecond=0)
        )

        def averages(start: str, end: str | None) -> dict[str, Any]:
            end_clause = "AND r.measured_at < ?" if end else ""
            params: list[Any] = [site_id, start]
            if end:
                params.append(end)
            row = self.db.query_one(
                f"""
                SELECT ROUND(AVG(CASE WHEN s.sensor_type = 'temperature' THEN r.value END), 1) AS avg_temp,
                       ROUND(AVG(CASE WHEN s.sensor_type = 'humidity'    THEN r.value END), 1) AS avg_humidity,
                       ROUND(SUM(CASE WHEN s.sensor_type = 'rain'  THEN r.value ELSE 0 END), 1) AS rain_ticks,
                       ROUND(SUM(CASE WHEN s.sensor_type = 'solar' THEN r.value ELSE 0 END), 1) AS solar_sum
                  FROM sensor_reading r
                  JOIN sensor s ON s.id = r.sensor_id
                 WHERE s.site_id = ? AND s.scope = 'external' AND r.measured_at >= ? {end_clause}
                   AND r.{sensor_repo.IS_NUMBER}
                """,
                params,
            )
            return row or {}

        today = averages(today_start, None)
        yesterday = averages(yesterday_start, today_start)

        def trend(current: float | None, previous: float | None) -> str:
            if current is None or previous is None:
                return "flat"
            if current > previous + 0.05:
                return "up"
            if current < previous - 0.05:
                return "down"
            return "flat"

        rain_ticks = today.get("rain_ticks") or 0
        solar_sum = today.get("solar_sum") or 0
        return {
            "avg_temperature": today.get("avg_temp"),
            "avg_humidity": today.get("avg_humidity"),
            "temperature_trend": trend(today.get("avg_temp"), yesterday.get("avg_temp")),
            "humidity_trend": trend(today.get("avg_humidity"), yesterday.get("avg_humidity")),
            "precipitation_label": "강수있음" if rain_ticks else "강수없음",
            "solar_label": f"{solar_sum:g}W/m²" if solar_sum else "일사량없음",
        }

    def counts(self, site_id: int = 1) -> dict[str, int]:
        return {
            "houses": len(site_repo.list_houses(self.db, site_id)),
            "sensors": len(sensor_repo.list_sensors(self.db, site_id)),
            "automations": rule_repo.count_rules(self.db, site_id),
            "schedules": schedule_repo.count_schedules(self.db, site_id),
            "devices": len(device_repo.list_devices(self.db, site_id)),
        }

    def health(self, site_id: int = 1) -> dict[str, Any]:
        """센서 수신 지연 여부로 시스템 상태를 판단한다. 센서가 하나라도 끊기면 정상이 아니다."""
        latest = sensor_repo.latest_values(self.db, site_id)
        timestamps = [row["measured_at"] for row in latest if row.get("measured_at")]
        newest = max(timestamps) if timestamps else None
        state, label = "normal", "정상"
        stale_sensors = [row["name"] for row in latest]
        if newest is None:
            state, label = "unknown", "데이터없음"
        else:
            now = utcnow()
            stale_sensors = [
                row["name"]
                for row in latest
                if row["value"] is None or not sensor_repo.is_fresh(row["measured_at"], now)
            ]
            if stale_sensors:
                state, label = "stale", "수신지연"
        return {
            "state": state,
            "label": label,
            "last_reading_at": newest,
            "stale_sensors": stale_sensors,
            "server_label": "정상",
            "unacknowledged_alarms": alarm_repo.count_unacknowledged(self.db, site_id),
        }

    # -- 전체 페이로드 ------------------------------------------------
    def snapshot(self, site_id: int = 1, user: dict[str, Any] | None = None) -> dict[str, Any]:
        site = site_repo.get_site(self.db, site_id)
        if site is None:
            raise LookupError(f"사업장을 찾을 수 없습니다: id={site_id}")
        tz_name = site["timezone"]
        now_local = local_now(tz_name)

        alarms = alarm_repo.list_alarms(self.db, site_id, limit=20)
        today_start = to_iso(now_local.replace(hour=0, minute=0, second=0, microsecond=0))

        return {
            "server_time": utcnow_iso(),
            "local_time": now_local.isoformat(),
            "site": {
                "id": site["id"],
                "code": site["code"],
                "name": site["name"],
                "timezone": tz_name,
                "houses": site_repo.list_houses(self.db, site_id),
            },
            "user": {key: user[key] for key in ("username", "display_name", "role")} if user else None,
            "status": self.health(site_id),
            "weather": self.weather(site_id, tz_name),
            "notices": notice_repo.list_notices(self.db, site_id, limit=8),
            "alarms": [_decorate_alarm(row) for row in alarms],
            "quick_controls": [
                _decorate_device(row) for row in device_repo.list_devices(self.db, site_id, quick_only=True)
            ],
            "devices": [_decorate_device(row) for row in device_repo.list_devices(self.db, site_id)],
            "sensors": self.sensors(site_id),
            "automations": [_decorate_rule(row) for row in rule_repo.list_rules(self.db, site_id)],
            "schedules": [
                decorate_schedule(row, tz_name) for row in schedule_repo.list_schedules(self.db, site_id)
            ],
            "logs": [
                _decorate_log(row)
                for row in log_repo.list_logs(self.db, site_id, limit=20, since_iso=today_start)
            ],
            "summary": self.counts(site_id),
            "today": self.today_summary(site_id, tz_name),
        }
