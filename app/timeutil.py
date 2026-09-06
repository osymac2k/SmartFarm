"""시간 유틸리티.

저장은 UTC ISO-8601(`YYYY-MM-DDTHH:MM:SSZ`), 표시는 사업장 표준시를 사용한다.
"""

from __future__ import annotations

from datetime import datetime, timedelta, timezone
from zoneinfo import ZoneInfo

from .config import settings

UTC = timezone.utc
ISO_FMT = "%Y-%m-%dT%H:%M:%SZ"


def site_tz(name: str | None = None) -> ZoneInfo:
    return ZoneInfo(name or settings.timezone)


def utcnow() -> datetime:
    return datetime.now(UTC).replace(microsecond=0)


def to_iso(dt: datetime) -> str:
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=UTC)
    return dt.astimezone(UTC).strftime(ISO_FMT)


def utcnow_iso() -> str:
    return to_iso(utcnow())


def parse_iso(value: str | None) -> datetime | None:
    if not value:
        return None
    text = value.strip().replace("Z", "+00:00")
    try:
        dt = datetime.fromisoformat(text)
    except ValueError:
        return None
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=UTC)
    return dt.astimezone(UTC)


def local_now(tz_name: str | None = None) -> datetime:
    return datetime.now(site_tz(tz_name)).replace(microsecond=0)


def to_local(dt: datetime, tz_name: str | None = None) -> datetime:
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=UTC)
    return dt.astimezone(site_tz(tz_name))


def range_start(range_key: str, now: datetime | None = None) -> datetime:
    """차트 조회 구간 시작 시각 (6h/12h/24h/7d)."""
    now = now or utcnow()
    hours = {"6h": 6, "12h": 12, "24h": 24, "7d": 24 * 7}.get(range_key, 24)
    return now - timedelta(hours=hours)
