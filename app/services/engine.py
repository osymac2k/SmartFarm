"""제어 엔진 루프.

한 tick 마다 다음을 수행한다.
  1) 센서/기상 수집(시뮬레이터 또는 실제 설비 드라이버)
  2) 임계치 평가 → 알람 생성
  3) 자동 제어 조건 평가
  4) 도래한 일정 제어 실행 (닫힘 조건이 충족된 장비는 열지 않는다)
  5) 새로 충족된 자동 제어 규칙 실행
  6) 보관기간이 지난 계측값 정리(1시간마다)
"""

from __future__ import annotations

import logging
import threading
from datetime import datetime, timedelta
from typing import Any, Callable

from ..config import settings
from ..db import Database
from ..repositories import sensors as sensor_repo
from ..repositories import sites as site_repo
from ..timeutil import site_tz, to_iso, utcnow
from .alarms import AlarmService
from .automation import AutomationEngine
from .control import ControlService
from .scheduler import ScheduleEngine
from .simulator import SensorSimulator, WeatherSimulator

log = logging.getLogger("smartfarm.engine")

PURGE_INTERVAL_SEC = 3600
# 한 번에 지우는 계측값. 지우는 동안에는 제어 결과를 저장할 수 없으므로, 많이 밀려 있으면 여러 주기에 나누어 지운다
PURGE_BATCH = 5000


class ControlEngine:
    def __init__(
        self,
        db: Database,
        site_id: int = 1,
        simulate: bool | None = None,
        tick_seconds: int | None = None,
    ) -> None:
        self.db = db
        self.site_id = site_id
        self.simulate = settings.simulator_enabled if simulate is None else simulate
        self.tick_seconds = tick_seconds or settings.tick_seconds

        self.control = ControlService(db)
        self.automation = AutomationEngine(db, self.control)
        self.scheduler = ScheduleEngine(db, self.control, self.automation)
        self.alarms = AlarmService(db)
        self.sensor_sim = SensorSimulator(db)
        self.weather_sim = WeatherSimulator(db)

        self._tick_lock = threading.Lock()
        self._stop = threading.Event()
        self._thread: threading.Thread | None = None
        self._ticks_since_purge = 0
        self.last_tick_at: str | None = None

    # -- 1 tick -------------------------------------------------------
    def tick(self, now: datetime | None = None) -> dict[str, Any]:
        """1회 실행. 주기 실행과 '즉시 실행'이 겹쳐 같은 제어가 두 번 나가지 않게 한다."""
        with self._tick_lock:
            return self._tick(now or utcnow())

    def _tick(self, now: datetime) -> dict[str, Any]:
        now_iso = to_iso(now)
        readings = self._step("센서 수집", self._simulate, default=0)
        raised = self._step("알람", lambda: self.alarms.run_once(self.site_id, now_iso=now_iso))
        self._step("자동 제어 조건", lambda: self.automation.observe(self.site_id, now_iso))
        executed = self._step("일정 제어", lambda: self._run_schedules(now))
        fired = self._step("자동 제어", lambda: self.automation.act(self.site_id, now_iso))

        purged = self._step("계측값 정리", lambda: self._purge_hourly(now), default=0)

        self.last_tick_at = now_iso
        return {
            "tick_at": now_iso,
            "readings": readings,
            "alarms": raised,
            "automation": fired,
            "schedule": executed,
            "purged_readings": purged,
        }

    def _run_schedules(self, now: datetime) -> list[dict[str, Any]]:
        site = site_repo.get_site(self.db, self.site_id)
        return self.scheduler.run_once(self.site_id, now.astimezone(site_tz(site["timezone"] if site else None)))

    def _simulate(self) -> int:
        if not self.simulate:
            return 0
        readings = self.sensor_sim.tick(self.site_id)
        self.weather_sim.tick(self.site_id, raining=self.sensor_sim.raining)
        return readings

    @staticmethod
    def _step(name: str, run: Callable[[], Any], default: Any = ()) -> Any:
        """한 단계가 실패해도 나머지는 실행한다. 알람 오류 때문에 장비를 끄지 못하면 안 된다."""
        try:
            return run()
        except Exception:
            log.exception("%s 처리 실패", name)
            return default

    def _purge_hourly(self, now: datetime) -> int:
        """기동 직후에는 지우지 않는다. 날짜가 틀린 채 켜졌다면 기록이 모두 사라지기 전에 바로잡을 시간이 필요하다."""
        self._ticks_since_purge += 1
        if self._ticks_since_purge * self.tick_seconds < PURGE_INTERVAL_SEC:
            return 0
        cutoff = to_iso(now - timedelta(days=settings.reading_retention_days))
        purged = sensor_repo.purge_readings_before(self.db, cutoff, PURGE_BATCH)
        if purged < PURGE_BATCH:
            self._ticks_since_purge = 0
        return purged

    # -- 백그라운드 실행 ----------------------------------------------
    def safe_tick(self) -> None:
        """엔진은 어떤 오류에도 멈추지 않는다."""
        try:
            result = self.tick()
            if result["automation"] or result["schedule"]:
                log.info(
                    "자동제어 %d건 / 일정제어 %d건 처리",
                    len(result["automation"]),
                    len(result["schedule"]),
                )
        except Exception:
            log.exception("제어 엔진 tick 실패")

    def _loop(self) -> None:
        log.info("제어 엔진 시작 (tick=%ss, simulator=%s)", self.tick_seconds, self.simulate)
        while not self._stop.is_set():
            self.safe_tick()
            self._stop.wait(self.tick_seconds)
        log.info("제어 엔진 종료")

    def start(self) -> None:
        if self._thread and self._thread.is_alive():
            return
        self._stop.clear()
        self._thread = threading.Thread(target=self._loop, name="smartfarm-engine", daemon=True)
        self._thread.start()

    def stop(self, timeout: float = 5.0) -> None:
        self._stop.set()
        if self._thread:
            self._thread.join(timeout=timeout)
            self._thread = None

    @property
    def running(self) -> bool:
        return bool(self._thread and self._thread.is_alive())
