"""기상정보 SQL."""

from __future__ import annotations

from typing import Any

from ..db import Database


def upsert_current(
    db: Database,
    site_id: int,
    observed_at: str,
    temperature: float | None,
    humidity: float | None,
    condition: str | None,
    precipitation: str | None,
    wind_speed: float | None,
    wind_dir: str | None,
) -> None:
    db.execute(
        """
        INSERT INTO weather_current
            (site_id, observed_at, temperature, humidity, condition, precipitation, wind_speed, wind_dir)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
        ON CONFLICT (site_id, observed_at) DO UPDATE SET
            temperature   = excluded.temperature,
            humidity      = excluded.humidity,
            condition     = excluded.condition,
            precipitation = excluded.precipitation,
            wind_speed    = excluded.wind_speed,
            wind_dir      = excluded.wind_dir
        """,
        (site_id, observed_at, temperature, humidity, condition, precipitation, wind_speed, wind_dir),
    )


def get_current(db: Database, site_id: int = 1) -> dict[str, Any] | None:
    return db.query_one(
        """
        SELECT observed_at, temperature, humidity, condition, precipitation, wind_speed, wind_dir
          FROM weather_current
         WHERE site_id = ?
         ORDER BY observed_at DESC
         LIMIT 1
        """,
        (site_id,),
    )


def upsert_forecast(
    db: Database,
    site_id: int,
    forecast_date: str,
    condition: str | None,
    temp_min: float | None,
    temp_max: float | None,
) -> None:
    db.execute(
        """
        INSERT INTO weather_forecast (site_id, forecast_date, condition, temp_min, temp_max)
        VALUES (?, ?, ?, ?, ?)
        ON CONFLICT (site_id, forecast_date) DO UPDATE SET
            condition = excluded.condition,
            temp_min  = excluded.temp_min,
            temp_max  = excluded.temp_max
        """,
        (site_id, forecast_date, condition, temp_min, temp_max),
    )


def list_forecast(db: Database, site_id: int = 1, from_date: str | None = None, limit: int = 3) -> list[dict[str, Any]]:
    sql = "SELECT forecast_date, condition, temp_min, temp_max FROM weather_forecast WHERE site_id = ?"
    params: list[Any] = [site_id]
    if from_date:
        sql += " AND forecast_date >= ?"
        params.append(from_date)
    sql += " ORDER BY forecast_date LIMIT ?"
    params.append(limit)
    return db.query(sql, params)
