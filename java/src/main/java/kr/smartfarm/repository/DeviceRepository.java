package kr.smartfarm.repository;

import java.util.List;
import java.util.Optional;
import kr.smartfarm.domain.ControlKind;
import kr.smartfarm.domain.DeviceState;
import kr.smartfarm.domain.Records.Device;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** 제어 장비 SQL. */
@Repository
public class DeviceRepository extends JdbcSupport {

    private static final String DEVICE_SELECT =
            """
            SELECT d.id, d.house_id, d.code, d.name, d.device_type, d.control_kind,
                   d.state, d.level, d.is_quick, d.sort_order, d.is_active, d.updated_at,
                   h.name AS house_name
              FROM device d
              JOIN house h ON h.id = d.house_id
            """;

    private static final RowMapper<Device> DEVICE = (rs, rowNum) -> new Device(
            rs.getLong("id"),
            rs.getLong("house_id"),
            rs.getString("code"),
            rs.getString("name"),
            rs.getString("device_type"),
            ControlKind.of(rs.getString("control_kind")),
            DeviceState.of(rs.getString("state")),
            rs.getInt("level"),
            rs.getBoolean("is_quick"),
            rs.getInt("sort_order"),
            rs.getBoolean("is_active"),
            rs.getString("updated_at"),
            rs.getString("house_name"));

    public DeviceRepository(JdbcTemplate jdbc) {
        super(jdbc);
    }

    public List<Device> findAll(long siteId, boolean quickOnly) {
        String sql = DEVICE_SELECT + " WHERE h.site_id = ? AND d.is_active = 1"
                + (quickOnly ? " AND d.is_quick = 1" : "")
                + " ORDER BY d.sort_order, d.id";
        return jdbc.query(sql, DEVICE, siteId);
    }

    public Optional<Device> findById(long deviceId) {
        return jdbc.query(DEVICE_SELECT + " WHERE d.id = ?", DEVICE, deviceId).stream().findFirst();
    }

    public void updateState(long deviceId, DeviceState state, String updatedAt) {
        jdbc.update("UPDATE device SET state = ?, updated_at = ? WHERE id = ?", state.code(), updatedAt, deviceId);
    }

    public int count(long siteId) {
        Integer count = jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM device d JOIN house h ON h.id = d.house_id
                 WHERE h.site_id = ? AND d.is_active = 1
                """,
                Integer.class,
                siteId);
        return count == null ? 0 : count;
    }
}
