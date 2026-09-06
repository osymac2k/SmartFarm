"""제어 장비 SQL."""

from __future__ import annotations

from typing import Any

from ..db import Database


BASE_SELECT = """
    SELECT d.id, d.house_id, d.code, d.name, d.device_type, d.control_kind,
           d.state, d.level, d.is_quick, d.sort_order, d.is_active, d.updated_at,
           h.name AS house_name
      FROM device d
      JOIN house h ON h.id = d.house_id
"""


def list_devices(db: Database, site_id: int = 1, quick_only: bool = False) -> list[dict[str, Any]]:
    sql = BASE_SELECT + " WHERE h.site_id = ? AND d.is_active = 1"
    params: list[Any] = [site_id]
    if quick_only:
        sql += " AND d.is_quick = 1"
    sql += " ORDER BY d.sort_order, d.id"
    return db.query(sql, params)


def get_device(db: Database, device_id: int) -> dict[str, Any] | None:
    return db.query_one(BASE_SELECT + " WHERE d.id = ?", (device_id,))


def set_state(db: Database, device_id: int, state: str, updated_at: str, level: int | None = None) -> None:
    if level is None:
        db.execute("UPDATE device SET state = ?, updated_at = ? WHERE id = ?", (state, updated_at, device_id))
    else:
        db.execute(
            "UPDATE device SET state = ?, level = ?, updated_at = ? WHERE id = ?",
            (state, level, updated_at, device_id),
        )
