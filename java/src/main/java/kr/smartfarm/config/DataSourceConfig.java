package kr.smartfarm.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** SQLite 데이터소스와 공용 Clock. */
@Configuration
public class DataSourceConfig {

    @Bean
    public DataSource dataSource(SmartFarmProperties properties) throws IOException {
        Path path = Path.of(properties.getDbPath()).toAbsolutePath();
        if (path.getParent() != null) {
            Files.createDirectories(path.getParent());
        }

        HikariConfig config = new HikariConfig();
        config.setPoolName("smartfarm-sqlite");
        config.setJdbcUrl("jdbc:sqlite:%s?busy_timeout=15000&journal_mode=WAL&foreign_keys=on&synchronous=NORMAL"
                .formatted(path));
        // SQLite 는 동시 쓰기가 1개뿐이라 풀을 작게 유지한다.
        config.setMaximumPoolSize(4);
        config.setAutoCommit(true);
        return new HikariDataSource(config);
    }

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
