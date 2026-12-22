"""로그인 세션과 제어 권한.

- 조회는 로그인 없이 가능하고, 상태를 바꾸는 요청은 모두 로그인이 필요하다.
- 토큰은 `Authorization: Bearer` 헤더로만 받는다. 쿠키를 쓰지 않으므로
  다른 웹 페이지가 사용자의 브라우저를 통해 장비를 조작할 수 없다.
"""

from __future__ import annotations

import hashlib
import secrets
import threading
from datetime import timedelta
from typing import Any

from fastapi import Depends, HTTPException, Request
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

from .config import settings
from .db import Database, get_db
from .repositories import sessions as session_repo
from .repositories import sites as site_repo
from .security import hash_password, verify_password
from .timeutil import to_iso, utcnow

DEMO_PASSWORD = "smartfarm"
CONTROL_ROLES = {"admin", "operator"}
MAX_FAILURES = 5
LOCK_SECONDS = 60

bearer = HTTPBearer(auto_error=False)
_DUMMY_HASH = hash_password(secrets.token_hex(8))


class LoginThrottle:
    """같은 곳에서 같은 아이디로 연속 실패하면 잠시 막는다."""

    def __init__(self) -> None:
        self._failures: dict[tuple[str, str], tuple[int, float]] = {}
        self._lock = threading.Lock()

    def try_acquire(self, key: tuple[str, str], now: float) -> bool:
        """시도 1회를 먼저 세고 허용 여부를 돌려준다. 동시에 보낸 시도도 빠짐없이 센다."""
        with self._lock:
            # 오래된 기록을 정리해 메모리가 계속 늘지 않게 한다
            self._failures = {k: v for k, v in self._failures.items() if now - v[1] < LOCK_SECONDS}
            count, last = self._failures.get(key, (0, now))
            if count >= MAX_FAILURES:
                return False
            self._failures[key] = (count + 1, now)
            return True

    def reset(self, key: tuple[str, str]) -> None:
        with self._lock:
            self._failures.pop(key, None)


throttle = LoginThrottle()


def _hash_token(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()


def login(db: Database, username: str, password: str, client: str) -> dict[str, Any]:
    now = utcnow()
    key = (client, username)
    if not throttle.try_acquire(key, now.timestamp()):
        raise HTTPException(status_code=429, detail="로그인 시도가 많습니다. 1분 뒤 다시 시도하세요.")

    user = site_repo.get_user(db, username)
    # 없는 아이디도 같은 시간이 걸리게 해 아이디 존재 여부를 숨긴다
    valid = verify_password(password, user["password_hash"] if user else _DUMMY_HASH) and user is not None
    token = secrets.token_urlsafe(32)
    expires_at = to_iso(now + timedelta(hours=settings.session_hours))
    # 확인하는 사이에 비밀번호가 바뀌었다면 세션이 만들어지지 않는다
    if not valid or not session_repo.create(db, _hash_token(token), user, to_iso(now), expires_at):
        raise HTTPException(status_code=401, detail="아이디 또는 비밀번호가 올바르지 않습니다.")
    throttle.reset(key)
    session_repo.delete_expired(db, to_iso(now))
    return {
        "token": token,
        "expires_at": expires_at,
        "username": user["username"],
        "display_name": user["display_name"],
        "role": user["role"],
    }


def logout(db: Database, token: str) -> None:
    session_repo.delete(db, _hash_token(token))


def optional_user(
    credentials: HTTPAuthorizationCredentials | None = Depends(bearer),
    db: Database = Depends(get_db),
) -> dict[str, Any] | None:
    """로그인한 사용자. 토큰이 없거나 만료됐으면 None."""
    if credentials is None:
        return None
    return session_repo.find_user(db, _hash_token(credentials.credentials), to_iso(utcnow()))


def require_operator(user: dict[str, Any] | None = Depends(optional_user)) -> dict[str, Any]:
    """상태를 바꾸는 모든 요청에 필요한 권한."""
    if user is None:
        raise HTTPException(
            status_code=401, detail="로그인이 필요합니다.", headers={"WWW-Authenticate": "Bearer"}
        )
    if user["role"] not in CONTROL_ROLES:
        raise HTTPException(status_code=403, detail="제어 권한이 없는 계정입니다.")
    return user


def client_address(request: Request) -> str:
    """접속한 쪽의 주소. X-Forwarded-For 는 누구나 꾸며 보낼 수 있어 쓰지 않는다."""
    return request.client.host if request.client else "unknown"


def demo_password_users(db: Database) -> list[str]:
    """공개된 데모 비밀번호를 그대로 쓰는 계정."""
    rows = db.query("SELECT username, password_hash FROM app_user ORDER BY id")
    return [row["username"] for row in rows if verify_password(DEMO_PASSWORD, row["password_hash"])]
