package kr.smartfarm.repository;

import java.util.List;
import java.util.Optional;
import kr.smartfarm.domain.ControlAction;
import kr.smartfarm.domain.ControlKind;
import kr.smartfarm.domain.Records.ScheduleRule;
import kr.smartfarm.domain.ScheduleType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** 일정 제어 SQL. */
@Repository
public class ScheduleRepository extends JdbcSupport {

    private static final String SCHEDULE_SELECT =
            """
            SELECT s.id, s.house_id, s.device_id, s.name, s.action, s.schedule_type,
                   s.run_time, s.run_date, s.days_of_week, s.duration_min, s.enabled,
                   s.last_run_at, s.sort_order, s.armed_at, s.created_at,
                   h.name AS house_name,
                   d.name AS device_name, d.control_kind
              FROM schedule_rule s
              JOIN house  h ON h.id = s.house_id
              JOIN device d ON d.id = s.device_id
            """;

    private static final RowMapper<ScheduleRule> SCHEDULE = (rs, rowNum) -> new ScheduleRule(
            rs.getLong("id"),
            rs.getLong("house_id"),
            rs.getLong("device_id"),
            rs.getString("name"),
            ControlAction.of(rs.getString("action")),
            ScheduleType.of(rs.getString("schedule_type")),
            rs.getString("run_time"),
            rs.getString("run_date"),
            rs.getString("days_of_week"),
            nullableInt(rs, "duration_min"),
            rs.getBoolean("enabled"),
            rs.getString("last_run_at"),
            rs.getInt("sort_order"),
            rs.getString("house_name"),
            rs.getString("device_name"),
            ControlKind.of(rs.getString("control_kind")),
            rs.getString("armed_at"),
            rs.getString("created_at"));

    public ScheduleRepository(JdbcTemplate jdbc) {
        super(jdbc);
    }

    public List<ScheduleRule> findAll(long siteId, boolean enabledOnly) {
        String sql = SCHEDULE_SELECT + " WHERE h.site_id = ?"
                + (enabledOnly ? " AND s.enabled = 1" : "")
                + " ORDER BY s.sort_order, s.id";
        return jdbc.query(sql, SCHEDULE, siteId);
    }

    public Optional<ScheduleRule> findById(long scheduleId) {
        return jdbc.query(SCHEDULE_SELECT + " WHERE s.id = ?", SCHEDULE, scheduleId).stream()
                .findFirst();
    }

    public long create(
            long houseId,
            long deviceId,
            String name,
            ControlAction action,
            ScheduleType scheduleType,
            String runTime,
            String runDate,
            String daysOfWeek,
            Integer durationMin,
            boolean enabled,
            int sortOrder) {
        return insert(
                """
                INSERT INTO schedule_rule
                    (house_id, device_id, name, action, schedule_type, run_time, run_date,
                     days_of_week, duration_min, enabled, sort_order)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                houseId, deviceId, name, action.code(), scheduleType.code(), runTime, runDate,
                daysOfWeek, durationMin, enabled ? 1 : 0, sortOrder);
    }

    /** 사용 여부 변경. 새로 켜면 그 이전에 지난 실행 시각은 따라잡지 않는다. */
    public void setEnabled(long scheduleId, boolean enabled, String nowIso) {
        int value = enabled ? 1 : 0;
        jdbc.update(
                """
                UPDATE schedule_rule
                   SET armed_at = CASE WHEN enabled = 0 AND ? = 1 THEN ? ELSE armed_at END,
                       enabled = ?
                 WHERE id = ?
                """,
                value, nowIso, value, scheduleId);
    }

    public void markRun(long scheduleId, String runAt) {
        jdbc.update("UPDATE schedule_rule SET last_run_at = ? WHERE id = ?", runAt, scheduleId);
    }

    public void delete(long scheduleId) {
        jdbc.update("DELETE FROM schedule_rule WHERE id = ?", scheduleId);
    }

    public int count(long siteId) {
        Integer count = jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM schedule_rule s JOIN house h ON h.id = s.house_id WHERE h.site_id = ?
                """,
                Integer.class,
                siteId);
        return count == null ? 0 : count;
    }
}
