package kr.smartfarm.config;

import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 애플리케이션 설정 (application.yml 의 smartfarm.* ). */
@ConfigurationProperties(prefix = "smartfarm")
public class SmartFarmProperties {

    /** SQLite 파일 경로. */
    private String dbPath = "data/smartfarm.db";

    /** 기본 사업장 ID. */
    private long siteId = 1;

    /** 표시/일정 판정 기준 표준시. */
    private String timezone = "Asia/Seoul";

    /** 제어 엔진 사용 여부. */
    private boolean engineEnabled = true;

    /** 제어 엔진 주기(초). */
    private int tickSeconds = 10;

    /** 센서 시뮬레이터 사용 여부(실제 설비 연동 시 false). */
    private boolean simulatorEnabled = true;

    /** 계측값 보관 일수. */
    private int readingRetentionDays = 30;

    /** 센서 수신이 이 시간(초)을 넘어 끊기면 '수신지연' 으로 본다. */
    private int staleAfterSeconds = 300;

    public ZoneId zone() {
        return ZoneId.of(timezone);
    }

    public String getDbPath() {
        return dbPath;
    }

    public void setDbPath(String dbPath) {
        this.dbPath = dbPath;
    }

    public long getSiteId() {
        return siteId;
    }

    public void setSiteId(long siteId) {
        this.siteId = siteId;
    }

    public String getTimezone() {
        return timezone;
    }

    public void setTimezone(String timezone) {
        this.timezone = timezone;
    }

    public boolean isEngineEnabled() {
        return engineEnabled;
    }

    public void setEngineEnabled(boolean engineEnabled) {
        this.engineEnabled = engineEnabled;
    }

    public int getTickSeconds() {
        return tickSeconds;
    }

    public void setTickSeconds(int tickSeconds) {
        this.tickSeconds = tickSeconds;
    }

    public boolean isSimulatorEnabled() {
        return simulatorEnabled;
    }

    public void setSimulatorEnabled(boolean simulatorEnabled) {
        this.simulatorEnabled = simulatorEnabled;
    }

    public int getReadingRetentionDays() {
        return readingRetentionDays;
    }

    public void setReadingRetentionDays(int readingRetentionDays) {
        this.readingRetentionDays = readingRetentionDays;
    }

    public int getStaleAfterSeconds() {
        return staleAfterSeconds;
    }

    public void setStaleAfterSeconds(int staleAfterSeconds) {
        this.staleAfterSeconds = staleAfterSeconds;
    }
}
