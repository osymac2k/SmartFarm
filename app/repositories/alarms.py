"""알람 SQL."""

from __future__ import annotations

from typing import Any

from ..db import Database


def list_thresholds(db: Database, site_id: int = 1, enabled_only: bool = True) -> list[dict[str, Any]]:
    sql = """
        SELECT t.id, t.sensor_id, t.level, t.operator, t.value_num, t.message, t.enabled,
               s.name AS sensor_name, s.unit, s.house_id
          FROM alarm_threshold t
          JOIN sensor s ON s.id = t.sensor_id
         WHERE s.site_id = ?
    """
    params: list[Any] = [site_id]
    if enabled_only:
        sql += " AND t.enabled = 1"
    sql += " ORDER BY t.sensor_id, t.id"
    return db.query(sql, params)


def insert_alarm(
    db: Database,
    sensor_id: int,
    level: str,
    message: str,
    occurred_at: str,
    value: float | None = None,
    threshold_id: int | None = None,
) -> int:
    return db.execute(
        """
        INSERT INTO alarm (sensor_id, threshold_id, level, value, message, occurred_at)
        VALUES (?, ?, ?, ?, ?, ?)
        """,
        (sensor_id, threshold_id, level, value, message, occurred_at),
    )


def list_alarms(
    db: Database,
    site_id: int = 1,
    limit: int = 20,
    unacknowledged_only: bool = False,
) -> list[dict[str, Any]]:
    sql = """
        SELECT a.id, a.sensor_id, a.level, a.value, a.message, a.occurred_at, a.acknowledged_at,
               s.name AS sensor_name, s.unit, h.name AS house_name
          FROM alarm a
          JOIN sensor s ON s.id = a.sensor_id
          LEFT JOIN house h ON h.id = s.house_id
         WHERE s.site_id = ?
    """
    params: list[Any] = [site_id]
    if unacknowledged_only:
        sql += " AND a.acknowledged_at IS NULL"
    sql += " ORDER BY a.occurred_at DESC, a.id DESC LIMIT ?"
    params.append(limit)
    return db.query(sql, params)


def count_unacknowledged(db: Database, site_id: int = 1) -> int:
    return int(
        db.scalar(
            """
            SELECT COUNT(*) FROM alarm a
              JOIN sensor s ON s.id = a.sensor_id
             WHERE s.site_id = ? AND a.acknowledged_at IS NULL
            """,
            (site_id,),
        )
        or 0
    )


def acknowledge(db: Database, alarm_id: int, acknowledged_at: str) -> None:
    db.execute(
        "UPDATE alarm SET acknowledged_at = ? WHERE id = ? AND acknowledged_at IS NULL",
        (acknowledged_at, alarm_id),
    )


def acknowledge_all(db: Database, acknowledged_at: str, site_id: int = 1) -> int:
    return db.execute(
        """
        UPDATE alarm SET acknowledged_at = ?
         WHERE acknowledged_at IS NULL
           AND sensor_id IN (SELECT id FROM sensor WHERE site_id = ?)
        """,
        (acknowledged_at, site_id),
    )


def last_alarm_for_threshold(db: Database, threshold_id: int) -> dict[str, Any] | None:
    """마지막에 기록된 알람. 시계가 틀렸던 동안의 미래 시각이 계속 최신으로 남지 않게 기록 순서로 찾는다."""
    return db.query_one(
        "SELECT * FROM alarm WHERE threshold_id = ? ORDER BY id DESC LIMIT 1",
        (threshold_id,),
    )
