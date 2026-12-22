package kr.smartfarm.repository;

import java.util.List;
import java.util.Optional;
import kr.smartfarm.domain.AlarmLevel;
import kr.smartfarm.domain.Operator;
import kr.smartfarm.domain.Records.Alarm;
import kr.smartfarm.domain.Records.AlarmThreshold;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** 알람 임계치/발생 SQL. */
@Repository
public class AlarmRepository extends JdbcSupport {

    private static final RowMapper<AlarmThreshold> THRESHOLD = (rs, rowNum) -> new AlarmThreshold(
            rs.getLong("id"),
            rs.getLong("sensor_id"),
            AlarmLevel.of(rs.getString("level")),
            Operator.of(rs.getString("operator")),
            rs.getDouble("value_num"),
            rs.getString("message"),
            rs.getBoolean("enabled"),
            rs.getString("sensor_name"),
            rs.getString("unit"),
            nullableLong(rs, "house_id"));

    private static final RowMapper<Alarm> ALARM = (rs, rowNum) -> new Alarm(
            rs.getLong("id"),
            rs.getLong("sensor_id"),
            rs.getString("sensor_name"),
            AlarmLevel.of(rs.getString("level")),
            nullableDouble(rs, "value"),
            rs.getString("unit"),
            rs.getString("message"),
            rs.getString("occurred_at"),
            rs.getString("acknowledged_at"),
            rs.getString("house_name"));

    public AlarmRepository(JdbcTemplate jdbc) {
        super(jdbc);
    }

    public List<AlarmThreshold> findThresholds(long siteId, boolean enabledOnly) {
        String sql =
                """
                SELECT t.id, t.sensor_id, t.level, t.operator, t.value_num, t.message, t.enabled,
                       s.name AS sensor_name, s.unit, s.house_id
                  FROM alarm_threshold t
                  JOIN sensor s ON s.id = t.sensor_id
                 WHERE s.site_id = ?
                """
                + (enabledOnly ? " AND t.enabled = 1" : "")
                + " ORDER BY t.sensor_id, t.id";
        return jdbc.query(sql, THRESHOLD, siteId);
    }

    public long insertAlarm(
            long sensorId, Long thresholdId, AlarmLevel level, Double value, String message, String occurredAt) {
        return insert(
                """
                INSERT INTO alarm (sensor_id, threshold_id, level, value, message, occurred_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                sensorId, thresholdId, level.code(), value, message, occurredAt);
    }

    public List<Alarm> findAlarms(long siteId, int limit, boolean unacknowledgedOnly) {
        String sql =
                """
                SELECT a.id, a.sensor_id, a.level, a.value, a.message, a.occurred_at, a.acknowledged_at,
                       s.name AS sensor_name, s.unit, h.name AS house_name
                  FROM alarm a
                  JOIN sensor s ON s.id = a.sensor_id
                  LEFT JOIN house h ON h.id = s.house_id
                 WHERE s.site_id = ?
                """
                + (unacknowledgedOnly ? " AND a.acknowledged_at IS NULL" : "")
                + " ORDER BY a.occurred_at DESC, a.id DESC LIMIT ?";
        return jdbc.query(sql, ALARM, siteId, limit);
    }

    public int countUnacknowledged(long siteId) {
        Integer count = jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM alarm a JOIN sensor s ON s.id = a.sensor_id
                 WHERE s.site_id = ? AND a.acknowledged_at IS NULL
                """,
                Integer.class,
                siteId);
        return count == null ? 0 : count;
    }

    public void acknowledge(long alarmId, String acknowledgedAt) {
        jdbc.update(
                "UPDATE alarm SET acknowledged_at = ? WHERE id = ? AND acknowledged_at IS NULL",
                acknowledgedAt,
                alarmId);
    }

    public int acknowledgeAll(long siteId, String acknowledgedAt) {
        return jdbc.update(
                """
                UPDATE alarm SET acknowledged_at = ?
                 WHERE acknowledged_at IS NULL
                   AND sensor_id IN (SELECT id FROM sensor WHERE site_id = ?)
                """,
                acknowledgedAt,
                siteId);
    }

    /** 마지막에 기록된 알람의 시각. 시계가 틀렸던 동안의 미래 시각이 계속 최신으로 남지 않게 기록 순서로 찾는다. */
    public Optional<String> findLastOccurrence(long thresholdId) {
        return jdbc
                .query(
                        "SELECT occurred_at FROM alarm WHERE threshold_id = ? ORDER BY id DESC LIMIT 1",
                        (rs, rowNum) -> rs.getString("occurred_at"),
                        thresholdId)
                .stream()
                .findFirst();
    }
}
