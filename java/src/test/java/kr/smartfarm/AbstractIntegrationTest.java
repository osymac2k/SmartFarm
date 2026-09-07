package kr.smartfarm;

import java.util.List;
import kr.smartfarm.config.DatabaseInitializer;
import kr.smartfarm.repository.SensorRepository;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/** 매 테스트마다 기준정보만 남긴 깨끗한 DB 로 시작한다. */
@SpringBootTest
@TestPropertySource(
        properties = {
            "smartfarm.db-path=${java.io.tmpdir}/smartfarm-test.db",
            "smartfarm.engine-enabled=false",
            "smartfarm.simulator-enabled=false"
        })
public abstract class AbstractIntegrationTest {

    private static final List<String> TABLES = List.of(
            "alarm",
            "alarm_threshold",
            "control_log",
            "automation_condition",
            "automation_rule",
            "schedule_rule",
            "sensor_reading",
            "device",
            "sensor",
            "notice",
            "weather_current",
            "weather_forecast",
            "house",
            "site",
            "app_user");

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected DatabaseInitializer databaseInitializer;

    @Autowired
    protected SensorRepository sensors;

    @BeforeEach
    void resetDatabase() {
        jdbc.execute("PRAGMA foreign_keys = OFF");
        TABLES.forEach(table -> jdbc.update("DELETE FROM " + table));
        try {
            jdbc.update("DELETE FROM sqlite_sequence");
        } catch (RuntimeException ignored) {
            // AUTOINCREMENT 시퀀스 테이블이 아직 없으면 무시한다.
        }
        databaseInitializer.loadSeed();
        jdbc.execute("PRAGMA foreign_keys = ON");
    }

    /** 센서 코드로 계측값을 넣는 헬퍼. */
    protected long reading(String code, double value) {
        return reading(code, value, null, null);
    }

    protected long reading(String code, double value, String stateText, String measuredAt) {
        var sensor = sensors.findByCode(1, code).orElseThrow(() -> new IllegalArgumentException("센서 없음: " + code));
        String at = measuredAt != null ? measuredAt : kr.smartfarm.util.TimeUtil.toIso(java.time.Instant.now());
        return sensors.insertReading(sensor.id(), at, value, stateText);
    }
}
