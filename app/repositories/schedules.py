"""일정 제어 SQL."""

from __future__ import annotations

from typing import Any

from ..db import Database


SCHEDULE_SELECT = """
    SELECT s.id, s.house_id, s.device_id, s.name, s.action, s.schedule_type,
           s.run_time, s.run_date, s.days_of_week, s.duration_min, s.enabled,
           s.last_run_at, s.sort_order, s.armed_at, s.created_at,
           h.name AS house_name,
           d.name AS device_name, d.control_kind
      FROM schedule_rule s
      JOIN house  h ON h.id = s.house_id
      JOIN device d ON d.id = s.device_id
"""


def list_schedules(db: Database, site_id: int = 1, enabled_only: bool = False) -> list[dict[str, Any]]:
    sql = SCHEDULE_SELECT + " WHERE h.site_id = ?"
    params: list[Any] = [site_id]
    if enabled_only:
        sql += " AND s.enabled = 1"
    sql += " ORDER BY s.sort_order, s.id"
    return db.query(sql, params)


def get_schedule(db: Database, schedule_id: int) -> dict[str, Any] | None:
    return db.query_one(SCHEDULE_SELECT + " WHERE s.id = ?", (schedule_id,))


def create_schedule(
    db: Database,
    house_id: int,
    device_id: int,
    name: str,
    action: str,
    run_time: str,
    schedule_type: str = "daily",
    days_of_week: str | None = None,
    run_date: str | None = None,
    duration_min: int | None = None,
    enabled: bool = True,
    sort_order: int = 0,
) -> int:
    return db.execute(
        """
        INSERT INTO schedule_rule
            (house_id, device_id, name, action, schedule_type, run_time, run_date,
             days_of_week, duration_min, enabled, sort_order)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        (
            house_id, device_id, name, action, schedule_type, run_time, run_date,
            days_of_week, duration_min, int(enabled), sort_order,
        ),
    )


def set_enabled(db: Database, schedule_id: int, enabled: bool, now_iso: str) -> None:
    """사용 여부 변경. 새로 켜면 그 이전에 지난 실행 시각은 따라잡지 않는다."""
    db.execute(
        """
        UPDATE schedule_rule
           SET armed_at = CASE WHEN enabled = 0 AND ? = 1 THEN ? ELSE armed_at END,
               enabled = ?
         WHERE id = ?
        """,
        (int(enabled), now_iso, int(enabled), schedule_id),
    )


def mark_run(db: Database, schedule_id: int, run_at: str) -> None:
    db.execute("UPDATE schedule_rule SET last_run_at = ? WHERE id = ?", (run_at, schedule_id))


def delete_schedule(db: Database, schedule_id: int) -> None:
    db.execute("DELETE FROM schedule_rule WHERE id = ?", (schedule_id,))


def count_schedules(db: Database, site_id: int = 1) -> int:
    return int(
        db.scalar(
            """
            SELECT COUNT(*) FROM schedule_rule s
              JOIN house h ON h.id = s.house_id
             WHERE h.site_id = ?
            """,
            (site_id,),
        )
        or 0
    )
