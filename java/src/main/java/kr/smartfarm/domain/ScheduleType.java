package kr.smartfarm.domain;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/** 일정 제어 유형. */
public enum ScheduleType {
    DAILY("daily", "매일"),
    WEEKLY("weekly", "요일"),
    ONCE("once", "1회");

    private final String code;
    private final String label;

    ScheduleType(String code, String label) {
        this.code = code;
        this.label = label;
    }

    @JsonValue
    public String code() {
        return code;
    }

    public String label() {
        return label;
    }

    @JsonCreator
    public static ScheduleType of(String code) {
        for (ScheduleType type : values()) {
            if (type.code.equalsIgnoreCase(code)) {
                return type;
            }
        }
        throw new IllegalArgumentException("알 수 없는 일정 유형: " + code);
    }
}
