package kr.smartfarm.repository;

import java.util.List;
import kr.smartfarm.domain.ControlAction;
import kr.smartfarm.domain.ControlSource;
import kr.smartfarm.domain.DeviceState;
import kr.smartfarm.domain.Records.ControlLogEntry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** 제어 이력 SQL. */
@Repository
public class ControlLogRepository extends JdbcSupport {

    private static final String LOG_SELECT =
            """
            SELECT l.id, l.device_id, l.action, l.source, l.rule_id, l.actor,
                   l.prev_state, l.next_state, l.result, l.message, l.created_at,
                   d.name AS device_name, h.name AS house_name
              FROM control_log l
              JOIN device d ON d.id = l.device_id
              JOIN house  h ON h.id = d.house_id
            """;

    private static final RowMapper<ControlLogEntry> LOG = (rs, rowNum) -> new ControlLogEntry(
            rs.getLong("id"),
            rs.getLong("device_id"),
            rs.getString("device_name"),
            rs.getString("house_name"),
            ControlAction.of(rs.getString("action")),
            ControlSource.of(rs.getString("source")),
            nullableLong(rs, "rule_id"),
            rs.getString("actor"),
            rs.getString("prev_state"),
            rs.getString("next_state"),
            rs.getString("result"),
            rs.getString("message"),
            rs.getString("created_at"));

    public ControlLogRepository(JdbcTemplate jdbc) {
        super(jdbc);
    }

    public long insertLog(
            long deviceId,
            ControlAction action,
            ControlSource source,
            String createdAt,
            Long ruleId,
            String actor,
            DeviceState prevState,
            DeviceState nextState,
            String result,
            String message) {
        return insert(
                """
                INSERT INTO control_log
                    (device_id, action, source, rule_id, actor, prev_state, next_state, result, message, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                deviceId,
                action.code(),
                source.code(),
                ruleId,
                actor,
                prevState == null ? null : prevState.code(),
                nextState == null ? null : nextState.code(),
                result,
                message,
                createdAt);
    }

    /** since 이후로 이 장비가 같은 실패만 되풀이하고 있는지. 재시도할 때마다 이력을 남기지 않기 위해 쓴다. */
    public boolean isRepeatedFailure(
            long deviceId, ControlAction action, ControlSource source, String message, String sinceIso, String nowIso) {
        return !jdbc.queryForList(
                        """
                        SELECT 1 FROM control_log f
                         WHERE f.created_at BETWEEN ? AND ?
                           AND f.device_id = ? AND f.action = ? AND f.source = ? AND f.message = ? AND f.result = 'failed'
                           AND NOT EXISTS (SELECT 1 FROM control_log l
                                            WHERE l.created_at >= f.created_at AND l.device_id = f.device_id
                                              AND l.id > f.id AND l.result <> 'failed')
                         LIMIT 1
                        """,
                        Integer.class,
                        sinceIso,
                        nowIso,
                        deviceId,
                        action.code(),
                        source.code(),
                        message)
                .isEmpty();
    }

    public List<ControlLogEntry> findRecent(long siteId, int limit, String sinceIso, Long deviceId) {
        StringBuilder sql = new StringBuilder(LOG_SELECT).append(" WHERE h.site_id = ?");
        List<Object> params = new java.util.ArrayList<>();
        params.add(siteId);
        if (sinceIso != null) {
            sql.append(" AND l.created_at >= ?");
            params.add(sinceIso);
        }
        if (deviceId != null) {
            sql.append(" AND l.device_id = ?");
            params.add(deviceId);
        }
        sql.append(" ORDER BY l.created_at DESC, l.id DESC LIMIT ?");
        params.add(limit);
        return jdbc.query(sql.toString(), LOG, params.toArray());
    }
}
