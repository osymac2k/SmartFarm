"""센서/기상 시뮬레이터.

실제 설비(PLC, LoRa 게이트웨이 등) 연동 전 개발·데모용으로
현실적인 일주기 패턴의 계측값을 생성한다.
"""

from __future__ import annotations

import math
import random
from datetime import datetime, timedelta
from typing import Any

from ..db import Database
from ..domain import rain_state_text
from ..repositories import sensors as sensor_repo
from ..repositories import sites as site_repo
from ..repositories import weather as weather_repo
from ..timeutil import to_iso, to_local, utcnow

CONDITIONS = ["맑음", "구름많음", "흐림", "비"]


def _diurnal(hour_fraction: float) -> float:
    """0(새벽) ~ 1(오후 3시) 사이의 일주기 계수."""
    return math.sin(math.pi * max(0.0, min(1.0, (hour_fraction - 4.0) / 16.0)))


def base_value(sensor: dict[str, Any], moment: datetime, seed_phase: float = 0.0) -> float:
    """센서 유형별 기준값 (사업장 표준시 기준 일주기 반영)."""
    hour = moment.hour + moment.minute / 60.0
    day = _diurnal(hour)
    sensor_type = sensor["sensor_type"]
    external = sensor["scope"] == "external"

    if sensor_type == "temperature":
        center = 24.0 if external else 22.0
        swing = 6.5 if external else 5.0
        return center + swing * day + seed_phase
    if sensor_type == "humidity":
        center = 62.0 if external else 58.0
        return center - 18.0 * day + seed_phase
    if sensor_type == "soil_temperature":
        return 25.0 + 3.0 * day + seed_phase * 0.4
    if sensor_type == "soil_moisture":
        return 86.0 - 4.0 * day + seed_phase * 0.5
    if sensor_type == "ec":
        return 1.80 + 0.15 * day + seed_phase * 0.05
    if sensor_type == "ph":
        return 6.3 + 0.1 * day
    if sensor_type == "co2":
        return 620.0 - 120.0 * day
    if sensor_type == "solar":
        return max(0.0, 780.0 * day)
    if sensor_type == "wind_speed":
        return 2.5 + 2.5 * day
    if sensor_type == "rain":
        return 0.0
    return 0.0


def clamp(sensor: dict[str, Any], value: float) -> float:
    low = sensor.get("min_value")
    high = sensor.get("max_value")
    if low is not None:
        value = max(float(low), value)
    if high is not None:
        value = min(float(high), value)
    return value


class SensorSimulator:
    # 강우는 한번 시작되면 얼마간 지속된다(틱마다 무작위로 뒤집히지 않도록).
    RAIN_START_PROBABILITY = 0.02
    RAIN_STOP_PROBABILITY = 0.20

    def __init__(self, db: Database, rng: random.Random | None = None) -> None:
        self.db = db
        self.rng = rng or random.Random()
        self.raining = False

    def _advance_rain(self) -> bool:
        threshold = self.RAIN_STOP_PROBABILITY if self.raining else self.RAIN_START_PROBABILITY
        if self.rng.random() < threshold:
            self.raining = not self.raining
        return self.raining

    def tick(self, site_id: int = 1, moment: datetime | None = None) -> int:
        """현재 시각 기준 계측값 1세트를 생성한다."""
        moment = moment or utcnow()
        site = site_repo.get_site(self.db, site_id)
        tz_name = site["timezone"] if site else None
        local = to_local(moment, tz_name)
        measured_at = to_iso(moment)

        raining = self._advance_rain()
        rows = []
        for sensor in sensor_repo.list_sensors(self.db, site_id):
            if sensor["value_kind"] == "state" or sensor["sensor_type"] == "rain":
                value = 1.0 if raining else 0.0
                rows.append((sensor["id"], measured_at, value, rain_state_text(value)))
                continue
            noise = self.rng.uniform(-0.35, 0.35)
            value = clamp(sensor, base_value(sensor, local) + noise)
            rows.append((sensor["id"], measured_at, round(value, 2), None))

        sensor_repo.insert_readings(self.db, rows)
        return len(rows)

    def backfill(self, site_id: int = 1, hours: int = 24, step_minutes: int = 10) -> int:
        """차트용 과거 데이터를 생성한다."""
        site = site_repo.get_site(self.db, site_id)
        tz_name = site["timezone"] if site else None
        sensors = sensor_repo.list_sensors(self.db, site_id)
        end = utcnow()
        start = end - timedelta(hours=hours)
        rows: list[tuple[Any, ...]] = []
        phases = {sensor["id"]: self.rng.uniform(-0.8, 0.8) for sensor in sensors}

        moment = start
        while moment <= end:
            local = to_local(moment, tz_name)
            measured_at = to_iso(moment)
            raining = self._advance_rain()
            for sensor in sensors:
                if sensor["value_kind"] == "state" or sensor["sensor_type"] == "rain":
                    value = 1.0 if raining else 0.0
                    rows.append((sensor["id"], measured_at, value, rain_state_text(value)))
                    continue
                noise = self.rng.uniform(-0.3, 0.3)
                value = clamp(sensor, base_value(sensor, local, phases[sensor["id"]]) + noise)
                rows.append((sensor["id"], measured_at, round(value, 2), None))
            moment += timedelta(minutes=step_minutes)

        sensor_repo.insert_readings(self.db, rows)
        return len(rows)


class WeatherSimulator:
    """기상청 연동 대체용 - 사업장 기상정보를 갱신한다."""

    def __init__(self, db: Database, rng: random.Random | None = None) -> None:
        self.db = db
        self.rng = rng or random.Random()

    def tick(
        self,
        site_id: int = 1,
        moment: datetime | None = None,
        raining: bool = False,
    ) -> dict[str, Any]:
        moment = moment or utcnow()
        site = site_repo.get_site(self.db, site_id)
        tz_name = site["timezone"] if site else None
        local = to_local(moment, tz_name)
        hour = local.hour + local.minute / 60.0
        day = _diurnal(hour)

        temperature = round(21.0 + 8.0 * day + self.rng.uniform(-0.6, 0.6), 1)
        humidity = round((88.0 if raining else 70.0) - 20.0 * day + self.rng.uniform(-3, 3))
        condition = "비" if raining else (CONDITIONS[0] if day > 0.3 else CONDITIONS[1])
        observed_at = to_iso(moment.replace(second=0, microsecond=0))

        weather_repo.upsert_current(
            self.db,
            site_id=site_id,
            observed_at=observed_at,
            temperature=temperature,
            humidity=humidity,
            condition=condition,
            precipitation=f"{round(self.rng.uniform(0.5, 4.0), 1)}mm" if raining else "강수없음",
            wind_speed=round(2.0 + 3.0 * self.rng.random(), 1),
            wind_dir=self.rng.choice(["N", "NE", "E", "SE", "S", "SW", "W", "NW"]),
        )

        for offset in range(0, 3):
            date = (local + timedelta(days=offset)).date().isoformat()
            weather_repo.upsert_forecast(
                self.db,
                site_id=site_id,
                forecast_date=date,
                condition="비" if (raining and offset == 0) else self.rng.choice(CONDITIONS[:3]),
                temp_min=round(19.0 + self.rng.uniform(-1.5, 2.0), 1),
                temp_max=round(28.0 + self.rng.uniform(-2.0, 1.5), 1),
            )

        return {
            "observed_at": observed_at,
            "temperature": temperature,
            "humidity": humidity,
            "condition": condition,
        }
