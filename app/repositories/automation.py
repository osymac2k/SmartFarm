"""자동 제어 규칙 SQL."""

from __future__ import annotations

from typing import Any, Sequence

from ..db import Database

RULE_SELECT = """
    SELECT r.id, r.house_id, r.device_id, r.name, r.action, r.logic_op,
           r.cooldown_sec, r.enabled, r.last_fired_at, r.sort_order,
           r.condition_true_at, r.condition_handled, r.hold_until,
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
    conditions: Sequence[dict[str, Any]] = (),
) -> int:
    """규칙과 조건을 한 번에 저장한다. 조건이 빠진 규칙이 남아 장비를 움직이지 않도록 한다."""
    with db.transaction() as conn:
        rule_id = conn.execute(
            """
            INSERT INTO automation_rule
                (house_id, device_id, name, action, logic_op, cooldown_sec, enabled, sort_order)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (house_id, device_id, name, action, logic_op, cooldown_sec, int(enabled), sort_order),
        ).lastrowid
        for index, condition in enumerate(conditions, start=1):
            conn.execute(
                """
                INSERT INTO automation_condition (rule_id, sensor_id, operator, value_num, value_text, seq)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                (
                    rule_id, condition["sensor_id"], condition["operator"], condition.get("value_num"),
                    condition.get("value_text"), condition.get("seq") or index,
                ),
            )
    return int(rule_id)


def set_enabled(db: Database, rule_id: int, enabled: bool) -> None:
    """사용 여부 변경. 꺼졌다 켜진 규칙은 새 규칙처럼 현재 조건부터 다시 판단한다."""
    db.execute(
        """
        UPDATE automation_rule
           SET condition_true_at = NULL, condition_handled = 0, hold_until = NULL, enabled = ?
         WHERE id = ? AND enabled <> ?
        """,
        (int(enabled), rule_id, int(enabled)),
    )


def mark_fired(db: Database, rule_id: int, fired_at: str) -> None:
    db.execute("UPDATE automation_rule SET last_fired_at = ? WHERE id = ?", (fired_at, rule_id))


def set_condition(db: Database, rule_ids: Sequence[int], true_at: str | None, handled: bool) -> None:
    """조건 충족 상태를 기록한다. true_at 이 None 이면 미충족."""
    if not rule_ids:
        return
    placeholders = ",".join("?" for _ in rule_ids)
    db.execute(
        f"""
        UPDATE automation_rule SET condition_true_at = ?, condition_handled = ?
         WHERE id IN ({placeholders})
        """,
        [true_at, int(handled), *rule_ids],
    )


def met_rule_ids(db: Database, device_id: int) -> list[int]:
    """이 장비의 규칙 중 지금 조건이 충족돼 있는 것."""
    rows = db.query(
        "SELECT id FROM automation_rule WHERE device_id = ? AND condition_true_at IS NOT NULL", (device_id,)
    )
    return [row["id"] for row in rows]


def yield_to_command(db: Database, rule_ids: Sequence[int], hold_until: str) -> None:
    """규칙이 방금 내린 명령을 되돌리지 못하게 한다. 장비가 다시 움직이면 풀린다."""
    placeholders = ",".join("?" for _ in rule_ids)
    db.execute(
        f"UPDATE automation_rule SET condition_handled = 1, hold_until = ? WHERE id IN ({placeholders})",
        [hold_until, *rule_ids],
    )


def end_command(db: Database, device_id: int) -> None:
    """장비가 다시 움직였으므로, 이전 명령을 지키려고 규칙을 쉬게 했던 것을 푼다."""
    db.execute(
        "UPDATE automation_rule SET condition_handled = 0, hold_until = NULL WHERE device_id = ?", (device_id,)
    )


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
