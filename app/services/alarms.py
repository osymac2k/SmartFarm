"""알람 평가 서비스 (임계치 위반 감지)."""

from __future__ import annotations

from datetime import timedelta
from typing import Any

from ..db import Database
from ..domain import LEVEL_LABELS
from ..repositories import alarms as alarm_repo
from ..repositories import sensors as sensor_repo
from ..timeutil import parse_iso, to_iso, utcnow, utcnow_iso
from .automation import OPERATORS

# 동일 임계치 재알람 최소 간격(초)
ALARM_COOLDOWN_SEC = 60


def format_message(threshold: dict[str, Any], value: float) -> str:
    unit = threshold.get("unit") or ""
    return f"{threshold['sensor_name']} {value:g}{unit}"


class AlarmService:
    def __init__(self, db: Database, cooldown_sec: int = ALARM_COOLDOWN_SEC) -> None:
        self.db = db
        self.cooldown_sec = cooldown_sec

    def run_once(self, site_id: int = 1, now_iso: str | None = None) -> list[dict[str, Any]]:
        now_iso = now_iso or utcnow_iso()
        now = parse_iso(now_iso) or utcnow()
        latest = sensor_repo.fresh_value_map(self.db, now, site_id)
        raised: list[dict[str, Any]] = []

        for threshold in alarm_repo.list_thresholds(self.db, site_id):
            reading = latest.get(threshold["sensor_id"])
            if not reading or reading.get("value") is None:
                continue

            op = OPERATORS.get(threshold["operator"])
            if op is None or not op(float(reading["value"]), float(threshold["value_num"])):
                continue

            last = alarm_repo.last_alarm_for_threshold(self.db, threshold["id"])
            last_at = parse_iso(last.get("occurred_at")) if last else None
            if last_at and abs((now - last_at).total_seconds()) < self.cooldown_sec:
                continue

            message = threshold.get("message") or format_message(threshold, float(reading["value"]))
            alarm_id = alarm_repo.insert_alarm(
                self.db,
                sensor_id=threshold["sensor_id"],
                level=threshold["level"],
                message=message,
                occurred_at=now_iso,
                value=float(reading["value"]),
                threshold_id=threshold["id"],
            )
            raised.append(
                {
                    "alarm_id": alarm_id,
                    "sensor_id": threshold["sensor_id"],
                    "sensor_name": threshold["sensor_name"],
                    "level": threshold["level"],
                    "level_label": LEVEL_LABELS.get(threshold["level"], threshold["level"]),
                    "value": float(reading["value"]),
                    "message": message,
                }
            )
        return raised

    def backfill(self, site_id: int = 1, start_iso: str | None = None) -> int:
        """과거 계측값을 훑어 알람 이력을 만든다(시드/데모용)."""
        start_iso = start_iso or to_iso(utcnow() - timedelta(hours=24))
        created = 0
        for threshold in alarm_repo.list_thresholds(self.db, site_id):
            operator = threshold["operator"]
            if operator not in OPERATORS:  # 화이트리스트 밖의 연산자는 무시
                continue
            rows = self.db.query(
                f"""
                SELECT measured_at, value
                  FROM sensor_reading
                 WHERE sensor_id = ? AND measured_at >= ?
                   AND {sensor_repo.IS_NUMBER} AND value {operator} ?
                 ORDER BY measured_at
                """,
                (threshold["sensor_id"], start_iso, threshold["value_num"]),
            )
            last_at = None
            for row in rows:
                occurred = parse_iso(row["measured_at"])
                if occurred is None:
                    continue
                if last_at and (occurred - last_at).total_seconds() < self.cooldown_sec:
                    continue
                message = threshold.get("message") or format_message(threshold, float(row["value"]))
                alarm_repo.insert_alarm(
                    self.db,
                    sensor_id=threshold["sensor_id"],
                    level=threshold["level"],
                    message=message,
                    occurred_at=row["measured_at"],
                    value=float(row["value"]),
                    threshold_id=threshold["id"],
                )
                last_at = occurred
                created += 1
        return created
