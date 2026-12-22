"""로그인 세션 SQL."""

from __future__ import annotations

from typing import Any

from ..db import Database


def create(db: Database, token_hash: str, user: dict[str, Any], created_at: str, expires_at: str) -> bool:
    """세션을 만든다. user 를 읽은 뒤에 비밀번호가 바뀌었다면 만들지 않고 False."""
    with db.transaction() as conn:
        return conn.execute(
            """
            INSERT INTO auth_session (token_hash, user_id, created_at, expires_at)
            SELECT ?, id, ?, ? FROM app_user WHERE id = ? AND password_hash = ?
            """,
            (token_hash, created_at, expires_at, user["id"], user["password_hash"]),
        ).rowcount == 1


def find_user(db: Database, token_hash: str, now_iso: str) -> dict[str, Any] | None:
    return db.query_one(
        """
        SELECT u.id, u.username, u.display_name, u.role
          FROM auth_session s
          JOIN app_user u ON u.id = s.user_id
         WHERE s.token_hash = ? AND s.expires_at > ?
        """,
        (token_hash, now_iso),
    )


def delete(db: Database, token_hash: str) -> None:
    db.execute("DELETE FROM auth_session WHERE token_hash = ?", (token_hash,))


def delete_expired(db: Database, now_iso: str) -> None:
    db.execute("DELETE FROM auth_session WHERE expires_at <= ?", (now_iso,))


def set_password(db: Database, user_id: int, password_hash: str) -> None:
    """비밀번호를 바꾸고 기존 로그인을 모두 끊는다."""
    with db.transaction() as conn:
        conn.execute("UPDATE app_user SET password_hash = ? WHERE id = ?", (password_hash, user_id))
        conn.execute("DELETE FROM auth_session WHERE user_id = ?", (user_id,))
