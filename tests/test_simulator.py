"""센서/기상 시뮬레이터 테스트."""

from __future__ import annotations

import random

from app.repositories import sensors as sensor_repo
from app.repositories import weather as weather_repo
from app.services.simulator import SensorSimulator, WeatherSimulator


def test_tick_writes_one_reading_per_sensor(db):
    count = SensorSimulator(db, rng=random.Random(7)).tick()

    assert count == 8
    latest = sensor_repo.latest_values(db)
    assert all(row["value"] is not None for row in latest)


def test_values_stay_inside_sensor_limits(db):
    simulator = SensorSimulator(db, rng=random.Random(3))
    for _ in range(20):
        simulator.tick()

    rows = db.query(
        """
        SELECT s.min_value, s.max_value, MIN(r.value) AS low, MAX(r.value) AS high
          FROM sensor_reading r JOIN sensor s ON s.id = r.sensor_id
         GROUP BY s.id
        """
    )
    for row in rows:
        assert row["low"] >= row["min_value"]
        assert row["high"] <= row["max_value"]


def test_rain_state_is_sticky(db):
    simulator = SensorSimulator(db, rng=random.Random(1))
    states = [simulator._advance_rain() for _ in range(50)]
    flips = sum(1 for index in range(1, len(states)) if states[index] != states[index - 1])

    assert flips < 15   # 매 틱 무작위로 뒤집히지 않는다


def test_rain_reading_has_state_text(db):
    simulator = SensorSimulator(db, rng=random.Random(11))
    simulator.raining = True
    simulator.RAIN_STOP_PROBABILITY = 0.0
    simulator.tick()

    rain = next(row for row in sensor_repo.latest_values(db) if row["code"] == "EXT_RAIN")
    assert rain["state_text"] == "비내림"


def test_backfill_fills_requested_window(db):
    count = SensorSimulator(db, rng=random.Random(5)).backfill(hours=2, step_minutes=30)

    assert count == 8 * 5     # 0,30,60,90,120분 × 센서 8개
    assert db.scalar("SELECT COUNT(*) FROM sensor_reading") == count


def test_weather_tick_reflects_rain(db):
    WeatherSimulator(db, rng=random.Random(2)).tick(raining=True)
    current = weather_repo.get_current(db)

    assert current["condition"] == "비"
    assert current["precipitation"].endswith("mm")
    assert len(weather_repo.list_forecast(db)) == 3
