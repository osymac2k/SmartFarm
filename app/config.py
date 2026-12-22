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
    return os.environ.get(f"SMARTFARM_{name}") or default  # 빈 값은 지정하지 않은 것으로 본다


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
    # 기본은 이 컴퓨터에서만 접속. 다른 기기에서 쓰려면 비밀번호를 바꾼 뒤 0.0.0.0 으로 지정한다.
    host: str = _env("HOST", "127.0.0.1")
    port: int = _env_int("PORT", 8000)

    # 제어 엔진
    engine_enabled: bool = _env_bool("ENGINE", True)
    tick_seconds: int = _env_int("TICK_SECONDS", 10)

    # 이 시간(초)보다 오래된 계측값은 제어·알람에 쓰지 않는다
    stale_seconds: int = _env_int("STALE_SECONDS", 300)
    # 수동·일정 제어 뒤, 이미 충족돼 있던 자동 제어 규칙이 다시 동작하지 않는 시간(분)
    manual_hold_minutes: int = _env_int("MANUAL_HOLD_MINUTES", 30)
    # 로그인 유지 시간
    session_hours: int = _env_int("SESSION_HOURS", 168)

    # 센서 시뮬레이터 (실제 설비 연동 전 데모/개발용)
    simulator_enabled: bool = _env_bool("SIMULATOR", True)

    # 보관 정책
    reading_retention_days: int = _env_int("READING_RETENTION_DAYS", 30)

    @property
    def stale_limit_seconds(self) -> int:
        """수집 주기를 길게 잡아도 정상 값이 오래된 값으로 취급되지 않게 한다."""
        return max(self.stale_seconds, self.tick_seconds * 3)


settings = Settings()
