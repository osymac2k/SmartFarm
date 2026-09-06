"""제어 엔진 루프.

한 tick 마다 다음을 수행한다.
  1) 센서/기상 수집(시뮬레이터 또는 실제 설비 드라이버)
  2) 임계치 평가 → 알람 생성
  3) 자동 제어 규칙 평가 → 장비 제어
  4) 일정 제어 도래 확인 → 장비 제어
  5) 보관기간이 지난 계측값 정리(하루 1회)
"""

from __future__ import annotations

import logging
import threading
from datetime import timedelta
from typing import Any

from ..config import settings
from ..db import Database
from ..repositories import sensors as sensor_repo
from ..timeutil import to_iso, utcnow, utcnow_iso
from .alarms import AlarmService
from .automation import AutomationEngine
from .control import ControlService
from .scheduler import ScheduleEngine
from .simulator import SensorSimulator, WeatherSimulator

log = logging.getLogger("smartfarm.engine")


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
        self.scheduler = ScheduleEngine(db, self.control)
        self.alarms = AlarmService(db)
        self.sensor_sim = SensorSimulator(db)
        self.weather_sim = WeatherSimulator(db)

        self._stop = threading.Event()
        self._thread: threading.Thread | None = None
        self._last_purge = utcnow()
        self.last_tick_at: str | None = None

    # -- 1 tick -------------------------------------------------------
    def tick(self) -> dict[str, Any]:
        now_iso = utcnow_iso()
        readings = 0
        if self.simulate:
            readings = self.sensor_sim.tick(self.site_id)
            self.weather_sim.tick(self.site_id, raining=self.sensor_sim.raining)

        raised = self.alarms.run_once(self.site_id, now_iso=now_iso)
        fired = self.automation.run_once(self.site_id, now_iso=now_iso)
        executed = self.scheduler.run_once(self.site_id)

        purged = 0
        if utcnow() - self._last_purge > timedelta(hours=24):
            purged = self.purge()
            self._last_purge = utcnow()

        self.last_tick_at = now_iso
        return {
            "tick_at": now_iso,
            "readings": readings,
            "alarms": raised,
            "automation": fired,
            "schedule": executed,
            "purged_readings": purged,
        }

    def purge(self) -> int:
        cutoff = to_iso(utcnow() - timedelta(days=settings.reading_retention_days))
        return sensor_repo.purge_readings_before(self.db, cutoff)

    # -- 백그라운드 실행 ----------------------------------------------
    def _loop(self) -> None:
        log.info("제어 엔진 시작 (tick=%ss, simulator=%s)", self.tick_seconds, self.simulate)
        while not self._stop.is_set():
            try:
                result = self.tick()
                if result["automation"] or result["schedule"]:
                    log.info(
                        "자동제어 %d건 / 일정제어 %d건 실행",
                        len(result["automation"]),
                        len(result["schedule"]),
                    )
            except Exception:  # 엔진은 어떤 오류에도 멈추지 않는다
                log.exception("제어 엔진 tick 실패")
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
