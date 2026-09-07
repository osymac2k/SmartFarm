package kr.smartfarm.repository;

import java.util.List;
import java.util.Optional;
import kr.smartfarm.domain.Records.WeatherCurrent;
import kr.smartfarm.domain.Records.WeatherForecast;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** 기상정보 SQL. */
@Repository
public class WeatherRepository extends JdbcSupport {

    private static final RowMapper<WeatherCurrent> CURRENT = (rs, rowNum) -> new WeatherCurrent(
            rs.getString("observed_at"),
            nullableDouble(rs, "temperature"),
            nullableDouble(rs, "humidity"),
            rs.getString("condition"),
            rs.getString("precipitation"),
            nullableDouble(rs, "wind_speed"),
            rs.getString("wind_dir"));

    private static final RowMapper<WeatherForecast> FORECAST = (rs, rowNum) -> new WeatherForecast(
            rs.getString("forecast_date"),
            rs.getString("condition"),
            nullableDouble(rs, "temp_min"),
            nullableDouble(rs, "temp_max"),
            null);

    public WeatherRepository(JdbcTemplate jdbc) {
        super(jdbc);
    }

    public void upsertCurrent(
            long siteId,
            String observedAt,
            Double temperature,
            Double humidity,
            String condition,
            String precipitation,
            Double windSpeed,
            String windDir) {
        jdbc.update(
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
                siteId, observedAt, temperature, humidity, condition, precipitation, windSpeed, windDir);
    }

    public Optional<WeatherCurrent> findCurrent(long siteId) {
        return jdbc
                .query(
                        """
                        SELECT observed_at, temperature, humidity, condition, precipitation, wind_speed, wind_dir
                          FROM weather_current
                         WHERE site_id = ?
                         ORDER BY observed_at DESC
                         LIMIT 1
                        """,
                        CURRENT,
                        siteId)
                .stream()
                .findFirst();
    }

    public void upsertForecast(long siteId, String date, String condition, Double tempMin, Double tempMax) {
        jdbc.update(
                """
                INSERT INTO weather_forecast (site_id, forecast_date, condition, temp_min, temp_max)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (site_id, forecast_date) DO UPDATE SET
                    condition = excluded.condition,
                    temp_min  = excluded.temp_min,
                    temp_max  = excluded.temp_max
                """,
                siteId, date, condition, tempMin, tempMax);
    }

    public List<WeatherForecast> findForecast(long siteId, String fromDate, int limit) {
        return jdbc.query(
                """
                SELECT forecast_date, condition, temp_min, temp_max
                  FROM weather_forecast
                 WHERE site_id = ? AND forecast_date >= ?
                 ORDER BY forecast_date
                 LIMIT ?
                """,
                FORECAST,
                siteId,
                fromDate,
                limit);
    }
}
