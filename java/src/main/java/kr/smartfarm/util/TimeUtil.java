package kr.smartfarm.util;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAccessor;

/**
 * 시간 유틸리티.
 *
 * <p>저장은 UTC ISO-8601({@code uuuu-MM-dd'T'HH:mm:ss'Z'}), 표시와 일정 판정은 사업장 표준시를 사용한다.
 */
public final class TimeUtil {

    /** 문자열로 앞뒤를 비교하므로 연도는 항상 4자리다. 넘치면 DateTimeException. */
    private static final DateTimeFormatter ISO = new DateTimeFormatterBuilder()
            .appendValue(ChronoField.YEAR, 4)
            .appendPattern("-MM-dd'T'HH:mm:ss'Z'")
            .toFormatter()
            .withZone(ZoneOffset.UTC);

    /** 시간대는 {@code Z}, {@code +09:00}, {@code +0900}, {@code +09} 이거나 없다. */
    private static final DateTimeFormatter ISO_INPUT = new DateTimeFormatterBuilder()
            .append(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
            .appendPattern("[XXX][XX][X]")
            .toFormatter()
            .withResolverStyle(ResolverStyle.STRICT);

    private static final DateTimeFormatter LOCAL_ISO = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssxxx");

    private static final DateTimeFormatter DATE =
            DateTimeFormatter.ofPattern("uuuu-M-d").withResolverStyle(ResolverStyle.STRICT);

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

    /** 사업장 표준시와 UTC 차이를 붙인 표기. 예) 2026-09-06T12:00:00+09:00 */
    public static String toLocalIso(ZonedDateTime moment) {
        return LOCAL_ISO.format(moment);
    }

    /**
     * 값이 없거나 형식이 깨졌으면 null 을 돌려준다(엔진이 멈추지 않도록).
     *
     * <p>외부 수집기가 적재한 {@code 2026-09-06 03:00:00} 처럼 시간대가 없는 값은 UTC 로 본다.
     */
    public static Instant parseIso(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.trim().replaceFirst("^(\\d{4}-\\d{2}-\\d{2}) ", "$1T");
        try {
            TemporalAccessor parsed = ISO_INPUT.parseBest(text, OffsetDateTime::from, LocalDateTime::from);
            return parsed instanceof OffsetDateTime moment
                    ? moment.toInstant()
                    : ((LocalDateTime) parsed).toInstant(ZoneOffset.UTC);
        } catch (DateTimeException e) {
            return null;
        }
    }

    /** 두 시각의 차이가 허용 범위 안인지. 시각이 없거나 깨졌으면 false, 앞뒤 어느 쪽으로 어긋나도 false. */
    public static boolean isWithin(String iso, Instant now, Duration limit) {
        Instant moment = parseIso(iso);
        return moment != null && Duration.between(moment, now).abs().compareTo(limit) <= 0;
    }

    public static ZonedDateTime localNow(Clock clock, ZoneId zone) {
        return nowUtc(clock).atZone(zone);
    }

    public static ZonedDateTime startOfDay(ZonedDateTime moment) {
        return moment.toLocalDate().atStartOfDay(moment.getZone());
    }

    /** {@code HH:MM}. 해석할 수 없으면 DateTimeException 또는 NumberFormatException. */
    public static LocalTime parseHhMm(String value) {
        String[] parts = value.split(":", 2);
        if (parts.length < 2) {
            throw new DateTimeException("HH:MM 형식이 아닙니다: " + value);
        }
        return LocalTime.of(Integer.parseInt(parts[0].strip()), Integer.parseInt(parts[1].strip()));
    }

    /** {@code YYYY-MM-DD}. 달력에 없는 날짜면 DateTimeException. */
    public static LocalDate parseDate(String value) {
        return LocalDate.parse(value, DATE);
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
