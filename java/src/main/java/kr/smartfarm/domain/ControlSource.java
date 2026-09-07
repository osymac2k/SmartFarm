package kr.smartfarm.domain;

import com.fasterxml.jackson.annotation.JsonValue;

/** 제어 주체. */
public enum ControlSource {
    MANUAL("manual", "수동"),
    AUTO("auto", "자동"),
    SCHEDULE("schedule", "일정"),
    SYSTEM("system", "시스템");

    private final String code;
    private final String label;

    ControlSource(String code, String label) {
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

    public static ControlSource of(String code) {
        for (ControlSource source : values()) {
            if (source.code.equalsIgnoreCase(code)) {
                return source;
            }
        }
        return SYSTEM;
    }
}
