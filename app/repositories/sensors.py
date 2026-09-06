"""센서 및 계측값 SQL."""

from __future__ import annotations

from typing import Any, Iterable, Sequence

from ..db import Database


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


def latest_values(db: Database, site_id: int = 1) -> list[dict[str, Any]]:
    """센서별 최신 계측값 (뷰 v_sensor_latest 사용)."""
    return db.query(
        """
        SELECT v.*, h.name AS house_name
          FROM v_sensor_latest v
          LEFT JOIN house h ON h.id = v.house_id
         WHERE v.site_id = ?
         ORDER BY v.scope ASC, v.house_id, v.sort_order, v.sensor_id
        """,
        (site_id,),
    )


def latest_value_map(db: Database, site_id: int = 1) -> dict[int, dict[str, Any]]:
    return {row["sensor_id"]: row for row in latest_values(db, site_id)}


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
        """
        SELECT MIN(measured_at) AS measured_at,
               ROUND(AVG(value), 2) AS value,
               ROUND(MIN(value), 2) AS min_value,
               ROUND(MAX(value), 2) AS max_value,
               COUNT(*) AS samples
          FROM sensor_reading
         WHERE sensor_id = ? AND measured_at >= ?
         GROUP BY CAST(strftime('%s', measured_at) / (? * 60) AS INTEGER)
         ORDER BY measured_at
        """,
        (sensor_id, start_iso, bucket_minutes),
    )


def stats_since(db: Database, sensor_id: int, start_iso: str) -> dict[str, Any] | None:
    return db.query_one(
        """
        SELECT COUNT(*)               AS samples,
               ROUND(AVG(value), 2)   AS avg_value,
               ROUND(MIN(value), 2)   AS min_value,
               ROUND(MAX(value), 2)   AS max_value
          FROM sensor_reading
         WHERE sensor_id = ? AND measured_at >= ?
        """,
        (sensor_id, start_iso),
    )


def purge_readings_before(db: Database, cutoff_iso: str) -> int:
    return db.execute("DELETE FROM sensor_reading WHERE measured_at < ?", (cutoff_iso,))
