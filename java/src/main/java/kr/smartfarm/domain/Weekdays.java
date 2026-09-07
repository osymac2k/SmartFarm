package kr.smartfarm.domain;

import java.time.DayOfWeek;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;

/** 요일 목록 문자열("0,2,4") 변환. 0=월 ... 6=일. */
public final class Weekdays {

    private static final String[] LABELS = {"월", "화", "수", "목", "금", "토", "일"};

    private Weekdays() {
    }

    public static Set<DayOfWeek> parse(String daysOfWeek) {
        Set<DayOfWeek> days = new LinkedHashSet<>();
        if (daysOfWeek == null || daysOfWeek.isBlank()) {
            return days;
        }
        for (String part : daysOfWeek.split(",")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int index = Integer.parseInt(trimmed);
            if (index >= 0 && index < 7) {
                days.add(DayOfWeek.of(index + 1));
            }
        }
        return days;
    }

    public static String label(String daysOfWeek) {
        Set<DayOfWeek> days = parse(daysOfWeek);
        if (days.isEmpty()) {
            return "";
        }
        return days.stream().map(day -> LABELS[day.getValue() - 1]).collect(Collectors.joining(","));
    }
}
