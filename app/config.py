"""애플리케이션 설정.

모든 값은 환경변수로 덮어쓸 수 있다 (접두사 SMARTFARM_).
"""

from __future__ import annotations

import os
from dataclasses import dataclass
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent.parent
SQL_DIR = BASE_DIR / "sql"
WEB_DIR = BASE_DIR / "web"


def _env(name: str, default: str) -> str:
    return os.environ.get(f"SMARTFARM_{name}", default)


def _env_int(name: str, default: int) -> int:
    try:
        return int(_env(name, str(default)))
    except ValueError:
        return default


def _env_bool(name: str, default: bool) -> bool:
    return _env(name, "1" if default else "0").strip().lower() in {"1", "true", "yes", "on"}


@dataclass(frozen=True)
class Settings:
    db_path: Path = Path(_env("DB_PATH", str(BASE_DIR / "data" / "smartfarm.db")))
    timezone: str = _env("TZ", "Asia/Seoul")
    host: str = _env("HOST", "0.0.0.0")
    port: int = _env_int("PORT", 8000)

    # 제어 엔진
    engine_enabled: bool = _env_bool("ENGINE", True)
    tick_seconds: int = _env_int("TICK_SECONDS", 10)

    # 센서 시뮬레이터 (실제 설비 연동 전 데모/개발용)
    simulator_enabled: bool = _env_bool("SIMULATOR", True)

    # 보관 정책
    reading_retention_days: int = _env_int("READING_RETENTION_DAYS", 30)


settings = Settings()
