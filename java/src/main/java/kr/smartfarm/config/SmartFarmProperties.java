package kr.smartfarm.config;

import java.time.Duration;
import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 애플리케이션 설정 (application.yml 의 smartfarm.* ). */
@ConfigurationProperties(prefix = "smartfarm")
public class SmartFarmProperties {

    /** SQLite 파일 경로. */
    private String dbPath = "data/smartfarm.db";

    /** 기본 사업장 ID. */
    private long siteId = 1;

    /** 사업장에 표준시(site.timezone)가 없을 때 쓰는 값. */
    private String timezone = "Asia/Seoul";

    /** 제어 엔진 사용 여부. */
    private boolean engineEnabled = true;

    /** 기동할 때 주기 실행을 시작할지. 테스트와 명령행 작업에서 끈다. */
    private boolean engineAutostart = true;

    /** 제어 엔진 주기(초). */
    private int tickSeconds = 10;

    /** 센서 시뮬레이터 사용 여부(실제 설비 연동 시 false). */
    private boolean simulatorEnabled = true;

    /** 계측값 보관 일수. */
    private int readingRetentionDays = 30;

    /** 이 시간(초)보다 오래된 계측값은 제어·알람에 쓰지 않고 '수신지연' 으로 본다. */
    private int staleSeconds = 300;

    /** 수동·일정 제어 뒤, 이미 충족돼 있던 자동 제어 규칙이 다시 동작하지 않는 시간(분). */
    private int manualHoldMinutes = 30;

    /** 로그인 유지 시간. */
    private int sessionHours = 168;

    public ZoneId zone() {
        return ZoneId.of(timezone);
    }

    /** 수집 주기를 길게 잡아도 정상 값이 오래된 값으로 취급되지 않게 한다. */
    public Duration staleLimit() {
        return Duration.ofSeconds(Math.max(staleSeconds, tickSeconds * 3L));
    }

    public Duration manualHold() {
        return Duration.ofMinutes(manualHoldMinutes);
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

    public boolean isEngineAutostart() {
        return engineAutostart;
    }

    public void setEngineAutostart(boolean engineAutostart) {
        this.engineAutostart = engineAutostart;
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

    public int getStaleSeconds() {
        return staleSeconds;
    }

    public void setStaleSeconds(int staleSeconds) {
        this.staleSeconds = staleSeconds;
    }

    public int getManualHoldMinutes() {
        return manualHoldMinutes;
    }

    public void setManualHoldMinutes(int manualHoldMinutes) {
        this.manualHoldMinutes = manualHoldMinutes;
    }

    public int getSessionHours() {
        return sessionHours;
    }

    public void setSessionHours(int sessionHours) {
        this.sessionHours = sessionHours;
    }
}
