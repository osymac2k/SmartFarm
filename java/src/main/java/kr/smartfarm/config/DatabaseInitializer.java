package kr.smartfarm.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 기동 시 스키마를 만들고, 비어 있으면 기준정보를 적재한다. */
@Component
public class DatabaseInitializer implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(DatabaseInitializer.class);

    /** 이미 만들어진 DB 에 나중에 추가된 컬럼. CREATE TABLE IF NOT EXISTS 는 기존 표를 바꾸지 않는다. */
    public static final List<AddedColumn> ADDED_COLUMNS = List.of(
            new AddedColumn("automation_rule", "condition_true_at", "TEXT"),
            new AddedColumn("automation_rule", "condition_handled", "INTEGER NOT NULL DEFAULT 0"),
            new AddedColumn("automation_rule", "hold_until", "TEXT"),
            new AddedColumn("schedule_rule", "armed_at", "TEXT"));

    private final JdbcTemplate jdbc;

    public DatabaseInitializer(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void afterPropertiesSet() {
        initSchema();
        if (!isSeeded()) {
            log.info("기준정보 시드 적재");
            loadSeed();
        }
    }

    public void initSchema() {
        execute(read("sql/schema.sql"));
        for (AddedColumn added : ADDED_COLUMNS) {
            List<String> existing = jdbc.query(
                    "PRAGMA table_info(%s)".formatted(added.table()), (rs, rowNum) -> rs.getString("name"));
            if (!existing.contains(added.column())) {
                jdbc.execute(
                        "ALTER TABLE %s ADD COLUMN %s %s".formatted(added.table(), added.column(), added.type()));
            }
        }
    }

    public void loadSeed() {
        execute(read("sql/seed.sql"));
    }

    public boolean isSeeded() {
        try {
            Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM sensor", Integer.class);
            return count != null && count > 0;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** 세미콜론 단위로 나누어 실행한다(SQLite 는 다중 구문 실행을 지원하지 않는다). */
    private void execute(String script) {
        StringBuilder statement = new StringBuilder();
        for (String line : script.split("\n")) {
            String trimmed = line.strip();
            if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                continue;
            }
            statement.append(line).append('\n');
            if (trimmed.endsWith(";")) {
                jdbc.execute(statement.toString());
                statement.setLength(0);
            }
        }
        if (!statement.toString().isBlank()) {
            jdbc.execute(statement.toString());
        }
    }

    private String read(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("SQL 스크립트를 읽을 수 없습니다: " + path, e);
        }
    }

    public record AddedColumn(String table, String column, String type) {
    }
}
