"""센서 및 계측값 SQL."""

from __future__ import annotations

import math
from datetime import datetime, timedelta
from typing import Any, Iterable, Sequence

from ..config import settings
from ..db import Database
from ..domain import rain_state_text
from ..timeutil import parse_iso, to_iso, utcnow


def list_sensors(db: Database, site_id: int = 1, scope: str | None = None) -> list[dict[str, Any]]:
    sql = """
        SELECT s.id, s.site_id, s.house_id, s.code, s.name, s.sensor_type, s.scope,
               s.unit, s.value_kind, s.min_value, s.max_value, s.sort_order,
               h.name AS house_name
          FROM sensor s
          LEFT JOIN house h ON h.id = s.house_id
         WHERE s.site_id = ? AND s.is_active = 1
    """
    params: list[Any] = [site_id]
    if scope:
        sql += " AND s.scope = ?"
        params.append(scope)
    sql += " ORDER BY s.scope ASC, s.house_id, s.sort_order, s.id"
    return db.query(sql, params)


def get_sensor(db: Database, sensor_id: int) -> dict[str, Any] | None:
    return db.query_one(
        """
        SELECT s.*, h.name AS house_name
          FROM sensor s
          LEFT JOIN house h ON h.id = s.house_id
         WHERE s.id = ?
        """,
        (sensor_id,),
    )


def get_sensor_by_code(db: Database, code: str, site_id: int = 1) -> dict[str, Any] | None:
    return db.query_one(
        "SELECT * FROM sensor WHERE site_id = ? AND code = ?",
        (site_id, code),
    )


def latest_values(db: Database, site_id: int = 1, now: datetime | None = None) -> list[dict[str, Any]]:
    """센서별 최신 계측값.

    제어에 쓸 수 있는 시간 범위 안에서는 마지막에 들어온 값을 쓴다. 시계가 뒤로 바로잡힌 뒤에도
    앞선 시각으로 저장된 이전 값이 새 값을 가리지 않는다. 범위 안에 없으면 그 이전의 최신값을 보여준다.
    """
    now = now or utcnow()
    limit = timedelta(seconds=settings.stale_limit_seconds)
    oldest, newest = to_iso(now - limit), to_iso(now + limit)
    rows = db.query(
        """
        SELECT s.id AS sensor_id, s.site_id, s.house_id, s.code, s.name, s.sensor_type, s.scope,
               s.unit, s.value_kind, s.sort_order, r.value, r.state_text, r.measured_at,
               h.name AS house_name
          FROM sensor s
          LEFT JOIN sensor_reading r
                 ON r.id = COALESCE(
                        (SELECT MAX(r2.id) FROM sensor_reading r2
                          WHERE r2.sensor_id = s.id AND r2.measured_at BETWEEN ? AND ?),
                        (SELECT r2.id FROM sensor_reading r2
                          WHERE r2.sensor_id = s.id AND r2.measured_at < ?
                          ORDER BY r2.measured_at DESC, r2.id DESC
                          LIMIT 1))
          LEFT JOIN house h ON h.id = s.house_id
         WHERE s.site_id = ? AND s.is_active = 1
         ORDER BY s.scope ASC, s.house_id, s.sort_order, s.id
        """,
        (oldest, newest, oldest, site_id),
    )
    for row in rows:
        # SQLite 는 숫자 열에도 'ERR' 같은 문자열을 저장한다. 숫자가 아니면 값이 없는 것으로 본다.
        if not isinstance(row["value"], (int, float)) or not math.isfinite(row["value"]):
            row["value"] = row["state_text"] = None
        # 외부 수집기가 0/1 만 적재해도 감우 조건과 화면이 동작하도록 상태 문자열을 채운다.
        elif row["sensor_type"] == "rain" and not row["state_text"]:
            row["state_text"] = rain_state_text(row["value"])
    return rows


def latest_value_map(
    db: Database, site_id: int = 1, now: datetime | None = None
) -> dict[int, dict[str, Any]]:
    return {row["sensor_id"]: row for row in latest_values(db, site_id, now)}


def is_fresh(measured_at: str | None, now: datetime) -> bool:
    """제어에 써도 될 만큼 최근 값인지. 시각이 없거나 깨졌거나 크게 어긋난 값도 믿지 않는다."""
    moment = parse_iso(measured_at)
    return moment is not None and abs((now - moment).total_seconds()) <= settings.stale_limit_seconds


def fresh_value_map(db: Database, now: datetime, site_id: int = 1) -> dict[int, dict[str, Any]]:
    """제어·알람 판단용 최신값. 오래된 값은 '값 없음'으로 취급한다."""
    return {
        sensor_id: row
        for sensor_id, row in latest_value_map(db, site_id, now).items()
        if row["value"] is not None and is_fresh(row["measured_at"], now)
    }


def insert_reading(
    db: Database,
    sensor_id: int,
    measured_at: str,
    value: float,
    state_text: str | None = None,
) -> int:
    return db.execute(
        "INSERT INTO sensor_reading (sensor_id, measured_at, value, state_text) VALUES (?, ?, ?, ?)",
        (sensor_id, measured_at, value, state_text),
    )


def insert_readings(db: Database, rows: Iterable[Sequence[Any]]) -> int:
    return db.execute_many(
        "INSERT INTO sensor_reading (sensor_id, measured_at, value, state_text) VALUES (?, ?, ?, ?)",
        rows,
    )


# SQLite 는 숫자 열에도 'ERR' 같은 문자열을 저장하고 평균에서는 0 으로 센다. 유한한 숫자만 골라낸다.
IS_NUMBER = "value BETWEEN -1e300 AND 1e300"


def readings(
    db: Database,
    sensor_id: int,
    start_iso: str,
    end_iso: str | None = None,
    limit: int = 2000,
) -> list[dict[str, Any]]:
    sql = """
        SELECT measured_at, value, state_text
          FROM sensor_reading
         WHERE sensor_id = ? AND measured_at >= ?
    """
    params: list[Any] = [sensor_id, start_iso]
    if end_iso:
        sql += " AND measured_at <= ?"
        params.append(end_iso)
    sql += " ORDER BY measured_at LIMIT ?"
    params.append(limit)
    return db.query(sql, params)


def downsampled_readings(
    db: Database,
    sensor_id: int,
    start_iso: str,
    bucket_minutes: int = 10,
) -> list[dict[str, Any]]:
    """구간 평균으로 다운샘플링한 시계열 (차트용)."""
    return db.query(
        f"""
        SELECT MIN(measured_at) AS measured_at,
               ROUND(AVG(value), 2) AS value,
               ROUND(MIN(value), 2) AS min_value,
               ROUND(MAX(value), 2) AS max_value,
               COUNT(*) AS samples
          FROM sensor_reading
         WHERE sensor_id = ? AND measured_at >= ? AND {IS_NUMBER}
         GROUP BY CAST(strftime('%s', measured_at) / (? * 60) AS INTEGER)
         ORDER BY measured_at
        """,
        (sensor_id, start_iso, bucket_minutes),
    )


def stats_since(db: Database, sensor_id: int, start_iso: str) -> dict[str, Any] | None:
    return db.query_one(
        f"""
        SELECT COUNT(*)               AS samples,
               ROUND(AVG(value), 2)   AS avg_value,
               ROUND(MIN(value), 2)   AS min_value,
               ROUND(MAX(value), 2)   AS max_value
          FROM sensor_reading
         WHERE sensor_id = ? AND measured_at >= ? AND {IS_NUMBER}
        """,
        (sensor_id, start_iso),
    )


def purge_readings_before(db: Database, cutoff_iso: str, limit: int) -> int:
    """오래된 계측값을 limit 건까지 지우고 지운 건수를 돌려준다."""
    with db.transaction() as conn:
        return conn.execute(
            """
            DELETE FROM sensor_reading
             WHERE id IN (
                   SELECT r.id
                     FROM sensor s
                    CROSS JOIN sensor_reading r ON r.sensor_id = s.id AND r.measured_at < ?
                    LIMIT ?)
            """,
            (cutoff_iso, limit),
        ).rowcount
