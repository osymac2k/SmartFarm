package kr.smartfarm.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import kr.smartfarm.domain.Records.ReadingPoint;
import kr.smartfarm.domain.Records.ReadingStats;
import kr.smartfarm.domain.Records.Sensor;
import kr.smartfarm.domain.Records.SensorValue;
import kr.smartfarm.domain.SensorScope;
import kr.smartfarm.domain.SensorType;
import kr.smartfarm.domain.ValueKind;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** 센서 및 계측값 SQL. */
@Repository
public class SensorRepository extends JdbcSupport {

    private static final String SENSOR_SELECT =
            """
            SELECT s.id, s.site_id, s.house_id, s.code, s.name, s.sensor_type, s.scope,
                   s.unit, s.value_kind, s.min_value, s.max_value, s.sort_order,
                   h.name AS house_name
              FROM sensor s
              LEFT JOIN house h ON h.id = s.house_id
            """;

    private static final RowMapper<Sensor> SENSOR = (rs, rowNum) -> mapSensor(rs);

    private static final RowMapper<SensorValue> SENSOR_VALUE = (rs, rowNum) -> new SensorValue(
            mapSensor(rs), nullableDouble(rs, "value"), rs.getString("state_text"), rs.getString("measured_at"));

    private static final RowMapper<ReadingPoint> POINT = (rs, rowNum) -> new ReadingPoint(
            rs.getString("measured_at"),
            nullableDouble(rs, "value"),
            nullableDouble(rs, "min_value"),
            nullableDouble(rs, "max_value"),
            nullableInt(rs, "samples"));

    public SensorRepository(JdbcTemplate jdbc) {
        super(jdbc);
    }

    private static Sensor mapSensor(ResultSet rs) throws SQLException {
        return new Sensor(
                rs.getLong("id"),
                rs.getLong("site_id"),
                nullableLong(rs, "house_id"),
                rs.getString("code"),
                rs.getString("name"),
                SensorType.of(rs.getString("sensor_type")),
                SensorScope.of(rs.getString("scope")),
                rs.getString("unit"),
                ValueKind.of(rs.getString("value_kind")),
                nullableDouble(rs, "min_value"),
                nullableDouble(rs, "max_value"),
                rs.getInt("sort_order"),
                rs.getString("house_name"));
    }

    public List<Sensor> findAll(long siteId) {
        return jdbc.query(
                SENSOR_SELECT
                        + " WHERE s.site_id = ? AND s.is_active = 1 ORDER BY s.scope ASC, s.house_id, s.sort_order, s.id",
                SENSOR,
                siteId);
    }

    public Optional<Sensor> findById(long sensorId) {
        return jdbc.query(SENSOR_SELECT + " WHERE s.id = ?", SENSOR, sensorId).stream().findFirst();
    }

    public Optional<Sensor> findByCode(long siteId, String code) {
        return jdbc.query(SENSOR_SELECT + " WHERE s.site_id = ? AND s.code = ?", SENSOR, siteId, code).stream()
                .findFirst();
    }

    /** 센서별 최신 계측값 (뷰 v_sensor_latest 사용). */
    public List<SensorValue> findLatestValues(long siteId) {
        return jdbc.query(
                """
                SELECT v.sensor_id AS id, v.site_id, v.house_id, v.code, v.name, v.sensor_type, v.scope,
                       v.unit, v.value_kind, v.sort_order, v.value, v.state_text, v.measured_at,
                       s.min_value, s.max_value, h.name AS house_name
                  FROM v_sensor_latest v
                  JOIN sensor s ON s.id = v.sensor_id
                  LEFT JOIN house h ON h.id = v.house_id
                 WHERE v.site_id = ?
                 ORDER BY v.scope ASC, v.house_id, v.sort_order, v.sensor_id
                """,
                SENSOR_VALUE,
                siteId);
    }

    public Map<Long, SensorValue> latestValueMap(long siteId) {
        Map<Long, SensorValue> map = new LinkedHashMap<>();
        for (SensorValue value : findLatestValues(siteId)) {
            map.put(value.sensor().id(), value);
        }
        return map;
    }

    public long insertReading(long sensorId, String measuredAt, double value, String stateText) {
        return insert(
                "INSERT INTO sensor_reading (sensor_id, measured_at, value, state_text) VALUES (?, ?, ?, ?)",
                sensorId, measuredAt, value, stateText);
    }

    public int insertReadings(List<Object[]> rows) {
        int[] result = jdbc.batchUpdate(
                "INSERT INTO sensor_reading (sensor_id, measured_at, value, state_text) VALUES (?, ?, ?, ?)", rows);
        return result.length;
    }

    /** 구간 평균으로 다운샘플링한 시계열 (차트용). */
    public List<ReadingPoint> findDownsampled(long sensorId, String startIso, int bucketMinutes) {
        return jdbc.query(
                """
                SELECT MIN(measured_at) AS measured_at,
                       ROUND(AVG(value), 2) AS value,
                       ROUND(MIN(value), 2) AS min_value,
                       ROUND(MAX(value), 2) AS max_value,
                       COUNT(*) AS samples
                  FROM sensor_reading
                 WHERE sensor_id = ? AND measured_at >= ?
                 GROUP BY CAST(strftime('%s', measured_at) / (? * 60) AS INTEGER)
                 ORDER BY measured_at
                """,
                POINT,
                sensorId,
                startIso,
                bucketMinutes);
    }

    public ReadingStats statsSince(long sensorId, String startIso) {
        return jdbc.queryForObject(
                """
                SELECT COUNT(*)             AS samples,
                       ROUND(AVG(value), 2) AS avg_value,
                       ROUND(MIN(value), 2) AS min_value,
                       ROUND(MAX(value), 2) AS max_value
                  FROM sensor_reading
                 WHERE sensor_id = ? AND measured_at >= ?
                """,
                (rs, rowNum) -> new ReadingStats(
                        rs.getInt("samples"),
                        nullableDouble(rs, "avg_value"),
                        nullableDouble(rs, "min_value"),
                        nullableDouble(rs, "max_value")),
                sensorId,
                startIso);
    }

    /** 임계치를 위반한 과거 계측값 (알람 이력 생성용). 연산자는 호출측에서 화이트리스트 검증한다. */
    public List<ReadingPoint> findViolations(long sensorId, String startIso, String operatorSymbol, double value) {
        return jdbc.query(
                """
                SELECT measured_at, value, NULL AS min_value, NULL AS max_value, NULL AS samples
                  FROM sensor_reading
                 WHERE sensor_id = ? AND measured_at >= ? AND value %s ?
                 ORDER BY measured_at
                """
                        .formatted(operatorSymbol),
                POINT,
                sensorId,
                startIso,
                value);
    }

    public int purgeBefore(String cutoffIso) {
        return jdbc.update("DELETE FROM sensor_reading WHERE measured_at < ?", cutoffIso);
    }

    public int countActive(long siteId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sensor WHERE site_id = ? AND is_active = 1", Integer.class, siteId);
        return count == null ? 0 : count;
    }
}
