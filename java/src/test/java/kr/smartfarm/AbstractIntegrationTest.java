package kr.smartfarm;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import kr.smartfarm.config.DatabaseInitializer;
import kr.smartfarm.domain.Records.SensorValue;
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
            "smartfarm.engine-autostart=false",
            "smartfarm.simulator-enabled=false"
        })
public abstract class AbstractIntegrationTest {

    private static final List<String> TABLES = List.of(
            "alarm",
            "alarm_threshold",
            "control_log",
            "automation_condition",
            "automation_rule",
            "device_timer",
            "schedule_rule",
            "sensor_reading",
            "device",
            "sensor",
            "notice",
            "weather_current",
            "weather_forecast",
            "house",
            "site",
            "auth_session",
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
        // 시드 일정이 '방금 등록된 것'으로 취급되지 않도록 과거에 등록된 상태로 만든다
        jdbc.update("UPDATE schedule_rule SET created_at = '2020-01-01T00:00:00Z'");
        jdbc.execute("PRAGMA foreign_keys = ON");
    }

    /** 지금 제어에 쓸 수 있는 센서별 최신값. */
    protected Map<Long, SensorValue> latest() {
        return sensors.freshValueMap(1, Instant.now(), Duration.ofMinutes(5));
    }

    /** 센서 코드로 계측값을 넣는 헬퍼. */
    protected long reading(String code, double value) {
        return reading(code, value, null, null);
    }

    protected long reading(String code, double value, String stateText, String measuredAt) {
        var sensor = sensors.findByCode(1, code).orElseThrow(() -> new IllegalArgumentException("센서 없음: " + code));
        String at = measuredAt != null ? measuredAt : kr.smartfarm.util.TimeUtil.toIso(Instant.now());
        return sensors.insertReading(sensor.id(), at, value, stateText);
    }
}
