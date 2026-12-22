package kr.smartfarm.repository;

import java.util.List;
import java.util.Optional;
import kr.smartfarm.domain.ControlAction;
import kr.smartfarm.domain.Records.DeviceTimer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** 지속 시간이 끝났을 때 할 동작의 예약 SQL. */
@Repository
public class TimerRepository extends JdbcSupport {

    private static final String TIMER_SELECT =
            """
            SELECT t.device_id, t.activates, t.action, t.due_at, t.duration_min, t.schedule_id,
                   s.name AS schedule_name, d.name AS device_name
              FROM device_timer t
              JOIN device d ON d.id = t.device_id
              JOIN house  h ON h.id = d.house_id
              LEFT JOIN schedule_rule s ON s.id = t.schedule_id
            """;

    private static final RowMapper<DeviceTimer> TIMER = (rs, rowNum) -> new DeviceTimer(
            rs.getLong("device_id"),
            rs.getBoolean("activates"),
            ControlAction.of(rs.getString("action")),
            rs.getString("due_at"),
            rs.getInt("duration_min"),
            nullableLong(rs, "schedule_id"),
            rs.getString("schedule_name"),
            rs.getString("device_name"));

    public TimerRepository(JdbcTemplate jdbc) {
        super(jdbc);
    }

    /** 장비별로 끄기, 다시 켜기 순서. */
    public List<DeviceTimer> findAll(long siteId) {
        return jdbc.query(TIMER_SELECT + " WHERE h.site_id = ? ORDER BY t.device_id, t.activates", TIMER, siteId);
    }

    public Optional<DeviceTimer> find(long deviceId, boolean activates) {
        return jdbc
                .query(
                        TIMER_SELECT + " WHERE t.device_id = ? AND t.activates = ?",
                        TIMER,
                        deviceId,
                        activates ? 1 : 0)
                .stream()
                .findFirst();
    }

    /** 예약을 저장한다. 장비의 응답을 기다리는 동안 지워진 일정이어도 예약은 남긴다. */
    public void set(
            long deviceId, boolean activates, ControlAction action, String dueAt, int durationMin, Long scheduleId) {
        jdbc.update(
                """
                INSERT OR REPLACE INTO device_timer (device_id, activates, action, due_at, duration_min, schedule_id)
                VALUES (?, ?, ?, ?, ?, (SELECT id FROM schedule_rule WHERE id = ?))
                """,
                deviceId, activates ? 1 : 0, action.code(), dueAt, durationMin, scheduleId);
    }

    public void move(long deviceId, boolean activates, String dueAt) {
        jdbc.update(
                "UPDATE device_timer SET due_at = ? WHERE device_id = ? AND activates = ?",
                dueAt,
                deviceId,
                activates ? 1 : 0);
    }

    public void clear(long deviceId, boolean activates) {
        jdbc.update("DELETE FROM device_timer WHERE device_id = ? AND activates = ?", deviceId, activates ? 1 : 0);
    }

    public void clearAll(long deviceId) {
        jdbc.update("DELETE FROM device_timer WHERE device_id = ?", deviceId);
    }
}
