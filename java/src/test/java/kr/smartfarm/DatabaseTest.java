package kr.smartfarm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import kr.smartfarm.util.PasswordHasher;
import kr.smartfarm.util.TimeUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

@DisplayName("스키마 / 시드 / 보관정책")
class DatabaseTest extends AbstractIntegrationTest {

    private int count(String table) {
        Integer value = jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
        return value == null ? 0 : value;
    }

    @Test
    @DisplayName("기준정보 시드가 화면 구성과 일치한다")
    void schemaAndSeedCounts() {
        assertThat(count("sensor")).isEqualTo(8);
        assertThat(count("automation_rule")).isEqualTo(7);
        assertThat(count("automation_condition")).isEqualTo(9);
        assertThat(count("schedule_rule")).isEqualTo(19);
        assertThat(count("device")).isEqualTo(5);
    }

    @Test
    @DisplayName("최신값 뷰는 가장 최근 계측값을 돌려준다")
    void latestViewReturnsNewestReading() {
        reading("EXT_TEMP", 10.0, null, TimeUtil.toIso(Instant.now().minus(Duration.ofHours(2))));
        reading("EXT_TEMP", 28.4);

        assertThat(sensors.latestValueMap(1).get(1L).value()).isEqualTo(28.4);
    }

    @Test
    @DisplayName("외래키 제약이 동작한다")
    void foreignKeysAreEnforced() {
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO sensor_reading (sensor_id, measured_at, value) VALUES (?, ?, ?)",
                        9999,
                        TimeUtil.toIso(Instant.now()),
                        1.0))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("FOREIGN KEY");
    }

    @Test
    @DisplayName("규칙을 지우면 조건도 함께 삭제된다")
    void cascadeDeleteRemovesConditions() {
        jdbc.update("DELETE FROM automation_rule WHERE id = 1");

        assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM automation_condition WHERE rule_id = 1", Integer.class))
                .isZero();
    }

    @Test
    @DisplayName("보관기간이 지난 계측값을 정리한다")
    void purgeOldReadings() {
        reading("EXT_TEMP", 12.0, null, TimeUtil.toIso(Instant.now().minus(Duration.ofDays(40))));
        reading("EXT_TEMP", 24.0);

        sensors.purgeBefore(TimeUtil.toIso(Instant.now().minus(Duration.ofDays(30))));
        assertThat(count("sensor_reading")).isEqualTo(1);
    }

    @Test
    @DisplayName("비밀번호 해시 검증")
    void passwordHashingRoundtrip() {
        String stored = PasswordHasher.hash("smartfarm");

        assertThat(PasswordHasher.verify("smartfarm", stored)).isTrue();
        assertThat(PasswordHasher.verify("wrong", stored)).isFalse();
    }
}
