package kr.smartfarm.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import kr.smartfarm.domain.RainState;
import kr.smartfarm.domain.Records.ReadingPoint;
import kr.smartfarm.domain.Records.ReadingStats;
import kr.smartfarm.domain.Records.Sensor;
import kr.smartfarm.domain.Records.SensorValue;
import kr.smartfarm.domain.SensorScope;
import kr.smartfarm.domain.SensorType;
import kr.smartfarm.domain.ValueKind;
import kr.smartfarm.util.TimeUtil;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** 센서 및 계측값 SQL. */
@Repository
public class SensorRepository extends JdbcSupport {

    /** SQLite 는 숫자 열에도 'ERR' 같은 문자열을 저장하고 평균에서는 0 으로 센다. 유한한 숫자만 골라낸다. */
    public static final String IS_NUMBER = "value BETWEEN -1e300 AND 1e300";

    private static final String SENSOR_SELECT =
            """
            SELECT s.id, s.site_id, s.house_id, s.code, s.name, s.sensor_type, s.scope,
                   s.unit, s.value_kind, s.min_value, s.max_value, s.sort_order,
                   h.name AS house_name
              FROM sensor s
              LEFT JOIN house h ON h.id = s.house_id
            """;

    private static final RowMapper<Sensor> SENSOR = (rs, rowNum) -> mapSensor(rs);

    private static final RowMapper<SensorValue> SENSOR_VALUE = (rs, rowNum) -> {
        Sensor sensor = mapSensor(rs);
        Double value = finiteDouble(rs, "value");
        String stateText = value == null ? null : rs.getString("state_text");
        // 외부 수집기가 0/1 만 적재해도 감우 조건과 화면이 동작하도록 상태 문자열을 채운다.
        if (sensor.type() == SensorType.RAIN && value != null && (stateText == null || stateText.isEmpty())) {
            stateText = RainState.of(value);
        }
        return new SensorValue(sensor, value, stateText, rs.getString("measured_at"));
    };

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

    /**
     * 센서별 최신 계측값.
     *
     * <p>제어에 쓸 수 있는 시간 범위 안에서는 마지막에 들어온 값을 쓴다. 시계가 뒤로 바로잡힌 뒤에도
     * 앞선 시각으로 저장된 이전 값이 새 값을 가리지 않는다. 범위 안에 없으면 그 이전의 최신값을 보여준다.
     */
    public List<SensorValue> findLatestValues(long siteId, Instant now, Duration limit) {
        String oldest = TimeUtil.toIso(now.minus(limit));
        String newest = TimeUtil.toIso(now.plus(limit));
        return jdbc.query(
                """
                SELECT s.id, s.site_id, s.house_id, s.code, s.name, s.sensor_type, s.scope,
                       s.unit, s.value_kind, s.min_value, s.max_value, s.sort_order,
                       r.value, r.state_text, r.measured_at, h.name AS house_name
                  FROM sensor s
                  LEFT JOIN sensor_reading r
                         ON r.id = COALESCE(
                                (SELECT MAX(r2.id) FROM sensor_reading r2
                                  WHERE r2.sensor_id = s.id AND r2.measured_at BETWEEN ? AND ?),
                                (SELECT r2.id FROM sensor_reading r2
                                  WHERE r2.sensor_id = s.id AND r2.measured_at < ?
                                  ORDER BY r2.measured_at DESC, r2.id DESC
                                  LIMIT 1))
                  LEFT JOIN house h ON h.id = s.house_id
                 WHERE s.site_id = ? AND s.is_active = 1
                 ORDER BY s.scope ASC, s.house_id, s.sort_order, s.id
                """,
                SENSOR_VALUE,
                oldest,
                newest,
                oldest,
                siteId);
    }

    /** 제어·알람 판단용 최신값. 값이 없거나 오래된 센서는 빠진다. */
    public Map<Long, SensorValue> freshValueMap(long siteId, Instant now, Duration limit) {
        Map<Long, SensorValue> map = new HashMap<>();
        for (SensorValue value : findLatestValues(siteId, now, limit)) {
            if (value.hasValue() && TimeUtil.isWithin(value.measuredAt(), now, limit)) {
                map.put(value.sensor().id(), value);
            }
        }
        return map;
    }

    public long insertReading(long sensorId, String measuredAt, double value, String stateText) {
        return insert(
                "INSERT INTO sensor_reading (sensor_id, measured_at, value, state_text) VALUES (?, ?, ?, ?)",
                sensorId, measuredAt, value, stateText);
    }

    /** 한꺼번에 저장한다. 값마다 디스크에 기록하면 과거 데이터를 만들 때 오래 걸린다. */
    @Transactional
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
                 WHERE sensor_id = ? AND measured_at >= ? AND %s
                 GROUP BY CAST(strftime('%%s', measured_at) / (? * 60) AS INTEGER)
                 ORDER BY measured_at
                """
                        .formatted(IS_NUMBER),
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
                 WHERE sensor_id = ? AND measured_at >= ? AND %s
                """
                        .formatted(IS_NUMBER),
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
                 WHERE sensor_id = ? AND measured_at >= ? AND %s AND value %s ?
                 ORDER BY measured_at
                """
                        .formatted(IS_NUMBER, operatorSymbol),
                POINT,
                sensorId,
                startIso,
                value);
    }

    /** 오래된 계측값을 limit 건까지 지우고 지운 건수를 돌려준다. */
    public int purgeBefore(String cutoffIso, int limit) {
        return jdbc.update(
                """
                DELETE FROM sensor_reading
                 WHERE id IN (
                       SELECT r.id
                         FROM sensor s
                        CROSS JOIN sensor_reading r ON r.sensor_id = s.id AND r.measured_at < ?
                        LIMIT ?)
                """,
                cutoffIso,
                limit);
    }

    public int countActive(long siteId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sensor WHERE site_id = ? AND is_active = 1", Integer.class, siteId);
        return count == null ? 0 : count;
    }
}
