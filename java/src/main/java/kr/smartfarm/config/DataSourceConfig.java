package kr.smartfarm.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;

/** SQLite 데이터소스, 트랜잭션과 공용 Clock. */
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
        // 정전 뒤에도 방금 켠 장비와 끌 시각을 잊지 않도록, 커밋할 때마다 디스크에 기록한다(synchronous=FULL).
        config.setJdbcUrl("jdbc:sqlite:%s?busy_timeout=15000&journal_mode=WAL&foreign_keys=on&synchronous=FULL"
                .formatted(path));
        // SQLite 는 동시 쓰기가 1개뿐이라 풀을 작게 유지한다.
        config.setMaximumPoolSize(4);
        config.setAutoCommit(true);
        return new HikariDataSource(config);
    }

    /**
     * 트랜잭션을 시작할 때 쓰기 잠금부터 잡는다. 읽고 쓰는 사이에 다른 연결의 변경이 끼어들지 못한다.
     *
     * <p>sqlite-jdbc 의 {@code transaction_mode=IMMEDIATE} 는 쓰지 않는다. 잠금을 얻지 못하면 연결이 트랜잭션 없이
     * 풀로 돌아가, 그 뒤로는 실패한 변경도 되돌리지 못한다.
     */
    @Bean
    public PlatformTransactionManager transactionManager(DataSource dataSource) {
        return new JdbcTransactionManager(dataSource) {
            @Override
            protected void prepareTransactionalConnection(Connection connection, TransactionDefinition definition)
                    throws SQLException {
                try (Statement statement = connection.createStatement()) {
                    statement.executeUpdate("UPDATE site SET id = id WHERE 0"); // 바꾸는 행 없이 잠금만 잡는다
                }
            }
        };
    }

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
