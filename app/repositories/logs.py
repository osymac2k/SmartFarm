"""제어 이력 SQL."""

from __future__ import annotations

from typing import Any

from ..db import Database


LOG_SELECT = """
    SELECT l.id, l.device_id, l.action, l.source, l.rule_id, l.actor,
           l.prev_state, l.next_state, l.result, l.message, l.created_at,
           d.name AS device_name, h.name AS house_name
      FROM control_log l
      JOIN device d ON d.id = l.device_id
      JOIN house  h ON h.id = d.house_id
"""


def insert_log(
    db: Database,
    device_id: int,
    action: str,
    source: str,
    created_at: str,
    rule_id: int | None = None,
    actor: str | None = None,
    prev_state: str | None = None,
    next_state: str | None = None,
    result: str = "success",
    message: str | None = None,
) -> int:
    return db.execute(
        """
        INSERT INTO control_log
            (device_id, action, source, rule_id, actor, prev_state, next_state, result, message, created_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        (device_id, action, source, rule_id, actor, prev_state, next_state, result, message, created_at),
    )


def list_logs(
    db: Database,
    site_id: int = 1,
    limit: int = 50,
    since_iso: str | None = None,
    device_id: int | None = None,
) -> list[dict[str, Any]]:
    sql = LOG_SELECT + " WHERE h.site_id = ?"
    params: list[Any] = [site_id]
    if since_iso:
        sql += " AND l.created_at >= ?"
        params.append(since_iso)
    if device_id:
        sql += " AND l.device_id = ?"
        params.append(device_id)
    sql += " ORDER BY l.created_at DESC, l.id DESC LIMIT ?"
    params.append(limit)
    return db.query(sql, params)


def count_logs_since(db: Database, since_iso: str, site_id: int = 1) -> int:
    return int(
        db.scalar(
            """
            SELECT COUNT(*)
              FROM control_log l
              JOIN device d ON d.id = l.device_id
              JOIN house  h ON h.id = d.house_id
             WHERE h.site_id = ? AND l.created_at >= ?
            """,
            (site_id, since_iso),
        )
        or 0
    )
