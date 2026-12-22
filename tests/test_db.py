"""스키마/뷰 및 보관정책 테스트."""

from __future__ import annotations

from datetime import timedelta

import pytest
import sqlite3

from app.repositories import sensors as sensor_repo
from app.security import hash_password, verify_password
from app.timeutil import to_iso, utcnow


def test_schema_and_seed_counts(db):
    assert db.scalar("SELECT COUNT(*) FROM sensor") == 8
    assert db.scalar("SELECT COUNT(*) FROM automation_rule") == 7
    assert db.scalar("SELECT COUNT(*) FROM automation_condition") == 9
    assert db.scalar("SELECT COUNT(*) FROM schedule_rule") == 19
    assert db.scalar("SELECT COUNT(*) FROM device") == 5


def test_latest_view_returns_newest_reading(db, reading):
    old = to_iso(utcnow() - timedelta(hours=2))
    reading("EXT_TEMP", 10.0, measured_at=old)
    reading("EXT_TEMP", 28.4)

    latest = sensor_repo.latest_value_map(db)
    assert latest[1]["value"] == 28.4


def test_foreign_keys_are_enforced(db):
    with pytest.raises(sqlite3.IntegrityError):
        db.execute(
            "INSERT INTO sensor_reading (sensor_id, measured_at, value) VALUES (?, ?, ?)",
            (9999, to_iso(utcnow()), 1.0),
        )


def test_cascade_delete_removes_conditions(db):
    db.execute("DELETE FROM automation_rule WHERE id = 1")
    assert db.scalar("SELECT COUNT(*) FROM automation_condition WHERE rule_id = 1") == 0


def test_purge_old_readings(db, reading):
    reading("EXT_TEMP", 12.0, measured_at=to_iso(utcnow() - timedelta(days=40)))
    reading("EXT_TEMP", 24.0)

    sensor_repo.purge_readings_before(db, to_iso(utcnow() - timedelta(days=30)), 10)
    assert db.scalar("SELECT COUNT(*) FROM sensor_reading") == 1


def test_password_hashing_roundtrip():
    stored = hash_password("smartfarm")
    assert verify_password("smartfarm", stored)
    assert not verify_password("wrong", stored)


def test_older_database_gets_new_columns(tmp_path):
    """이전 버전에서 만든 DB 로도 그대로 실행된다."""
    from app.db import ADDED_COLUMNS, Database

    old = Database(tmp_path / "old.db")
    old.init_schema()
    old.load_seed()
    for table, column, _ in ADDED_COLUMNS:
        old.execute(f"ALTER TABLE {table} DROP COLUMN {column}")

    old.init_schema()
    for table, column, _ in ADDED_COLUMNS:
        assert old.query(f"SELECT {column} FROM {table}")
    assert old.scalar("SELECT COUNT(*) FROM schedule_rule") == 19
