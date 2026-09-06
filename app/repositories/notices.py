"""공지사항 SQL."""

from __future__ import annotations

from typing import Any

from ..db import Database


def list_notices(db: Database, site_id: int = 1, limit: int = 10) -> list[dict[str, Any]]:
    return db.query(
        """
        SELECT id, category, title, body, published_at, is_pinned
          FROM notice
         WHERE site_id = ? OR site_id IS NULL
         ORDER BY is_pinned DESC, published_at DESC, id DESC
         LIMIT ?
        """,
        (site_id, limit),
    )


def create_notice(
    db: Database,
    site_id: int,
    category: str,
    title: str,
    published_at: str,
    body: str | None = None,
    is_pinned: bool = False,
) -> int:
    return db.execute(
        """
        INSERT INTO notice (site_id, category, title, body, published_at, is_pinned)
        VALUES (?, ?, ?, ?, ?, ?)
        """,
        (site_id, category, title, body, published_at, int(is_pinned)),
    )
