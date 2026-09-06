"""자동 제어 규칙 SQL."""

from __future__ import annotations

from typing import Any, Sequence

from ..db import Database


RULE_SELECT = """
    SELECT r.id, r.house_id, r.device_id, r.name, r.action, r.logic_op,
           r.cooldown_sec, r.enabled, r.last_fired_at, r.sort_order,
           h.name AS house_name,
           d.name AS device_name, d.control_kind, d.state AS device_state
      FROM automation_rule r
      JOIN house  h ON h.id = r.house_id
      JOIN device d ON d.id = r.device_id
"""


def list_rules(db: Database, site_id: int = 1, enabled_only: bool = False) -> list[dict[str, Any]]:
    sql = RULE_SELECT + " WHERE h.site_id = ?"
    params: list[Any] = [site_id]
    if enabled_only:
        sql += " AND r.enabled = 1"
    sql += " ORDER BY r.sort_order, r.id"
    rules = db.query(sql, params)
    conditions = list_conditions(db, [rule["id"] for rule in rules])
    for rule in rules:
        rule["conditions"] = conditions.get(rule["id"], [])
    return rules


def get_rule(db: Database, rule_id: int) -> dict[str, Any] | None:
    rule = db.query_one(RULE_SELECT + " WHERE r.id = ?", (rule_id,))
    if rule:
        rule["conditions"] = list_conditions(db, [rule_id]).get(rule_id, [])
    return rule


def list_conditions(db: Database, rule_ids: Sequence[int]) -> dict[int, list[dict[str, Any]]]:
    if not rule_ids:
        return {}
    placeholders = ",".join("?" for _ in rule_ids)
    rows = db.query(
        f"""
        SELECT c.id, c.rule_id, c.sensor_id, c.operator, c.value_num, c.value_text, c.seq,
               s.name AS sensor_name, s.unit, s.value_kind, s.code AS sensor_code
          FROM automation_condition c
          JOIN sensor s ON s.id = c.sensor_id
         WHERE c.rule_id IN ({placeholders})
         ORDER BY c.rule_id, c.seq, c.id
        """,
        list(rule_ids),
    )
    grouped: dict[int, list[dict[str, Any]]] = {}
    for row in rows:
        grouped.setdefault(row["rule_id"], []).append(row)
    return grouped


def create_rule(
    db: Database,
    house_id: int,
    device_id: int,
    name: str,
    action: str,
    logic_op: str = "AND",
    cooldown_sec: int = 60,
    enabled: bool = True,
    sort_order: int = 0,
) -> int:
    return db.execute(
        """
        INSERT INTO automation_rule
            (house_id, device_id, name, action, logic_op, cooldown_sec, enabled, sort_order)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
        """,
        (house_id, device_id, name, action, logic_op, cooldown_sec, int(enabled), sort_order),
    )


def add_condition(
    db: Database,
    rule_id: int,
    sensor_id: int,
    operator: str,
    value_num: float | None = None,
    value_text: str | None = None,
    seq: int = 0,
) -> int:
    return db.execute(
        """
        INSERT INTO automation_condition (rule_id, sensor_id, operator, value_num, value_text, seq)
        VALUES (?, ?, ?, ?, ?, ?)
        """,
        (rule_id, sensor_id, operator, value_num, value_text, seq),
    )


def set_enabled(db: Database, rule_id: int, enabled: bool) -> None:
    db.execute("UPDATE automation_rule SET enabled = ? WHERE id = ?", (int(enabled), rule_id))


def mark_fired(db: Database, rule_id: int, fired_at: str) -> None:
    db.execute("UPDATE automation_rule SET last_fired_at = ? WHERE id = ?", (fired_at, rule_id))


def delete_rule(db: Database, rule_id: int) -> None:
    db.execute("DELETE FROM automation_rule WHERE id = ?", (rule_id,))


def count_rules(db: Database, site_id: int = 1) -> int:
    return int(
        db.scalar(
            """
            SELECT COUNT(*) FROM automation_rule r
              JOIN house h ON h.id = r.house_id
             WHERE h.site_id = ?
            """,
            (site_id,),
        )
        or 0
    )
