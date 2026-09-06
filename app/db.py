"""SQLite 접근 계층.

- 커넥션은 호출 단위로 열고 닫는다(SQLite 는 연결 비용이 낮다).
- 쓰기 동시성을 위해 WAL 모드와 busy_timeout 을 사용한다.
"""

from __future__ import annotations

import sqlite3
from contextlib import contextmanager
from pathlib import Path
from typing import Any, Iterable, Iterator, Sequence

from .config import SQL_DIR, settings


class Database:
    def __init__(self, path: str | Path | None = None) -> None:
        self.path = Path(path) if path is not None else settings.db_path
        if str(self.path) != ":memory:":
            self.path.parent.mkdir(parents=True, exist_ok=True)
        self._memory_conn: sqlite3.Connection | None = None

    # -- 커넥션 -------------------------------------------------------
    def _new_connection(self) -> sqlite3.Connection:
        conn = sqlite3.connect(str(self.path), timeout=15, isolation_level=None)
        conn.row_factory = sqlite3.Row
        conn.execute("PRAGMA foreign_keys = ON")
        conn.execute("PRAGMA busy_timeout = 15000")
        if str(self.path) != ":memory:":
            conn.execute("PRAGMA journal_mode = WAL")
        return conn

    @contextmanager
    def connect(self) -> Iterator[sqlite3.Connection]:
        """읽기/쓰기 커넥션. 인메모리 DB 는 하나의 커넥션을 재사용한다."""
        if str(self.path) == ":memory:":
            if self._memory_conn is None:
                self._memory_conn = self._new_connection()
            yield self._memory_conn
            return
        conn = self._new_connection()
        try:
            yield conn
        finally:
            conn.close()

    @contextmanager
    def transaction(self) -> Iterator[sqlite3.Connection]:
        with self.connect() as conn:
            conn.execute("BEGIN IMMEDIATE")
            try:
                yield conn
            except Exception:
                conn.execute("ROLLBACK")
                raise
            conn.execute("COMMIT")

    # -- 조회 ---------------------------------------------------------
    def query(self, sql: str, params: Sequence[Any] | dict[str, Any] = ()) -> list[dict[str, Any]]:
        with self.connect() as conn:
            rows = conn.execute(sql, params).fetchall()
        return [dict(row) for row in rows]

    def query_one(self, sql: str, params: Sequence[Any] | dict[str, Any] = ()) -> dict[str, Any] | None:
        rows = self.query(sql, params)
        return rows[0] if rows else None

    def scalar(self, sql: str, params: Sequence[Any] | dict[str, Any] = ()) -> Any:
        row = self.query_one(sql, params)
        if not row:
            return None
        return next(iter(row.values()))

    # -- 변경 ---------------------------------------------------------
    def execute(self, sql: str, params: Sequence[Any] | dict[str, Any] = ()) -> int:
        with self.connect() as conn:
            cur = conn.execute(sql, params)
            return cur.lastrowid if cur.lastrowid else cur.rowcount

    def execute_many(self, sql: str, seq: Iterable[Sequence[Any]]) -> int:
        with self.connect() as conn:
            cur = conn.executemany(sql, list(seq))
            return cur.rowcount

    def execute_script(self, script: str) -> None:
        with self.connect() as conn:
            conn.executescript(script)

    # -- 초기화 -------------------------------------------------------
    def init_schema(self) -> None:
        self.execute_script((SQL_DIR / "schema.sql").read_text(encoding="utf-8"))

    def load_seed(self) -> None:
        self.execute_script((SQL_DIR / "seed.sql").read_text(encoding="utf-8"))

    def is_seeded(self) -> bool:
        try:
            return bool(self.scalar("SELECT COUNT(*) FROM sensor"))
        except sqlite3.Error:
            return False


_default_db: Database | None = None


def get_db() -> Database:
    global _default_db
    if _default_db is None:
        _default_db = Database()
    return _default_db


def set_db(db: Database) -> None:
    """테스트/CLI 에서 기본 DB 를 교체한다."""
    global _default_db
    _default_db = db
