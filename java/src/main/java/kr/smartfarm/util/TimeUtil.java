package kr.smartfarm.util;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;

/**
 * 시간 유틸리티.
 *
 * <p>저장은 UTC ISO-8601({@code uuuu-MM-dd'T'HH:mm:ss'Z'}), 표시와 일정 판정은 사업장 표준시를 사용한다.
 */
public final class TimeUtil {

    public static final DateTimeFormatter ISO =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneId.of("UTC"));

    private TimeUtil() {
    }

    public static Instant nowUtc(Clock clock) {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    public static String toIso(Instant instant) {
        return ISO.format(instant.truncatedTo(ChronoUnit.SECONDS));
    }

    public static String toIso(ZonedDateTime moment) {
        return toIso(moment.toInstant());
    }

    /** 값이 없거나 형식이 깨졌으면 null 을 돌려준다(엔진이 멈추지 않도록). */
    public static Instant parseIso(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.trim();
        try {
            return Instant.parse(text);
        } catch (Exception first) {
            try {
                return ZonedDateTime.parse(text).toInstant();
            } catch (Exception ignored) {
                return null;
            }
        }
    }

    public static ZonedDateTime localNow(Clock clock, ZoneId zone) {
        return nowUtc(clock).atZone(zone);
    }

    public static ZonedDateTime startOfDay(ZonedDateTime moment) {
        return moment.toLocalDate().atStartOfDay(moment.getZone());
    }

    public static LocalTime parseHhMm(String value) {
        return LocalTime.parse(value);
    }

    public static LocalDate parseDate(String value) {
        return LocalDate.parse(value);
    }

    /** 차트 조회 구간(6h/12h/24h/7d)의 시작 시각. */
    public static Instant rangeStart(String rangeKey, Instant now) {
        Duration duration = switch (rangeKey == null ? "24h" : rangeKey) {
            case "6h" -> Duration.ofHours(6);
            case "12h" -> Duration.ofHours(12);
            case "7d" -> Duration.ofDays(7);
            default -> Duration.ofHours(24);
        };
        return now.minus(duration);
    }

    /** 구간별 차트 다운샘플링 간격(분). */
    public static int bucketMinutes(String rangeKey) {
        return switch (rangeKey == null ? "24h" : rangeKey) {
            case "6h" -> 5;
            case "12h" -> 10;
            case "7d" -> 60;
            default -> 15;
        };
    }
}
