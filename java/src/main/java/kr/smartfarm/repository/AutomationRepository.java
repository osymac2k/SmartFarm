package kr.smartfarm.repository;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import kr.smartfarm.domain.ControlAction;
import kr.smartfarm.domain.ControlKind;
import kr.smartfarm.domain.DeviceState;
import kr.smartfarm.domain.LogicOp;
import kr.smartfarm.domain.Operator;
import kr.smartfarm.domain.Records.AutomationCondition;
import kr.smartfarm.domain.Records.AutomationRule;
import kr.smartfarm.domain.ValueKind;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** 자동 제어 규칙 SQL. */
@Repository
public class AutomationRepository extends JdbcSupport {

    private static final String RULE_SELECT =
            """
            SELECT r.id, r.house_id, r.device_id, r.name, r.action, r.logic_op,
                   r.cooldown_sec, r.enabled, r.last_fired_at, r.sort_order,
                   h.name AS house_name,
                   d.name AS device_name, d.control_kind, d.state AS device_state
              FROM automation_rule r
              JOIN house  h ON h.id = r.house_id
              JOIN device d ON d.id = r.device_id
            """;

    private static final RowMapper<AutomationRule> RULE = (rs, rowNum) -> new AutomationRule(
            rs.getLong("id"),
            rs.getLong("house_id"),
            rs.getLong("device_id"),
            rs.getString("name"),
            ControlAction.of(rs.getString("action")),
            LogicOp.of(rs.getString("logic_op")),
            rs.getInt("cooldown_sec"),
            rs.getBoolean("enabled"),
            rs.getString("last_fired_at"),
            rs.getInt("sort_order"),
            rs.getString("house_name"),
            rs.getString("device_name"),
            ControlKind.of(rs.getString("control_kind")),
            DeviceState.of(rs.getString("device_state")),
            List.of());

    private static final RowMapper<AutomationCondition> CONDITION = (rs, rowNum) -> new AutomationCondition(
            rs.getLong("id"),
            rs.getLong("rule_id"),
            rs.getLong("sensor_id"),
            Operator.of(rs.getString("operator")),
            nullableDouble(rs, "value_num"),
            rs.getString("value_text"),
            rs.getInt("seq"),
            rs.getString("sensor_name"),
            rs.getString("unit"),
            ValueKind.of(rs.getString("value_kind")));

    public AutomationRepository(JdbcTemplate jdbc) {
        super(jdbc);
    }

    public List<AutomationRule> findAll(long siteId, boolean enabledOnly) {
        String sql = RULE_SELECT + " WHERE h.site_id = ?"
                + (enabledOnly ? " AND r.enabled = 1" : "")
                + " ORDER BY r.sort_order, r.id";
        List<AutomationRule> rules = jdbc.query(sql, RULE, siteId);
        Map<Long, List<AutomationCondition>> conditions =
                findConditions(rules.stream().map(AutomationRule::id).toList());

        List<AutomationRule> result = new ArrayList<>(rules.size());
        for (AutomationRule rule : rules) {
            result.add(rule.withConditions(conditions.getOrDefault(rule.id(), List.of())));
        }
        return result;
    }

    public Optional<AutomationRule> findById(long ruleId) {
        return jdbc.query(RULE_SELECT + " WHERE r.id = ?", RULE, ruleId).stream()
                .findFirst()
                .map(rule -> rule.withConditions(findConditions(List.of(ruleId)).getOrDefault(ruleId, List.of())));
    }

    public Map<Long, List<AutomationCondition>> findConditions(List<Long> ruleIds) {
        if (ruleIds.isEmpty()) {
            return Map.of();
        }
        String placeholders = String.join(",", ruleIds.stream().map(id -> "?").toList());
        List<AutomationCondition> rows = jdbc.query(
                """
                SELECT c.id, c.rule_id, c.sensor_id, c.operator, c.value_num, c.value_text, c.seq,
                       s.name AS sensor_name, s.unit, s.value_kind
                  FROM automation_condition c
                  JOIN sensor s ON s.id = c.sensor_id
                 WHERE c.rule_id IN (%s)
                 ORDER BY c.rule_id, c.seq, c.id
                """
                        .formatted(placeholders),
                CONDITION,
                ruleIds.toArray());

        Map<Long, List<AutomationCondition>> grouped = new HashMap<>();
        for (AutomationCondition condition : rows) {
            grouped.computeIfAbsent(condition.ruleId(), key -> new ArrayList<>()).add(condition);
        }
        return grouped;
    }

    public long createRule(
            long houseId,
            long deviceId,
            String name,
            ControlAction action,
            LogicOp logicOp,
            int cooldownSec,
            boolean enabled,
            int sortOrder) {
        return insert(
                """
                INSERT INTO automation_rule
                    (house_id, device_id, name, action, logic_op, cooldown_sec, enabled, sort_order)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                houseId, deviceId, name, action.code(), logicOp.code(), cooldownSec, enabled ? 1 : 0, sortOrder);
    }

    public long addCondition(
            long ruleId, long sensorId, Operator operator, Double valueNum, String valueText, int seq) {
        return insert(
                """
                INSERT INTO automation_condition (rule_id, sensor_id, operator, value_num, value_text, seq)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                ruleId, sensorId, operator.symbol(), valueNum, valueText, seq);
    }

    public void setEnabled(long ruleId, boolean enabled) {
        jdbc.update("UPDATE automation_rule SET enabled = ? WHERE id = ?", enabled ? 1 : 0, ruleId);
    }

    public void markFired(long ruleId, String firedAt) {
        jdbc.update("UPDATE automation_rule SET last_fired_at = ? WHERE id = ?", firedAt, ruleId);
    }

    public void delete(long ruleId) {
        jdbc.update("DELETE FROM automation_rule WHERE id = ?", ruleId);
    }

    public int count(long siteId) {
        Integer count = jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM automation_rule r JOIN house h ON h.id = r.house_id WHERE h.site_id = ?
                """,
                Integer.class,
                siteId);
        return count == null ? 0 : count;
    }
}
