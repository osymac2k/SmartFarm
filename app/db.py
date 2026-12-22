"""SQLite 접근 계층.

- 커넥션은 호출 단위로 열고 닫는다(SQLite 는 연결 비용이 낮다).
- 쓰기 동시성을 위해 WAL 모드와 busy_timeout 을 사용한다.
"""

from __future__ import annotations

import sqlite3
import threading
from contextlib import contextmanager
from pathlib import Path
from typing import Any, Iterable, Iterator, Sequence

from .config import SQL_DIR, settings


# 이미 만들어진 DB 에 나중에 추가된 컬럼. CREATE TABLE IF NOT EXISTS 는 기존 표를 바꾸지 않는다.
ADDED_COLUMNS = (
    ("automation_rule", "condition_true_at", "TEXT"),
    ("automation_rule", "condition_handled", "INTEGER NOT NULL DEFAULT 0"),
    ("automation_rule", "hold_until", "TEXT"),
    ("schedule_rule", "armed_at", "TEXT"),
)


class Database:
    def __init__(self, path: str | Path | None = None) -> None:
        self.path = Path(path) if path is not None else settings.db_path
        if str(self.path) != ":memory:":
            self.path.parent.mkdir(parents=True, exist_ok=True)
        self._memory_conn: sqlite3.Connection | None = None
        self._active = threading.local()  # 이 스레드에서 진행 중인 트랜잭션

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
        """읽기/쓰기 커넥션. 트랜잭션 안에서는 그 커넥션을, 인메모리 DB 는 항상 하나의 커넥션을 쓴다."""
        active = getattr(self._active, "conn", None)
        if active is not None:
            yield active
            return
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
        """안에서 부르는 저장 함수들을 한꺼번에 반영한다. 겹쳐 쓰면 바깥 트랜잭션에 합쳐진다."""
        if getattr(self._active, "conn", None) is not None:
            yield self._active.conn
            return
        with self.connect() as conn:
            conn.execute("BEGIN IMMEDIATE")
            self._active.conn = conn
            try:
                yield conn
                conn.execute("COMMIT")
            except BaseException:
                conn.execute("ROLLBACK")
                raise
            finally:
                self._active.conn = None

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
        for table, column, column_type in ADDED_COLUMNS:
            existing = {row["name"] for row in self.query(f"PRAGMA table_info({table})")}
            if column not in existing:
                self.execute(f"ALTER TABLE {table} ADD COLUMN {column} {column_type}")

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
