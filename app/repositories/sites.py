"""사업장 / 온실(동) / 사용자 조회."""

from __future__ import annotations

from typing import Any

from ..db import Database


def get_site(db: Database, site_id: int = 1) -> dict[str, Any] | None:
    return db.query_one(
        "SELECT id, code, name, timezone, latitude, longitude FROM site WHERE id = ?",
        (site_id,),
    )


def list_sites(db: Database) -> list[dict[str, Any]]:
    return db.query("SELECT id, code, name, timezone FROM site ORDER BY id")


def list_houses(db: Database, site_id: int = 1) -> list[dict[str, Any]]:
    return db.query(
        """
        SELECT id, site_id, name, crop, sort_order
          FROM house
         WHERE site_id = ?
         ORDER BY sort_order, id
        """,
        (site_id,),
    )


def get_house(db: Database, house_id: int) -> dict[str, Any] | None:
    return db.query_one("SELECT id, site_id, name FROM house WHERE id = ?", (house_id,))


def get_user(db: Database, username: str) -> dict[str, Any] | None:
    return db.query_one(
        "SELECT id, username, display_name, password_hash, role FROM app_user WHERE username = ?",
        (username,),
    )
