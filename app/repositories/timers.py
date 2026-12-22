"""지속 시간이 끝났을 때 할 동작의 예약 SQL."""

from __future__ import annotations

from typing import Any

from ..db import Database


TIMER_SELECT = """
    SELECT t.device_id, t.activates, t.action, t.due_at, t.duration_min, t.schedule_id,
           s.name AS schedule_name, d.name AS device_name
      FROM device_timer t
      JOIN device d ON d.id = t.device_id
      JOIN house  h ON h.id = d.house_id
      LEFT JOIN schedule_rule s ON s.id = t.schedule_id
"""


def list_timers(db: Database, site_id: int = 1) -> list[dict[str, Any]]:
    return db.query(TIMER_SELECT + " WHERE h.site_id = ? ORDER BY t.device_id, t.activates", (site_id,))


def get_timer(db: Database, device_id: int, activates: bool) -> dict[str, Any] | None:
    return db.query_one(
        TIMER_SELECT + " WHERE t.device_id = ? AND t.activates = ?", (device_id, int(activates))
    )


def set_timer(
    db: Database,
    device_id: int,
    activates: bool,
    action: str,
    due_at: str,
    duration_min: int,
    schedule_id: int | None,
) -> None:
    """예약을 저장한다. 장비의 응답을 기다리는 동안 지워진 일정이어도 예약은 남긴다."""
    db.execute(
        """
        INSERT OR REPLACE INTO device_timer (device_id, activates, action, due_at, duration_min, schedule_id)
        VALUES (?, ?, ?, ?, ?, (SELECT id FROM schedule_rule WHERE id = ?))
        """,
        (device_id, int(activates), action, due_at, duration_min, schedule_id),
    )


def move_timer(db: Database, device_id: int, activates: bool, due_at: str) -> None:
    db.execute(
        "UPDATE device_timer SET due_at = ? WHERE device_id = ? AND activates = ?",
        (due_at, device_id, int(activates)),
    )


def clear_timer(db: Database, device_id: int, activates: bool) -> None:
    db.execute("DELETE FROM device_timer WHERE device_id = ? AND activates = ?", (device_id, int(activates)))


def clear_timers(db: Database, device_id: int) -> None:
    db.execute("DELETE FROM device_timer WHERE device_id = ?", (device_id,))
