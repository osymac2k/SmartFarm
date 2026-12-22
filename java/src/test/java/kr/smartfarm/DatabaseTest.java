package kr.smartfarm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import kr.smartfarm.config.DatabaseInitializer;
import kr.smartfarm.domain.ControlAction;
import kr.smartfarm.domain.LogicOp;
import kr.smartfarm.domain.Operator;
import kr.smartfarm.domain.Records.NewCondition;
import kr.smartfarm.repository.AutomationRepository;
import kr.smartfarm.util.PasswordHasher;
import kr.smartfarm.util.TimeUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;

@DisplayName("스키마 / 시드 / 보관정책")
class DatabaseTest extends AbstractIntegrationTest {

    @Autowired
    AutomationRepository automations;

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
    @DisplayName("최신값은 가장 최근 계측값이다")
    void latestValueIsTheNewestReading() {
        reading("EXT_TEMP", 10.0, null, TimeUtil.toIso(Instant.now().minus(Duration.ofHours(2))));
        reading("EXT_TEMP", 28.4);

        assertThat(latest().get(1L).value()).isEqualTo(28.4);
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
    @DisplayName("조건 저장에 실패하면 규칙도 남지 않는다")
    void ruleAndConditionsAreSavedTogether() {
        var conditions = List.of(
                new NewCondition(4, Operator.GT, 28.0, null, 1), new NewCondition(9999, Operator.GT, 28.0, null, 2));

        assertThatThrownBy(() -> automations.createRule(
                        1, 4, "환기", ControlAction.OPEN, LogicOp.AND, 60, true, 0, conditions))
                .isInstanceOf(DataAccessException.class);
        assertThat(count("automation_rule")).isEqualTo(7);
        assertThat(count("automation_condition")).isEqualTo(9);
    }

    @Test
    @DisplayName("보관기간이 지난 계측값을 정리한다")
    void purgeOldReadings() {
        reading("EXT_TEMP", 12.0, null, TimeUtil.toIso(Instant.now().minus(Duration.ofDays(40))));
        reading("EXT_TEMP", 24.0);

        sensors.purgeBefore(TimeUtil.toIso(Instant.now().minus(Duration.ofDays(30))), 10);
        assertThat(count("sensor_reading")).isEqualTo(1);
    }

    @Test
    @DisplayName("비밀번호 해시 검증")
    void passwordHashingRoundtrip() {
        String stored = PasswordHasher.hash("smartfarm");

        assertThat(PasswordHasher.verify("smartfarm", stored)).isTrue();
        assertThat(PasswordHasher.verify("wrong", stored)).isFalse();
    }

    @Test
    @DisplayName("이전 버전에서 만든 DB 에는 새 컬럼을 추가한다")
    void olderDatabaseGetsNewColumns() {
        DatabaseInitializer.ADDED_COLUMNS.forEach(
                added -> jdbc.execute("ALTER TABLE %s DROP COLUMN %s".formatted(added.table(), added.column())));
        jdbc.execute("DROP TABLE device_timer");

        databaseInitializer.initSchema();
        DatabaseInitializer.ADDED_COLUMNS.forEach(
                added -> jdbc.queryForList("SELECT %s FROM %s".formatted(added.column(), added.table())));
        assertThat(count("schedule_rule")).isEqualTo(19);
        assertThat(count("device_timer")).isZero();
    }

    @Test
    @DisplayName("커밋할 때마다 디스크에 기록한다")
    void commitsReachTheDisk() {
        assertThat(jdbc.queryForObject("PRAGMA synchronous", Integer.class)).isEqualTo(2); // FULL
    }

    @Test
    @DisplayName("숫자가 아닌 값은 차트와 통계에 넣지 않는다")
    void nonNumericReadingIsNotCounted() {
        long temperature = 4;
        reading("H1_TEMP1", 22.0);
        jdbc.update(
                "INSERT INTO sensor_reading (sensor_id, measured_at, value) VALUES (?, ?, 'ERR')",
                temperature,
                TimeUtil.toIso(Instant.now()));

        String start = TimeUtil.toIso(Instant.now().minus(Duration.ofHours(1)));
        assertThat(sensors.findDownsampled(temperature, start, 1440))
                .extracting(point -> point.value())
                .containsExactly(22.0);
        assertThat(sensors.statsSince(temperature, start).samples()).isEqualTo(1);
    }

    @Test
    @DisplayName("외부 수집기가 쓰는 시각 형식도 해석한다")
    void parsesExternalTimestamps() {
        Instant expected = Instant.parse("2026-09-06T03:00:00Z");
        assertThat(List.of(
                        "2026-09-06T03:00:00Z",
                        "2026-09-06T12:00:00+09:00",
                        "2026-09-06T03:00:00+0000",
                        "2026-09-05T23:00:00-0400",
                        "2026-09-06 03:00:00"))
                .allSatisfy(text -> assertThat(TimeUtil.parseIso(text)).isEqualTo(expected));
        assertThat(TimeUtil.parseIso("2026-02-30T00:00:00Z")).isNull();
        assertThat(TimeUtil.parseIso("어제")).isNull();
    }

    @Test
    @DisplayName("표준시 표기에는 0초도 쓴다")
    void localTimeAlwaysHasSeconds() {
        var moment = Instant.parse("2027-01-04T00:33:00Z").atZone(ZoneId.of("Asia/Seoul"));
        assertThat(TimeUtil.toLocalIso(moment)).isEqualTo("2027-01-04T09:33:00+09:00");
    }
}
