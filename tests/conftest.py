"""테스트 공통 픽스처."""

from __future__ import annotations

import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from app.db import Database, set_db  # noqa: E402
from app.timeutil import utcnow_iso  # noqa: E402


@pytest.fixture()
def db(tmp_path) -> Database:
    database = Database(tmp_path / "test.db")
    database.init_schema()
    database.load_seed()
    # 시드 일정이 '방금 등록된 것'으로 취급되지 않도록 과거에 등록된 상태로 만든다
    database.execute("UPDATE schedule_rule SET created_at = '2020-01-01T00:00:00Z'")
    set_db(database)
    return database


@pytest.fixture()
def reading(db):
    """센서 코드로 계측값을 넣어주는 헬퍼."""

    def _insert(code: str, value: float, state_text: str | None = None, measured_at: str | None = None) -> int:
        sensor = db.query_one("SELECT id FROM sensor WHERE code = ?", (code,))
        assert sensor, f"센서 없음: {code}"
        return db.execute(
            "INSERT INTO sensor_reading (sensor_id, measured_at, value, state_text) VALUES (?, ?, ?, ?)",
            (sensor["id"], measured_at or utcnow_iso(), value, state_text),
        )

    return _insert


@pytest.fixture()
def anonymous(db):
    """로그인하지 않은 클라이언트."""
    from fastapi.testclient import TestClient

    from app import auth

    from app.main import create_app

    app = create_app(db, simulate=False, autostart=False)
    auth.throttle = auth.LoginThrottle()
    with TestClient(app) as test_client:
        yield test_client


@pytest.fixture()
def client(anonymous):
    """관리자로 로그인한 클라이언트."""
    token = anonymous.post(
        "/api/auth/login", json={"username": "evk0402", "password": "smartfarm"}
    ).json()["token"]
    anonymous.headers["Authorization"] = f"Bearer {token}"
    return anonymous
